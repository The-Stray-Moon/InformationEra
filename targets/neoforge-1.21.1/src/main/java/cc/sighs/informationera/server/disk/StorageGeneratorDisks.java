package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.DiskInfo;
import cc.sighs.informationera.api.disk.ItemDiskProvider;
import cc.sighs.informationera.block.ModBlocks;
import cc.sighs.informationera.block.StorageGeneratorBlockEntity;
import cc.sighs.informationera.server.PlayerDiskStore;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 世界中方块实体磁盘的内置来源。
 *
 * <p>磁盘身份只由发生器方块实体里持久化的 UUID 派生；所有者只看发生器记录的 UUID。
 * 每次解析都会重新读取真实方块实体与控制器网络，不会缓存 handler。未加载的网络、缺失的
 * 控制器、失效索引或非所有者访问一律安全拒绝，绝不把未知网络当成空库存。
 */
public final class StorageGeneratorDisks {

    public static final String PATH_PREFIX = "storage_generator/";

    private StorageGeneratorDisks() {
    }

    public static DiskId diskId(UUID generatorId) {
        return generatorId == null ? null
                : DiskId.of(DiskId.NAMESPACE, PATH_PREFIX + generatorId);
    }

    public static boolean isGeneratorDisk(DiskId id) {
        return id != null && DiskId.NAMESPACE.equals(id.namespace())
                && id.path().startsWith(PATH_PREFIX);
    }

