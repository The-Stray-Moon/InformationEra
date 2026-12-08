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
import net.minecraft.world.level.block.state.BlockState;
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
 * 每次解析都会重新读取真实锚点（AE2/RS/超越维度网络、精妙存储/抽屉控制器或 Tom
 * 库存连接器）并重新校验当前网络，不会缓存 handler。网络不完整、锚点缺失、失效索引或
 * 非所有者访问一律安全拒绝，绝不把未知网络当成空库存。
 *
 * <p>完整网络的判定不能只看“当前列表全部已加载”：Tom 的网络扫描会跳过未加载节点。
 * 因此这里保存一份已证明的拓扑基线，只有当前扫描与基线完全一致，或扫描边界完整、
 * 可以安全重建时，才允许挂载或写入布局。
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

    public static boolean requiresSneaking(BlockState state) {
        return Ae2NetworkAccess.isControllerBlock(state)
                || StorageDrawersNetworkAccess.isControllerBlock(state)
                || BeyondDimensionsNetworkAccess.isAnchorBlock(state);
    }

    /** 支持已注册的控制器与库存连接器，不依赖可选模组的方块类型。 */
    public static boolean isAnchorBlock(BlockState state) {
        return ControllerNetworkAccess.isControllerBlock(state)
                || TomNetworkAccess.isConnectorBlock(state)
                || StorageDrawersNetworkAccess.isControllerBlock(state)
                || QuantityControllers.isControllerBlock(state);
    }

    // ---------------------------------------------------------------- 放置 / 生命周期

    /** 记录新放下的发生器；锚点不支持或已被真实发生器占用时返回 false。 */
    public static boolean bind(ServerLevel level, BlockPos pos, UUID generatorId, UUID owner) {
        if (level == null || pos == null || generatorId == null || owner == null) {
            return false;
        }
        if (!level.getBlockState(pos).is(ModBlocks.STORAGE_GENERATOR.get())) {
            return false;
        }
        BlockPos anchorPos = pos.below();
        if (!isAnchorBlock(level.getBlockState(anchorPos))) {
            return false;
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(level.getServer());
        if (index == null) {
            return false;
        }
        String dimension = level.dimension().location().toString();
        if (index.anchorCoveredByOther(dimension, anchorPos, generatorId)) {
            // 锚点已经属于另一台发生器的已证明网络；再挂一台只会重复暴露同一库存。
            return false;
        }
        StorageGeneratorIndex.Entry candidate = new StorageGeneratorIndex.Entry(
                generatorId, owner, dimension,
                pos.immutable(), anchorPos.immutable());
        if (!index.claim(candidate, entry -> entryLive(level.getServer(), entry))) {
            return false;
        }
        captureBaseline(level, candidate, index);
        StorageGeneratorTickets.force(level, pos);
        return true;
    }

    /** 方块实体加载时重新核对索引与锚点，并恢复强加载票据。 */
    public static boolean reconcile(StorageGeneratorBlockEntity generator) {
        if (generator == null || !(generator.getLevel() instanceof ServerLevel level)) {
            if (generator != null) {
                generator.setReady(false);
            }
            return false;
        }
        UUID generatorId = generator.generatorId();
        UUID owner = generator.ownerId();
        BlockPos pos = generator.getBlockPos();
        BlockPos anchorPos = generator.controllerPos();
        if (generatorId == null || owner == null || anchorPos == null
                || !anchorPos.equals(pos.below())
                || !level.getBlockState(pos).is(ModBlocks.STORAGE_GENERATOR.get())) {
            generator.setReady(false);
            return false;
        }
        BlockState anchorState = level.getBlockState(anchorPos);
        if (!isAnchorBlock(anchorState)) {
            if (missingOptionalMod(anchorState, level)) {
                // 可选模组缺失时只标记不可用，不删除索引、布局或票据；重新安装后还能恢复。
                generator.setReady(false);
                return false;
            }
            StorageGeneratorTickets.release(level, pos);
            generator.setReady(false);
            return false;
        }
        if (!anchorRuntimeAvailable(anchorState)) {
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
                pos.immutable(), anchorPos.immutable());
        StorageGeneratorIndex.Entry existing = index.find(generatorId);
        if (existing == null) {
            if (!index.claim(candidate, entry -> entryLive(level.getServer(), entry))) {
                StorageGeneratorTickets.release(level, pos);
                generator.setReady(false);
                return false;
            }
            captureBaseline(level, candidate, index);
        } else if (!existing.sameMachine(candidate)) {
            StorageGeneratorTickets.release(level, pos);
            generator.setReady(false);
            return false;
        }
        generator.setReady(true);
        StorageGeneratorTickets.force(level, pos);
        return true;
    }

    /** 方块被拆除或替换时释放自身/附加票据与索引，不触碰任何真实库存或布局。 */
    public static void release(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(level.getServer());
        StorageGeneratorIndex.Entry entry = index == null ? null
                : index.findByPosition(level.dimension().location().toString(), pos);
        LinkedHashSet<Long> merged = new LinkedHashSet<>();
        if (entry != null) {
            merged.addAll(index.chunkSelection(entry.generatorId()));
        }
        if (level.getBlockEntity(pos) instanceof StorageGeneratorBlockEntity generator) {
            merged.addAll(generator.chunkSelection());
        }
        StorageGeneratorTickets.releaseAll(level, pos, merged);
        if (index != null) {
            index.releaseAt(level.dimension().location().toString(), pos);
        }
    }

    /**
     * 服务端启动后的世界校对：恢复仍在的票据，清理已经被拆除的发生器。
     */
    public static void reconcileWorld(MinecraftServer server) {
        boolean ssAvailable = ControllerNetworkAccess.available();
        boolean tomAvailable = TomNetworkAccess.available();
        boolean drawersAvailable = StorageDrawersNetworkAccess.available();
        boolean quantityAvailable = QuantityControllers.available();
        if (!ssAvailable && !tomAvailable && !drawersAvailable && !quantityAvailable) {
            // 所有可选联动都缺失时不改动索引/票据，保留给重新安装后的下一次启动。
            return;
        }
        boolean allModsAvailable = ssAvailable && tomAvailable && drawersAvailable
                && QuantityNetwork.RS.available() && QuantityNetwork.AE2.available()
                && QuantityNetwork.BD.available();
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
                    // 强制区块不保证在当前 tick 立即加载；保留索引，等方块实体 onLoad
                    // 安排下一次服务端 tick 恢复票据，不能因为异步加载而误删记录。
                    StorageGeneratorTickets.force(level, entry.pos());
                    continue;
                }
                if (!level.getBlockState(entry.pos()).is(ModBlocks.STORAGE_GENERATOR.get())) {
                    StorageGeneratorTickets.releaseAll(level, entry.pos(),
                            index.chunkSelection(entry.generatorId()));
                    index.release(entry.generatorId());
                    continue;
                }
                BlockEntity blockEntity = level.getBlockEntity(entry.pos());
                if (!(blockEntity instanceof StorageGeneratorBlockEntity generator)) {
                    StorageGeneratorTickets.releaseAll(level, entry.pos(),
                            index.chunkSelection(entry.generatorId()));
                    index.release(entry.generatorId());
                    continue;
                }
                if (generator.generatorId() == null || generator.ownerId() == null) {
                    StorageGeneratorTickets.releaseAll(level, entry.pos(),
                            index.chunkSelection(entry.generatorId()));
                    index.release(entry.generatorId());
                    continue;
                }
                BlockState anchorState = level.getBlockState(entry.controllerPos());
                boolean ssAnchor = ControllerNetworkAccess.isControllerBlock(anchorState);
                boolean tomAnchor = TomNetworkAccess.isConnectorBlock(anchorState);
                boolean drawersAnchor = StorageDrawersNetworkAccess.isControllerBlock(anchorState);
                boolean quantityAnchor = QuantityControllers.isControllerBlock(anchorState);
                if (!ssAnchor && !tomAnchor && !drawersAnchor && !quantityAnchor) {
                    if (!allModsAvailable) {
                        // 缺失模组的锚点方块不可见：保留索引与布局，但撤销附加强加载，
                        // 只留下发生器自身区块。
                        StorageGeneratorTickets.revokeExtras(level, entry.pos(),
                                index.chunkSelection(entry.generatorId()));
                        continue;
                    }
                    StorageGeneratorTickets.releaseAll(level, entry.pos(),
                            index.chunkSelection(entry.generatorId()));
                    index.release(entry.generatorId());
                    generator.setReady(false);
                    continue;
                }
                if ((ssAnchor && !ssAvailable) || (tomAnchor && !tomAvailable)
                        || (drawersAnchor && !drawersAvailable) || (quantityAnchor && !quantityAvailable)) {
                    continue;
                }
                StorageGeneratorIndex.Entry actual = new StorageGeneratorIndex.Entry(
                        generator.generatorId(), generator.ownerId(),
                        level.dimension().location().toString(),
                        generator.getBlockPos(), generator.controllerPos());
                if (!entry.sameMachine(actual)) {
                    StorageGeneratorTickets.releaseAll(level, entry.pos(),
                            index.chunkSelection(entry.generatorId()));
                    index.release(entry.generatorId());
                    generator.reconcile();
                    continue;
                }
                generator.reconcile();
                StorageGeneratorPanel.restore(level, entry, index);
            } catch (RuntimeException | LinkageError failure) {
                // 单条损坏记录只跳过自己；下一次启动或方块实体加载会继续校对。
            }
        }
    }

    /**
     * 方块实体加载后的延迟恢复：此时强制区块票据已有至少一个 tick 生效，
     * 再同步索引/方块实体状态并校验网络，避免在区块尚未加载时误撤销附加票据。
     */
    public static void restorePanel(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return;
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(level.getServer());
        if (index == null) {
            return;
        }
        StorageGeneratorIndex.Entry entry =
                index.findByPosition(level.dimension().location().toString(), pos);
        if (entry == null) {
            return;
        }
        if (level.getBlockEntity(pos) instanceof StorageGeneratorBlockEntity generator) {
            generator.reconcile();
        }
        StorageGeneratorPanel.restore(level, entry, index);
    }

    // ---------------------------------------------------------------- 磁盘列表

    /** 当前玩家拥有的全部发生器磁盘；网络不完整或索引失效的盘不会出现。 */
    public static List<DiskInfo> describeAll(ServerPlayer player) {
        if (player == null || !LocatorAccess.installed(player)) {
            return List.of();
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(player.getServer());
        if (index == null) {
            return List.of();
        }
        List<DiskInfo> result = new ArrayList<>();
        for (StorageGeneratorIndex.Entry entry : index.entriesFor(player.getUUID())) {
            try {
                DiskInfo info = describe(player, entry, index);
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
        if (player == null || !isGeneratorDisk(id) || !LocatorAccess.installed(player)) {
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
        Network network = provenNetwork(player, entry, index);
        if (network == null) {
            return null;
        }
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return null;
        }
        ServerLevel level = StorageGeneratorIndex.levelOf(player.getServer(), entry.dimension());
        if (level == null) {
            return null;
        }
        ItemStack icon = anchorDisplayStack(level, entry.controllerPos());
        String name = icon.getHoverName().getString();
        String legacyName = legacyGeneratorName();
        var disk = store.providerDisk(id.wire(), name);
        String migratedName = migrateGeneratorName(disk.diskName(), name, legacyName);
        if (!migratedName.equals(disk.diskName())) {
            disk.renameDisk(migratedName);
        }
        if (network.quantity()) {
            QuantityNetwork quantity = QuantityNetwork.of(level.getBlockState(entry.controllerPos()));
            QuantityDiskAccess access = QuantityDiskAccess.at(quantity, level,
                    entry.controllerPos(), player);
            if (access == null) {
                return null;
            }
            return NetworkQuantityDiskBackend.mount(player, store, access, id,
                    name, icon, Set.of("generator:" + entry.generatorId()));
        }
        GeneratorProvider provider = new GeneratorProvider(
                id, network.handler(), identities(id, entry, network, level),
                icon.getHoverName(), icon.copyWithCount(1), legacyName);
        try {
            return ItemHandlerDiskBackend.mount(player, store, provider, icon, id, true);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 设置页展示发生器来源所需的服务端权威信息。 */
    public record SourceInfo(String name, String detail, UUID owner) {
    }

    /**
     * 重新解析发生器磁盘的来源展示信息；不是所有者、索引/维度失效时返回 null。
     *
     * <p>名称取真实锚点物品形态，详情包含锚点方块 id、维度与坐标；Beyond Dimensions
     * 额外带真实网络 id。这里只读展示元数据，不改变任何磁盘或网络状态。
     */
    public static SourceInfo sourceInfo(ServerPlayer player, DiskId id) {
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
        ServerLevel level = StorageGeneratorIndex.levelOf(player.getServer(), entry.dimension());
        if (level == null) {
            return null;
        }
        BlockState anchorState = level.getBlockState(entry.controllerPos());
        ItemStack icon = anchorDisplayStack(level, entry.controllerPos());
        String blockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(anchorState.getBlock()).toString();
        BlockPos pos = entry.controllerPos();
        StringBuilder detail = new StringBuilder(blockId).append(" · ")
                .append(entry.dimension()).append(" @ ")
                .append(pos.getX()).append(", ").append(pos.getY()).append(", ").append(pos.getZ());
        QuantityNetwork network = QuantityNetwork.of(anchorState);
        if (network == QuantityNetwork.BD) {
            String netId = beyondDimensionsNetId(network.identities(level, pos));
            if (netId != null) {
                detail.append(" · net ").append(netId);
            }
        }
        return new SourceInfo(icon.getHoverName().getString(), detail.toString(), entry.owner());
    }

    private static String beyondDimensionsNetId(Set<String> identities) {
        if (identities != null) {
            for (String identity : identities) {
                if (identity != null && identity.startsWith("beyonddimensions_net:")) {
                    return identity.substring("beyonddimensions_net:".length());
                }
            }
        }
        return null;
    }

    /** 全部可用的发生器后端，供路径规则和资源管理器额外磁盘使用。 */
    public static List<DiskBackend> extraBackends(ServerPlayer player) {
        if (player == null || !LocatorAccess.installed(player)) {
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

    /**
     * 发生器磁盘的名称/图标来自真实锚点物品形式；没有有效物品形式时才回退到发生器自身。
     */
    @SuppressWarnings("deprecation")
    private static ItemStack anchorDisplayStack(ServerLevel level, BlockPos pos) {
        if (level != null && pos != null) {
            try {
                BlockState state = level.getBlockState(pos);
                ItemStack clone = state.getBlock().getCloneItemStack(level, pos, state);
                if (clone != null && !clone.isEmpty()) {
                    return clone.copyWithCount(1);
                }
            } catch (RuntimeException | LinkageError failure) {
                // 回退到发生器物品，绝不让显示名解析影响磁盘可用性。
            }
        }
        return new ItemStack(ModBlocks.STORAGE_GENERATOR.get());
    }

    /** 旧存档里发生器磁盘曾以发生器物品名作为默认名；这是唯一可证明的旧默认值。 */
    static String legacyGeneratorName() {
        return new ItemStack(ModBlocks.STORAGE_GENERATOR.get()).getHoverName().getString();
    }

    /**
     * 只把可证明的旧默认名迁移到锚点默认名；其它名称视为玩家自定义并保留。
     */
    static String migrateGeneratorName(String currentName, String anchorName, String legacyName) {
        if (anchorName == null || anchorName.isBlank()) {
            return currentName;
        }
        if (currentName == null || currentName.isBlank()) {
            return anchorName;
        }
        return legacyName != null && currentName.equals(legacyName) ? anchorName : currentName;
    }

    record Live(ServerLevel level, StorageGeneratorBlockEntity generator) {
    }

    record Network(IItemHandler handler, GeneratorTopology.Scan scan, boolean tom,
                           boolean quantity) {
    }

    private static DiskInfo describe(ServerPlayer player, StorageGeneratorIndex.Entry entry,
                                     StorageGeneratorIndex index) {
        Network network = provenNetwork(player, entry, index);
        if (network == null) {
            return null;
        }
        ServerLevel level = StorageGeneratorIndex.levelOf(player.getServer(), entry.dimension());
        if (level == null) {
            return null;
        }
        ItemStack icon = anchorDisplayStack(level, entry.controllerPos());
        String anchorName = icon.getHoverName().getString();
        String displayName = anchorName;
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store != null) {
            var disk = store.providerDisk(diskId(entry.generatorId()).wire(), anchorName);
            String migratedName = migrateGeneratorName(
                    disk.diskName(), anchorName, legacyGeneratorName());
            if (!migratedName.equals(disk.diskName())) {
                disk.renameDisk(migratedName);
            }
            displayName = migratedName;
        }
        Component name = Component.literal(displayName);
        Set<DiskCapability> capabilities = network.quantity()
                ? Set.of(DiskCapability.QUANTITY)
                : Set.of(DiskCapability.ITEM_HANDLER);
        return new DiskInfo(diskId(entry.generatorId()), name, icon, capabilities);
    }

    /**
     * 重新解析并以基线/边界/重复挂载规则证明网络；成功时可能更新基线。
     */
    static Network provenNetwork(ServerPlayer player, StorageGeneratorIndex.Entry entry,
                                         StorageGeneratorIndex index) {
        Live live = liveGenerator(player, entry);
        if (live == null) {
            return null;
        }
        if (QuantityControllers.isControllerBlock(live.level().getBlockState(entry.controllerPos()))) {
            return provenQuantityNetwork(player, live.level(), entry, index);
        }
        Network network = readNetwork(live.level(), entry);
        if (network == null) {
            return null;
        }
        GeneratorTopology.Verdict verdict = GeneratorTopology.evaluate(
                network.scan(), index.baseline(entry.generatorId()));
        if (verdict == GeneratorTopology.Verdict.INCOMPLETE) {
            return null;
        }
        if (conflictsWithEarlier(index, entry, network.scan(), live.level())) {
            return null;
        }
        if (verdict == GeneratorTopology.Verdict.REBUILD) {
            index.setBaseline(entry.generatorId(),
                    GeneratorTopology.Baseline.of(network.scan()));
        }
        return network;
    }

    /**
     * 数量型网络每次直接重新解析锚点：AE2/RS 必须在线且满足各自能量与权限要求，
     * Beyond Dimensions 必须仍存在且查看者是网络成员。
     *
     * <p>同一个真实网络最多挂一台发生器。网络身份而不是方块位置用于去重；BD 的网络 id
     * 是跨维度全局身份，因此另一台发生器位于其他维度时也必须读取其真实维度后再比较。
     */
    static Network provenQuantityNetwork(ServerPlayer player, ServerLevel level,
                                           StorageGeneratorIndex.Entry entry,
                                           StorageGeneratorIndex index) {
        BlockPos anchorPos = entry.controllerPos();
        if (!QuantityControllers.usable(level, anchorPos, player)
                || quantityNetworkConflict(level, entry, index)) {
            return null;
        }
        LinkedHashSet<Long> anchorOnly = new LinkedHashSet<>();
        anchorOnly.add(anchorPos.asLong());
        return new Network(null, new GeneratorTopology.Scan(anchorOnly, Set.of(), true), false, true);
    }

    static boolean quantityNetworkConflict(ServerLevel level, StorageGeneratorIndex.Entry entry,
                                           StorageGeneratorIndex index) {
        QuantityNetwork kind = QuantityNetwork.of(level.getBlockState(entry.controllerPos()));
        if (kind == null) {
            return true;
        }
        Set<String> identities = kind.identities(level, entry.controllerPos());
        if (identities == null) {
            return true;
        }
        for (StorageGeneratorIndex.Entry other : index.entries()) {
            if (other.generatorId().equals(entry.generatorId())
                    || !index.isEarlier(other.generatorId(), entry.generatorId())
                    || !entryLive(level.getServer(), other)) {
                continue;
            }
            ServerLevel otherLevel = StorageGeneratorIndex.levelOf(level.getServer(), other.dimension());
            if (otherLevel == null) {
                continue;
            }
            QuantityNetwork otherKind = QuantityNetwork.of(
                    otherLevel.getBlockState(other.controllerPos()));
            if (otherKind != kind) {
                continue;
            }
            Set<String> otherIdentities = otherKind.identities(otherLevel, other.controllerPos());
            if (otherIdentities != null
                    && !java.util.Collections.disjoint(identities, otherIdentities)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 读取当前锚点的真实网络。
     *
     * <p>精妙存储的控制器自己会报告全部储存块位置，任一未加载即失败；Storage Drawers
     * 会交叉核对控制器缓存与完整节点扫描；Tom 的网络扫描会跳过未加载节点，因此额外携带
     * “边界是否完整”，由调用方与基线比较。
     */
    static Network readNetwork(ServerLevel level, StorageGeneratorIndex.Entry entry) {
        BlockPos anchorPos = entry.controllerPos();
        BlockState state = level.getBlockState(anchorPos);
        if (QuantityControllers.isControllerBlock(state)) {
            if (!QuantityControllers.available()) {
                return null;
            }
            // 仅供放置时记录一个保守基线；实际解析走 provenQuantityNetwork，逐次校验能量/权限。
            LinkedHashSet<Long> anchorOnly = new LinkedHashSet<>();
            anchorOnly.add(anchorPos.asLong());
            return new Network(null, new GeneratorTopology.Scan(anchorOnly, Set.of(), true),
                    false, true);
        }
        if (ControllerNetworkAccess.isControllerBlock(state)) {
            if (!ControllerNetworkAccess.available()) {
                return null;
            }
            ControllerNetworkAccess.Snapshot snapshot =
                    ControllerNetworkAccess.snapshot(level, anchorPos);
            if (snapshot == null) {
                return null;
            }
            LinkedHashSet<Long> positions = new LinkedHashSet<>();
            positions.add(anchorPos.asLong());
            for (BlockPos pos : snapshot.storagePositions()) {
                if (!level.isLoaded(pos)) {
                    return null;
                }
                positions.add(pos.asLong());
            }
            return new Network(snapshot.handler(),
                    new GeneratorTopology.Scan(positions, positions, true), false, false);
        }
        if (StorageDrawersNetworkAccess.isControllerBlock(state)) {
            if (!StorageDrawersNetworkAccess.available()) {
                return null;
            }
            StorageDrawersNetworkAccess.Snapshot snapshot =
                    StorageDrawersNetworkAccess.snapshot(level, anchorPos);
            if (snapshot == null) {
                return null;
            }
            return new Network(snapshot.handler(),
                    new GeneratorTopology.Scan(longs(snapshot.nodes()),
                            longs(snapshot.inventories()), true), false, false);
        }
        if (TomNetworkAccess.isConnectorBlock(state)) {
            if (!TomNetworkAccess.available()) {
                return null;
            }
            TomNetworkAccess.Snapshot snapshot = TomNetworkAccess.snapshot(level, anchorPos);
            if (snapshot == null) {
                return null;
            }
            return new Network(snapshot.handler(),
                    new GeneratorTopology.Scan(longs(snapshot.nodes()),
                            longs(snapshot.inventories()), snapshot.boundaryComplete()),
                    true, false);
        }
        return null;
    }

    /**
     * 同一真实库存只能挂载一次。
     *
     * <p>先登记的发生器优先；后来者一旦与更早记录的基线相交就不可见。另一个发生器还没有
     * 基线时，用当前拓扑是否包含它的锚点位置做保守判断，避免两个新发生器同时挂载。
     */
    static boolean conflictsWithEarlier(StorageGeneratorIndex index,
                                                StorageGeneratorIndex.Entry self,
                                                GeneratorTopology.Scan scan,
                                                ServerLevel level) {
        Set<Long> mine = scan.all();
        for (StorageGeneratorIndex.Entry other : index.entries()) {
            if (other.generatorId().equals(self.generatorId())
                    || !other.dimension().equals(self.dimension())
                    || !index.isEarlier(other.generatorId(), self.generatorId())) {
                continue;
            }
            if (!entryLive(level.getServer(), other)) {
                continue;
            }
            if (QuantityControllers.isControllerBlock(
                    level.getBlockState(other.controllerPos()))) {
                // RS 网络的成员无法用位置集合证明；同网/重叠由 RS 自己的网络身份与
                // 跨盘“无法证明分离”规则处理，不能拿锚点位置做假阳性交集。
                continue;
            }
            GeneratorTopology.Baseline baseline = index.baseline(other.generatorId());
            if (baseline == null) {
                Network otherNetwork = readNetwork(level, other);
                if (otherNetwork != null && otherNetwork.scan().boundaryComplete()) {
                    baseline = GeneratorTopology.Baseline.of(otherNetwork.scan());
                    index.setBaseline(other.generatorId(), baseline);
                }
            }
            if (baseline != null) {
                if (GeneratorTopology.intersects(mine, baseline.all())) {
                    return true;
                }
            } else if (mine.contains(other.controllerPos().asLong())) {
                return true;
            }
        }
        return false;
    }

    static Live liveGenerator(ServerPlayer player, StorageGeneratorIndex.Entry entry) {
        if (player == null || entry == null || !entry.owner().equals(player.getUUID())) {
            return null;
        }
        ServerLevel level = StorageGeneratorIndex.levelOf(player.getServer(), entry.dimension());
        return liveGenerator(level, entry, player);
    }

    /**
     * 按索引位置重新读取真实方块实体。{@code viewer} 为 null 时只做身份/方块校验，
     * 供服务端启动恢复票据使用；有 viewer 时必须是所有者。
     */
    static Live liveGenerator(ServerLevel level, StorageGeneratorIndex.Entry entry,
                              ServerPlayer viewer) {
        if (level == null || entry == null) {
            return null;
        }
        if (viewer != null && !entry.owner().equals(viewer.getUUID())) {
            return null;
        }
        if (!level.isLoaded(entry.pos())) {
            return null;
        }
        BlockEntity blockEntity = level.getBlockEntity(entry.pos());
        if (!(blockEntity instanceof StorageGeneratorBlockEntity generator)) {
            return null;
        }
        if (!generator.isReady()) {
            generator.reconcile();
        }
        if (!generator.isReady()
                || !generator.getBlockPos().equals(entry.pos())
                || !entry.generatorId().equals(generator.generatorId())
                || !entry.owner().equals(generator.ownerId())
                || !entry.controllerPos().equals(generator.controllerPos())) {
            return null;
        }
        if (!isAnchorBlock(level.getBlockState(entry.controllerPos()))) {
            return null;
        }
        return new Live(level, generator);
    }

    private static void captureBaseline(ServerLevel level, StorageGeneratorIndex.Entry entry,
                                        StorageGeneratorIndex index) {
        try {
            Network network = readNetwork(level, entry);
            if (network == null || !network.scan().boundaryComplete()) {
                return;
            }
            index.setBaseline(entry.generatorId(), GeneratorTopology.Baseline.of(network.scan()));
        } catch (RuntimeException | LinkageError failure) {
            // 首次扫描失败不影响放置；下一次解析会再次尝试。
        }
    }

    static boolean entryLive(MinecraftServer server, StorageGeneratorIndex.Entry entry) {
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

    static boolean anchorRuntimeAvailable(BlockState state) {
        if (ControllerNetworkAccess.isControllerBlock(state)) {
            return ControllerNetworkAccess.available();
        }
        if (TomNetworkAccess.isConnectorBlock(state)) {
            return TomNetworkAccess.available();
        }
        if (StorageDrawersNetworkAccess.isControllerBlock(state)) {
            return StorageDrawersNetworkAccess.available();
        }
        if (QuantityControllers.isControllerBlock(state)) {
            return QuantityControllers.available();
        }
        return false;
    }

    /** 当前锚点方块无法识别时，是否可能属于一个暂时缺失的可选模组。 */
    static boolean missingOptionalMod(BlockState state, ServerLevel level) {
        if (state == null || state.isAir()) {
            return !ControllerNetworkAccess.available()
                    || !TomNetworkAccess.available()
                    || !StorageDrawersNetworkAccess.available()
                    || !QuantityNetwork.RS.available() || !QuantityNetwork.AE2.available()
                    || !QuantityNetwork.BD.available();
        }
        return false;
    }

    private static Set<Long> longs(Set<BlockPos> positions) {
        LinkedHashSet<Long> result = new LinkedHashSet<>();
        for (BlockPos pos : positions) {
            if (pos != null) {
                result.add(pos.asLong());
            }
        }
        return result;
    }

    /** 当前玩家可见发生器网络的稳定 token；无线终端用同一组 token 去重。 */
    public static Set<String> visibleNetworkIdentities(ServerPlayer player) {
        if (player == null || !LocatorAccess.installed(player)) {
            return Set.of();
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(player.getServer());
        if (index == null) {
            return Set.of();
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (StorageGeneratorIndex.Entry entry : index.entriesFor(player.getUUID())) {
            try {
                Network network = provenNetwork(player, entry, index);
                if (network == null) {
                    continue;
                }
                ServerLevel level = StorageGeneratorIndex.levelOf(player.getServer(), entry.dimension());
                if (level != null) {
                    result.addAll(networkTokens(level, entry, network));
                }
            } catch (RuntimeException | LinkageError failure) {
                // 单个发生器网络不可证明时只跳过它自己。
            }
        }
        return Set.copyOf(result);
    }

    private static Set<String> networkTokens(ServerLevel level,
                                             StorageGeneratorIndex.Entry entry,
                                             Network network) {
        LinkedHashSet<String> tokens = new LinkedHashSet<>();
        if (network.quantity()) {
            QuantityNetwork quantity = QuantityNetwork.of(level.getBlockState(entry.controllerPos()));
            if (quantity != null) {
                Set<String> identities = quantity.identities(level, entry.controllerPos());
                if (identities != null) {
                    tokens.addAll(identities);
                }
            }
            return tokens;
        }
        String dimension = entry.dimension();
        if (network.tom()) {
            for (Long node : network.scan().nodes()) {
                if (TomNetworkAccess.isConnectorBlock(
                        level.getBlockState(BlockPos.of(node)))) {
                    tokens.add("tom_connector:" + dimension + ":" + node);
                }
            }
            java.util.TreeSet<String> sorted = new java.util.TreeSet<>();
            for (Long node : network.scan().nodes()) {
                sorted.add(dimension + ":" + node);
            }
            if (!sorted.isEmpty()) {
                tokens.add("tom_network:" + String.join(",", sorted));
            }
            tokens.add("tom_connector:" + dimension + ":" + entry.controllerPos().asLong());
        } else {
            tokens.add("controller:" + dimension + ":" + entry.controllerPos().asLong());
            tokens.add("storage_generator:" + entry.generatorId());
        }
        return tokens;
    }

    private static Set<String> identities(DiskId id, StorageGeneratorIndex.Entry entry,
                                          Network network, ServerLevel level) {
        LinkedHashSet<String> identities = new LinkedHashSet<>();
        identities.add("drive:" + id.wire());
        identities.add("generator:" + entry.generatorId());
        identities.addAll(networkTokens(level, entry, network));
        for (Long pos : network.scan().nodes()) {
            identities.add("network:" + entry.dimension() + ":" + pos);
        }
        for (Long pos : network.scan().inventories()) {
            identities.add("storage:" + entry.dimension() + ":" + pos);
        }
        return Set.copyOf(identities);
    }

    /** 只用于把真实锚点 handler 交给通用槽位后端；不向公开 API 暴露可选模组类型。 */
    private record GeneratorProvider(DiskId id, IItemHandler handler, Set<String> identities,
                                     Component displayName, ItemStack icon, String legacyName)
            implements ItemDiskProvider {

        @Override
        public DiskId identify(ItemStack stack) {
            return id;
        }

        @Override
        public Component displayName(ItemStack stack) {
            return displayName;
        }

        @Override
        public ItemStack icon(ItemStack stack) {
            return icon.copyWithCount(1);
        }

        @Override
        public String migrateName(String currentName, String defaultName) {
            return migrateGeneratorName(currentName, defaultName, legacyName);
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
            // 只改磁盘元数据/显示名，不改锚点物品或方块；真实改名由 ItemHandlerDiskBackend
            // 写回 PlayerDisk，重新挂载时 migrateName 会保留这个自定义名。
            return true;
        }

        @Override
        public void save(ItemStack stack) {
        }
    }
}
