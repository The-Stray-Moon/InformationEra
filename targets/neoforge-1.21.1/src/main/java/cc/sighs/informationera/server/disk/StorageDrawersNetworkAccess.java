package cc.sighs.informationera.server.disk;

import com.jaquadro.minecraft.storagedrawers.api.storage.IControlGroup;
import com.jaquadro.minecraft.storagedrawers.api.storage.IDrawerGroup;
import com.jaquadro.minecraft.storagedrawers.api.storage.INetworked;
import com.jaquadro.minecraft.storagedrawers.block.tile.BlockEntityController;
import com.jaquadro.minecraft.storagedrawers.block.tile.BlockEntityControllerIO;
import com.jaquadro.minecraft.storagedrawers.block.tile.BlockEntityDrawers;
import com.jaquadro.minecraft.storagedrawers.config.ModCommonConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Storage Drawers 13.11.4（NeoForge 1.21.1）的最小隔离适配器。
 *
 * <p>只接受真正的抽屉控制器 {@code storagedrawers:controller} 及其 framed 变体作为锚点。
 * Controller IO 只是同一个控制器的代理方块，挂上去会重复暴露同一份库存，因此不作为锚点。
 *
 * <p>真实库存使用控制器自己的 NeoForge {@code ItemHandler} 能力：控制器把手下的抽屉合并成
 * 一个 handler，过滤、优先级、锁定、void、升级等语义仍由 Storage Drawers 自己执行。本类
 * 不创建第二份库存，也不缓存 handler。
 *
 * <p>官方 API 只公开抽屉数量与每槽所属的 drawer group，不公开本地抽屉的方块位置。
 * 为了证明“整个网络都已加载”，这里按控制器自己的公开扫描规则（{@code INetworked} 方块、
 * 六方向连通、控制器范围配置、remote 节点）重新枚举节点，并与控制器自己报告的抽屉总数
 * 交叉核对。任一可达位置未加载、缺方块实体、抽屉组失效或数量不一致都返回 {@code null}，
 * 绝不把不完整网络当成空盘。
 */
public final class StorageDrawersNetworkAccess {