    public static UUID generatorIdOf(DiskId id) {
        if (!isGeneratorDisk(id)) {
            return null;
        }
        String raw = id.path().substring(PATH_PREFIX.length());
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    // ---------------------------------------------------------------- 放置 / 生命周期

    /** 记录新放下的发生器；控制器已被真实发生器占用时返回 false。 */
    public static boolean bind(ServerLevel level, BlockPos pos, UUID generatorId, UUID owner) {
        if (level == null || pos == null || generatorId == null || owner == null) {
            return false;
        }
        if (!level.getBlockState(pos).is(ModBlocks.STORAGE_GENERATOR.get())) {
            return false;
        }
        BlockPos controllerPos = pos.below();
        if (!ControllerNetworkAccess.isControllerBlock(level.getBlockState(controllerPos))) {
            return false;
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(level.getServer());
        if (index == null) {
            return false;
        }
        StorageGeneratorIndex.Entry candidate = new StorageGeneratorIndex.Entry(
                generatorId, owner, level.dimension().location().toString(),
                pos.immutable(), controllerPos.immutable());
        if (!index.claim(candidate, entry -> entryLive(level.getServer(), entry))) {
            return false;
        }
        StorageGeneratorTickets.force(level, pos);
        return true;
    }

    /** 方块实体加载时重新核对索引与控制器，并恢复强加载票据。 */
    public static boolean reconcile(StorageGeneratorBlockEntity generator) {
        if (generator == null || !(generator.getLevel() instanceof ServerLevel level)) {
            if (generator != null) {
                generator.setReady(false);
            }
            return false;
        }
        if (!ControllerNetworkAccess.available()) {
            // 可选模组缺失时只标记不可用，不删除索引、布局或票据；重新安装后还能恢复。
            generator.setReady(false);
            return false;
        }
        UUID generatorId = generator.generatorId();
        UUID owner = generator.ownerId();
        BlockPos pos = generator.getBlockPos();
        BlockPos controllerPos = generator.controllerPos();
        if (generatorId == null || owner == null || controllerPos == null
                || !controllerPos.equals(pos.below())
                || !level.getBlockState(pos).is(ModBlocks.STORAGE_GENERATOR.get())) {
            generator.setReady(false);
            return false;
        }
        if (!ControllerNetworkAccess.isControllerBlock(level.getBlockState(controllerPos))) {
            StorageGeneratorTickets.release(level, pos);
            generator.setReady(false);
            return false;
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(level.getServer());
        if (index == null) {
            generator.setReady(false);
            return false;
        }
        StorageGeneratorIndex.Entry candidate = new StorageGeneratorIndex.Entry(
                generatorId, owner, level.dimension().location().toString(),
                pos.immutable(), controllerPos.immutable());
        StorageGeneratorIndex.Entry existing = index.find(generatorId);
        if (existing == null) {
            if (!index.claim(candidate, entry -> entryLive(level.getServer(), entry))) {
                StorageGeneratorTickets.release(level, pos);
                generator.setReady(false);
                return false;
            }
        } else if (!existing.sameMachine(candidate)) {
            StorageGeneratorTickets.release(level, pos);
            generator.setReady(false);
            return false;
        }
        generator.setReady(true);
        StorageGeneratorTickets.force(level, pos);
        return true;
    }

    /** 方块被拆除或替换时释放票据与索引，不触碰任何真实库存。 */
    public static void release(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        StorageGeneratorTickets.release(level, pos);
        StorageGeneratorIndex index = StorageGeneratorIndex.get(level.getServer());
        if (index != null) {
            index.releaseAt(level.dimension().location().toString(), pos);
        }
    }

    /**
     * 服务端启动后的世界校对：恢复仍在的票据，清理已经被拆除的发生器。
     */
    public static void reconcileWorld(MinecraftServer server) {
        if (!ControllerNetworkAccess.available()) {
            // 可选联动缺失时不改动索引/票据，保留给重新安装后的下一次启动。
            return;
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(server);
        if (index == null) {
            return;
        }
        for (StorageGeneratorIndex.Entry entry : List.copyOf(index.entries())) {
            try {
                ServerLevel level = StorageGeneratorIndex.levelOf(server, entry.dimension());
                if (level == null) {
                    index.release(entry.generatorId());
                    continue;
                }
                if (!level.isLoaded(entry.pos())) {
                    StorageGeneratorTickets.force(level, entry.pos());
                }
                if (!level.isLoaded(entry.pos())
                        || !level.getBlockState(entry.pos()).is(ModBlocks.STORAGE_GENERATOR.get())) {
                    StorageGeneratorTickets.release(level, entry.pos());
                    index.release(entry.generatorId());
                    continue;
                }
                BlockEntity blockEntity = level.getBlockEntity(entry.pos());
                if (!(blockEntity instanceof StorageGeneratorBlockEntity generator)) {
                    StorageGeneratorTickets.release(level, entry.pos());
                    index.release(entry.generatorId());
                    continue;
                }
                if (generator.generatorId() == null || generator.ownerId() == null) {
                    StorageGeneratorTickets.release(level, entry.pos());
                    index.release(entry.generatorId());
                    continue;
                }
                if (!ControllerNetworkAccess.isControllerBlock(
                        level.getBlockState(entry.controllerPos()))) {
                    StorageGeneratorTickets.release(level, entry.pos());
                    index.release(entry.generatorId());
                    generator.setReady(false);
                    continue;
                }
                StorageGeneratorIndex.Entry actual = new StorageGeneratorIndex.Entry(
                        generator.generatorId(), generator.ownerId(),
                        level.dimension().location().toString(),
                        generator.getBlockPos(), generator.controllerPos());
                if (!entry.sameMachine(actual)) {
                    index.release(entry.generatorId());
                    generator.reconcile();
                    continue;
                }
                generator.reconcile();
            } catch (RuntimeException | LinkageError failure) {
                // 单条损坏记录只跳过自己；下一次启动或方块实体加载会继续校对。
            }
        }
    }

    // ---------------------------------------------------------------- 磁盘列表

    /** 当前玩家拥有的全部发生器磁盘；网络不完整或索引失效的盘不会出现。 */
    public static List<DiskInfo> describeAll(ServerPlayer player) {
        if (player == null) {
            return List.of();
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(player.getServer());
        if (index == null) {
            return List.of();
        }
        List<DiskInfo> result = new ArrayList<>();
        for (StorageGeneratorIndex.Entry entry : index.entriesFor(player.getUUID())) {
            try {
                DiskInfo info = describe(player, entry);
                if (info != null) {
                    result.add(info);
                }
            } catch (RuntimeException | LinkageError failure) {
                // 单个发生器损坏只影响它自己。
            }
        }
        return List.copyOf(result);
    }

    /** 重新解析玩家自己的发生器磁盘；非所有者、已失效或网络不完整时返回 null。 */
    public static DiskBackend resolve(ServerPlayer player, DiskId id) {
        if (player == null || !isGeneratorDisk(id)) {
            return null;
        }
        UUID generatorId = generatorIdOf(id);
        if (generatorId == null) {
            return null;
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(player.getServer());
        if (index == null) {
            return null;
        }
        StorageGeneratorIndex.Entry entry = index.find(generatorId);
        if (entry == null || !entry.owner().equals(player.getUUID())) {
            return null;
        }
        Live live = liveGenerator(player, entry);
        if (live == null) {
            return null;
        }
        ControllerNetworkAccess.Snapshot snapshot =
                ControllerNetworkAccess.snapshot(live.level(), entry.controllerPos());
        if (snapshot == null) {
            return null;
        }
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return null;
        }
        ItemStack icon = new ItemStack(ModBlocks.STORAGE_GENERATOR.get());
        GeneratorProvider provider = new GeneratorProvider(
                id, snapshot.handler(), identities(id, entry));
        try {
            return ItemHandlerDiskBackend.mount(player, store, provider, icon, id);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 全部可用的发生器后端，供路径规则和资源管理器额外磁盘使用。 */
    public static List<DiskBackend> extraBackends(ServerPlayer player) {
        if (player == null) {
            return List.of();
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(player.getServer());
        if (index == null) {
            return List.of();
        }
        List<DiskBackend> result = new ArrayList<>();
        for (StorageGeneratorIndex.Entry entry : index.entriesFor(player.getUUID())) {
            try {
                DiskBackend backend = resolve(player, diskId(entry.generatorId()));
                if (backend != null) {
                    result.add(backend);
                }
            } catch (RuntimeException | LinkageError failure) {
                // 单个发生器失败不影响其它盘。
            }
        }
        return List.copyOf(result);
    }

    // ---------------------------------------------------------------- 内部

    private record Live(ServerLevel level, StorageGeneratorBlockEntity generator) {
    }

    private static DiskInfo describe(ServerPlayer player, StorageGeneratorIndex.Entry entry) {
        Live live = liveGenerator(player, entry);
        if (live == null
                || ControllerNetworkAccess.snapshot(live.level(), entry.controllerPos()) == null) {
            return null;
        }
        ItemStack icon = new ItemStack(ModBlocks.STORAGE_GENERATOR.get());
        icon.setCount(1);
        Component name = icon.getHoverName();
        return new DiskInfo(diskId(entry.generatorId()), name, icon,
                Set.of(DiskCapability.ITEM_HANDLER));
    }

    private static Live liveGenerator(ServerPlayer player, StorageGeneratorIndex.Entry entry) {
        if (player == null || entry == null || !entry.owner().equals(player.getUUID())) {
            return null;
        }
        ServerLevel level = StorageGeneratorIndex.levelOf(player.getServer(), entry.dimension());
        if (level == null || !level.isLoaded(entry.pos())) {
            return null;
        }
        BlockEntity blockEntity = level.getBlockEntity(entry.pos());
        if (!(blockEntity instanceof StorageGeneratorBlockEntity generator)
                || !generator.isReady()
                || !generator.getBlockPos().equals(entry.pos())
                || !entry.generatorId().equals(generator.generatorId())
                || !entry.owner().equals(generator.ownerId())
                || !entry.controllerPos().equals(generator.controllerPos())) {
            return null;
        }
        if (!ControllerNetworkAccess.isControllerBlock(level.getBlockState(entry.controllerPos()))) {
            return null;
        }
        return new Live(level, generator);
    }

    private static boolean entryLive(MinecraftServer server, StorageGeneratorIndex.Entry entry) {
        if (server == null || entry == null) {
            return false;
        }
        ServerLevel level = StorageGeneratorIndex.levelOf(server, entry.dimension());
        if (level == null || !level.isLoaded(entry.pos())) {
            return false;
        }
        BlockEntity blockEntity = level.getBlockEntity(entry.pos());
        if (!(blockEntity instanceof StorageGeneratorBlockEntity generator)) {
            return false;
        }
        return entry.generatorId().equals(generator.generatorId())
                && entry.owner().equals(generator.ownerId())
                && entry.controllerPos().equals(generator.controllerPos())
                && generator.getBlockPos().equals(entry.pos());
    }

    private static Set<String> identities(DiskId id, StorageGeneratorIndex.Entry entry) {
        LinkedHashSet<String> identities = new LinkedHashSet<>();
        identities.add("drive:" + id.wire());
        identities.add("generator:" + entry.generatorId());
        identities.add("controller:" + entry.dimension() + ":" + entry.controllerPos().asLong());
        return Set.copyOf(identities);
    }

    /** 只用于把真实控制器 handler 交给通用槽位后端；不向公开 API 暴露精妙存储类型。 */
    private record GeneratorProvider(DiskId id, IItemHandler handler, Set<String> identities)
            implements ItemDiskProvider {

        @Override
        public DiskId identify(ItemStack stack) {
            return id;
        }

        @Override
        public IItemHandler itemHandler(ItemStack stack) {
            return handler;
        }

        @Override
        public Set<String> storageIdentities(ItemStack stack) {
            return identities;
        }

        @Override
        public boolean rename(ItemStack stack, String name) {
            return false;
        }

        @Override
        public void save(ItemStack stack) {
        }
    }
}
