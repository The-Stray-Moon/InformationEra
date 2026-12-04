package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.items.IItemHandler;
import com.tom.storagemod.block.IInventoryCable;
import com.tom.storagemod.block.entity.IInventoryConnector;
import com.tom.storagemod.block.entity.InventoryConnectorBlockEntity;
import com.tom.storagemod.inventory.IInventoryAccess;
import com.tom.storagemod.util.BlockFace;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Tom's Simple Storage 的最小隔离适配器。
 *
 * <p>只接受真正注册为 {@code toms_storage:inventory_connector} 的库存连接器作为发生器
 * 锚点；终端、电缆代理和无线连接器都不会被当成整张网络。网络探测使用 Tom 自己的
 * {@code IInventoryCable.nextScan}/{@code canConnectFrom} 规则，指向未加载区块的扫描面
 * 会把边界标记为不完整，绝不会把局部网络当成完整网络。
 *
 * <p>真实的 {@link IItemHandler} 是连接器自己的合并 handler，因此 Tom 的过滤器、优先级和
 * 剩余语义仍由 Tom 自己执行。任何 Tom 类型链接失败、未知连接器类型、过期的合并 handler
 * 都返回 {@code null}。
 */
public final class TomNetworkAccess {

    public static final String MOD_ID = "toms_storage";
    public static final ResourceLocation CONNECTOR_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "inventory_connector");

    private TomNetworkAccess() {
    }

    /**
     * 当前已加载、可证明的 Tom 网络。
     *
     * @param handler           连接器自己的合并 handler
     * @param nodes             电缆、连接器和接口等拓扑节点（含锚点）
     * @param inventories       已加载的库存方块位置
     * @param boundaryComplete  扫描没有在未加载区块处中断
     */
    public record Snapshot(IItemHandler handler, Set<BlockPos> nodes,
                           Set<BlockPos> inventories, boolean boundaryComplete) {
        public Snapshot {
            nodes = Set.copyOf(nodes);
            inventories = Set.copyOf(inventories);
        }
    }

    public static boolean available() {
        try {
            return ModList.get().isLoaded(MOD_ID);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** 只按注册 id 判断，不加载 Tom 的 Java 类。 */
    public static boolean isConnectorBlock(BlockState state) {
        return state != null && !state.isAir()
                && state.is(BuiltInRegistries.BLOCK.get(CONNECTOR_ID));
    }

    /**
     * 解析连接器所在的整张网络；锚点不是库存连接器、网络含无法枚举的连接器类型、
     * 合并 handler 缺失或扫描跨越未加载区块时返回 {@code null} 或标记边界不完整。
     */
    public static Snapshot snapshot(ServerLevel level, BlockPos connectorPos) {
        if (level == null || connectorPos == null || !available()) {
            return null;
        }
        if (!level.isLoaded(connectorPos) || !isConnectorBlock(level.getBlockState(connectorPos))) {
            return null;
        }
        try {
            return RuntimeAccess.snapshot(level, connectorPos);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 只在 Tom 已加载后解析；未安装时不会加载 Tom 的类型。 */
    private static final class RuntimeAccess {

        private RuntimeAccess() {
        }

        static Snapshot snapshot(ServerLevel level, BlockPos anchorPos) {
            BlockEntity blockEntity = level.getBlockEntity(anchorPos);
            if (!(blockEntity instanceof InventoryConnectorBlockEntity anchor)) {
                return null;
            }
            ScanResult scan = scan(level, anchorPos, anchor);
            if (scan == null) {
                return null;
            }
            if (scan.cold()) {
                for (InventoryConnectorBlockEntity connector : scan.connectors()) {
                    if (!connector.getConnectedInventories().isEmpty()) {
                        continue;
                    }
                    connector.updateServer();
                }
                scan = scan(level, anchorPos, anchor);
                if (scan == null) {
                    return null;
                }
            }
            IInventoryAccess access = anchor.getInventoryAccess();
            if (access == null) {
                return null;
            }
            Object platform = access.getPlatformHandler();
            if (!(platform instanceof IItemHandler handler)) {
                return null;
            }
            return new Snapshot(handler, scan.nodes(), scan.inventories(),
                    scan.boundaryComplete());
        }

        /**
         * 按 Tom 自己的连接规则遍历已加载的电缆/连接器。任何扫描面指向未加载区块都会
         * 把边界标记为不完整；发现非 {@link InventoryConnectorBlockEntity} 的连接器时
         * 直接返回 {@code null}，因为无法从它们的合并视图还原真实库存位置。
         */
        private static ScanResult scan(ServerLevel level, BlockPos anchorPos,
                                       InventoryConnectorBlockEntity anchor) {
            LinkedHashSet<BlockPos> visited = new LinkedHashSet<>();
            LinkedHashSet<BlockPos> nodes = new LinkedHashSet<>();
            LinkedHashSet<BlockPos> inventories = new LinkedHashSet<>();
            List<InventoryConnectorBlockEntity> connectors = new ArrayList<>();
            ArrayDeque<BlockFace> queue = new ArrayDeque<>();
            boolean[] boundaryComplete = {true};

            visited.add(anchorPos);
            nodes.add(anchorPos);
            connectors.add(anchor);
            collectInventories(level, anchor, inventories, boundaryComplete);
            enqueue(level, anchor, anchorPos, queue);

            while (!queue.isEmpty()) {
                BlockFace face = queue.poll();
                BlockPos pos = face.pos();
                if (visited.contains(pos)) {
                    continue;
                }
                if (!level.isLoaded(pos)) {
                    visited.add(pos);
                    boundaryComplete[0] = false;
                    continue;
                }
                BlockState state = level.getBlockState(pos);
                Block block = state.getBlock();
                if (!(block instanceof IInventoryCable cable)) {
                    visited.add(pos);
                    continue;
                }
                if (face.from() != null && !cable.canConnectFrom(state, face.from())) {
                    continue;
                }
                visited.add(pos);
                nodes.add(pos);
                BlockEntity at = level.getBlockEntity(pos);
                if (isConnectorBlock(state) && !(at instanceof InventoryConnectorBlockEntity)) {
                    // 连接器方块没有可用的库存连接器方块实体：不能证明它的库存成员。
                    return null;
                }
                if (at instanceof IInventoryConnector) {
                    if (!(at instanceof InventoryConnectorBlockEntity connector)) {
                        // 电缆连接器/无线连接器会合并无法按方块位置枚举的库存，安全拒绝。
                        return null;
                    }
                    connectors.add(connector);
                    collectInventories(level, connector, inventories, boundaryComplete);
                    for (BlockFace iface : connector.getInterfaces()) {
                        queue.add(iface);
                    }
                }
                for (BlockFace next : cable.nextScan(level, state, pos)) {
                    queue.add(next);
                }
            }
            return new ScanResult(nodes, inventories, boundaryComplete[0],
                    connectors);
        }

        private static void enqueue(ServerLevel level, InventoryConnectorBlockEntity connector,
                                    BlockPos pos, ArrayDeque<BlockFace> queue) {
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof IInventoryCable cable)) {
                return;
            }
            for (BlockFace face : cable.nextScan(level, state, pos)) {
                queue.add(face);
            }
            for (BlockFace face : connector.getInterfaces()) {
                queue.add(face);
            }
        }

        private static void collectInventories(ServerLevel level,
                                               InventoryConnectorBlockEntity connector,
                                               Set<BlockPos> inventories,
                                               boolean[] boundaryComplete) {
            for (BlockPos pos : connector.getConnectedBlocks()) {
                if (pos == null) {
                    continue;
                }
                if (!level.isLoaded(pos)) {
                    boundaryComplete[0] = false;
                    continue;
                }
                inventories.add(pos.immutable());
            }
        }

        private static boolean cold(List<InventoryConnectorBlockEntity> connectors) {
            for (InventoryConnectorBlockEntity connector : connectors) {
                if (connector.getConnectedInventories().isEmpty()) {
                    return true;
                }
            }
            return false;
        }
    }

    private record ScanResult(Set<BlockPos> nodes, Set<BlockPos> inventories,
                              boolean boundaryComplete,
                              List<InventoryConnectorBlockEntity> connectors) {
        ScanResult {
            nodes = Set.copyOf(nodes);
            inventories = Set.copyOf(inventories);
            connectors = List.copyOf(connectors);
        }

        boolean cold() {
            return RuntimeAccess.cold(connectors);
        }
    }
}