    public static final String MOD_ID = "storagedrawers";
    public static final ResourceLocation CONTROLLER_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "controller");
    public static final ResourceLocation FRAMED_CONTROLLER_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "framed_controller");

    /** 只按注册 id 识别；controller_io 是控制器代理，不能作为独立锚点。 */
    private static final List<ResourceLocation> CONTROLLER_IDS =
            List.of(CONTROLLER_ID, FRAMED_CONTROLLER_ID);

    private StorageDrawersNetworkAccess() {
    }

    /** 控制器合并 handler、完整节点位置与真实抽屉位置。 */
    public record Snapshot(IItemHandler handler, Set<BlockPos> nodes,
                           Set<BlockPos> inventories) {
        public Snapshot {
            nodes = Set.copyOf(nodes);
            inventories = Set.copyOf(inventories);
        }
    }

    /** Storage Drawers 加载时才允许解析它的类型。 */
    public static boolean available() {
        try {
            return ModList.get() != null && ModList.get().isLoaded(MOD_ID);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** 只按注册 id 判断，不加载 Storage Drawers 的 Java 类。 */
    public static boolean isControllerBlock(BlockState state) {
        if (state == null || state.isAir()) {
            return false;
        }
        for (ResourceLocation id : CONTROLLER_IDS) {
            Block block = BuiltInRegistries.BLOCK.get(id);
            if (block != null && state.is(block)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 重新解析控制器网络；任何可达位置不完整、控制器缓存不一致或能力缺失都返回 null。
     */
    public static Snapshot snapshot(ServerLevel level, BlockPos controllerPos) {
        if (level == null || controllerPos == null || !available()) {
            return null;
        }
        if (!level.isLoaded(controllerPos)
                || !isControllerBlock(level.getBlockState(controllerPos))) {
            return null;
        }
        try {
            return RuntimeAccess.snapshot(level, controllerPos);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 扫描结果是否可以作为完整网络交给通用槽位后端。 */
    static boolean consistent(Scan scan, int controllerDrawerCount, int handlerSlots) {
        return scan != null
                && scan.complete()
                && scan.drawerCount() > 0
                && scan.drawerCount() == controllerDrawerCount
                && handlerSlots == scan.drawerCount() + 1;
    }

    /** 运行期探测结果；测试可以完全绕开游戏世界构造这些值。 */
    enum NodeKind {
        /** 区块未加载：可能是网络的一部分，必须失败关闭。 */
        UNLOADED,
        /** 方块不是 INetworked，控制器不会继续穿过它。 */
        NOT_NETWORK,
        /** 方块属于另一台控制器，控制器不会继续穿过它。 */
        FOREIGN,
        /** 有效节点；drawerCount 为 0 表示 trim/控制器/Controller IO 等不提供抽屉的节点。 */
        NODE,
        /** 方块是 EntityBlock 却没有方块实体。 */
        MISSING_BLOCK_ENTITY,
        /** 抽屉组为空、已失效或无法读取。 */
        INVALID_DRAWERS
    }

    record Probe(NodeKind kind, int drawerCount) {
        static final Probe UNLOADED = new Probe(NodeKind.UNLOADED, 0);
        static final Probe NOT_NETWORK = new Probe(NodeKind.NOT_NETWORK, 0);
        static final Probe FOREIGN = new Probe(NodeKind.FOREIGN, 0);
        static final Probe NODE = new Probe(NodeKind.NODE, 0);
        static final Probe MISSING_BLOCK_ENTITY = new Probe(NodeKind.MISSING_BLOCK_ENTITY, 0);
        static final Probe INVALID_DRAWERS = new Probe(NodeKind.INVALID_DRAWERS, 0);

        static Probe drawers(int count) {
            return new Probe(NodeKind.NODE, count);
        }
    }

    /**
     * 与控制器 {@code populateRoot} 同构的扫描：从根开始按六方向遍历 INetworked 方块，
     * 深度按控制器原点计算，所有根共享 discovered 集合。
     */
    static final class Scan {

        private final Set<BlockPos> nodes = new LinkedHashSet<>();
        private final Set<BlockPos> inventories = new LinkedHashSet<>();
        private final Set<BlockPos> discovered = new LinkedHashSet<>();
        private final Set<BlockPos> processed = new LinkedHashSet<>();
        private final ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        private int drawerCount;
        private boolean complete = true;

        void populateRoot(BlockPos origin, BlockPos root, int range, boolean recursive,
                          Function<BlockPos, Probe> probe) {
            if (origin == null || root == null || range < 0 || probe == null) {
                complete = false;
                return;
            }
            queue.add(root);
            discovered.add(root);
            while (!queue.isEmpty()) {
                BlockPos coord = queue.removeFirst();
                if (depth(coord, origin) > range) {
                    continue;
                }
                Probe result;
                try {
                    result = probe.apply(coord);
                } catch (RuntimeException | LinkageError failure) {
                    result = null;
                }
                if (result == null) {
                    complete = false;
                    continue;
                }
                switch (result.kind()) {
                    case UNLOADED -> {
                        complete = false;
                        continue;
                    }
                    case NOT_NETWORK, FOREIGN -> {
                        continue;
                    }
                    case MISSING_BLOCK_ENTITY, INVALID_DRAWERS -> {
                        complete = false;
                        if (processed.add(coord)) {
                            nodes.add(coord);
                        }
                        continue;
                    }
                    case NODE -> {
                        if (processed.add(coord)) {
                            nodes.add(coord);
                            int count = result.drawerCount();
                            if (count < 0) {
                                complete = false;
                            } else if (count > 0) {
                                inventories.add(coord);
                                drawerCount += count;
                            }
                        }
                    }
                }
                if (!recursive) {
                    continue;
                }
                for (BlockPos neighbor : neighbors(coord)) {
                    if (discovered.add(neighbor)) {
                        queue.add(neighbor);
                    }
                }
            }
        }

        boolean complete() {
            return complete;
        }

        int drawerCount() {
            return drawerCount;
        }

        Set<BlockPos> nodes() {
            return Set.copyOf(nodes);
        }

        Set<BlockPos> inventories() {
            return Set.copyOf(inventories);
        }

        private static int depth(BlockPos pos, BlockPos origin) {
            return Math.max(Math.max(Math.abs(pos.getX() - origin.getX()),
                    Math.abs(pos.getY() - origin.getY())),
                    Math.abs(pos.getZ() - origin.getZ()));
        }

        private static BlockPos[] neighbors(BlockPos pos) {
            return new BlockPos[]{pos.west(), pos.east(), pos.south(), pos.north(),
                    pos.above(), pos.below()};
        }
    }

    /** 只在 Storage Drawers 已加载后解析；未安装时不会加载它的类型。 */
    private static final class RuntimeAccess {

        private RuntimeAccess() {
        }

        static Snapshot snapshot(ServerLevel level, BlockPos controllerPos) {
            BlockEntity blockEntity = level.getBlockEntity(controllerPos);
            if (!(blockEntity instanceof BlockEntityController controller)) {
                return null;
            }
            // 控制器每 100 tick 才刷新一次缓存；快照前强制刷新，确保 handler 与拓扑同源。
            controller.updateCache();
            if (!controller.isGroupValid()) {
                return null;
            }
            ModCommonConfig config = ModCommonConfig.INSTANCE;
            if (config == null || config.CONTROLLER == null || config.UPGRADES == null
                    || config.UPGRADES.remoteUpgrade == null) {
                return null;
            }
            int globalRange = config.CONTROLLER.controllerRange.get();
            int configuredRemoteRange = config.UPGRADES.remoteUpgrade.maxRange.get();
            int configuredRemoteGroupRange = config.UPGRADES.remoteUpgrade.maxGroupRange.get();
            if (globalRange < 0 || configuredRemoteRange < 0 || configuredRemoteGroupRange < 0) {
                return null;
            }
            int remoteRange = configuredRemoteRange > 0
                    ? Math.min(globalRange, configuredRemoteRange) : globalRange;
            int remoteGroupRange = configuredRemoteGroupRange > 0
                    ? Math.min(globalRange, configuredRemoteGroupRange) : globalRange;

            Scan scan = new Scan();
            scan.populateRoot(controllerPos, controllerPos, globalRange, true,
                    pos -> probe(level, pos, controller));
            for (INetworked remote : controller.getBoundRemoteNodes()) {
                if (remote == null || remote.getBoundControlGroup() != controller
                        || !(remote instanceof BlockEntity remoteEntity)) {
                    continue;
                }
                boolean recursive = remote.canRecurseSearch();
                int range = recursive ? remoteGroupRange : remoteRange;
                scan.populateRoot(controllerPos, remoteEntity.getBlockPos(), range, recursive,
                        pos -> probe(level, pos, controller));
            }

            IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK,
                    controllerPos, null);
            int slots = handler == null ? -1 : handler.getSlots();
            if (!consistent(scan, controller.getDrawerCount(), slots)) {
                return null;
            }
            return new Snapshot(handler, scan.nodes(), scan.inventories());
        }

        private static Probe probe(ServerLevel level, BlockPos pos,
                                   BlockEntityController controller) {
            if (!level.isLoaded(pos)) {
                return Probe.UNLOADED;
            }
            BlockState state = level.getBlockState(pos);
            Block block = state.getBlock();
            if (!(block instanceof INetworked networked)) {
                return Probe.NOT_NETWORK;
            }
            IControlGroup bound = networked.getBoundControlGroup();
            if (bound != null && bound != controller) {
                return Probe.FOREIGN;
            }
            BlockEntity blockEntity = level.getBlockEntity(pos);
            if (blockEntity == null) {
                return block instanceof EntityBlock ? Probe.MISSING_BLOCK_ENTITY : Probe.NODE;
            }
            if (blockEntity instanceof BlockEntityController
                    || blockEntity instanceof BlockEntityControllerIO) {
                // 控制器与 Controller IO 都是代理，本身不贡献抽屉槽位。
                return Probe.NODE;
            }
            if (blockEntity instanceof BlockEntityDrawers drawers) {
                IDrawerGroup group = drawers.getGroup();
                if (group == null || !group.isGroupValid()) {
                    return Probe.INVALID_DRAWERS;
                }
                return Probe.drawers(group.getDrawerCount());
            }
            IDrawerGroup group =
                    com.jaquadro.minecraft.storagedrawers.capabilities.Capabilities.DRAWER_GROUP
                            .getCapability(level, pos);
            if (group == null) {
                return Probe.NODE;
            }
            if (!group.isGroupValid()) {
                return Probe.INVALID_DRAWERS;
            }
            return Probe.drawers(group.getDrawerCount());
        }
    }
}
