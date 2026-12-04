package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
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
    private static final ResourceLocation ADV_WIRELESS_TERMINAL_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "adv_wireless_terminal");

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

    /** 普通 wireless_terminal 没有持久链接，绝不能当成盘；只有 adv 终端。 */
    public static boolean isAdvancedTerminal(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && ADV_WIRELESS_TERMINAL_ID.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    public static GlobalPos terminalLink(ItemStack stack) {
        if (!available() || !isAdvancedTerminal(stack)) {
            return null;
        }
        try {
            return RuntimeAccess.terminalLink(stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    public static Set<String> terminalIdentities(ServerPlayer player, ItemStack stack) {
        if (player == null || !available()) {
            return null;
        }
        try {
            return RuntimeAccess.terminalIdentities(player, stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    public static List<RefinedStorageNetworkAccess.Entry> terminalSnapshot(ServerPlayer player,
                                                                           ItemStack stack) {
        if (player == null || !available()) {
            return null;
        }
        try {
            return RuntimeAccess.terminalSnapshot(player, stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    public static long terminalCount(ServerPlayer player, ItemStack stack, ItemStack probe) {
        if (player == null || !available()) {
            return -1L;
        }
        try {
            return RuntimeAccess.terminalCount(player, stack, probe);
        } catch (RuntimeException | LinkageError failure) {
            return -1L;
        }
    }

    public static long terminalInsert(ServerPlayer player, ItemStack stack,
                                      ItemStack probe, long amount) {
        if (player == null || !available()) {
            return 0L;
        }
        try {
            return RuntimeAccess.terminalInsert(player, stack, probe, amount);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    public static long terminalExtract(ServerPlayer player, ItemStack stack,
                                       ItemStack probe, long amount) {
        if (player == null || !available()) {
            return 0L;
        }
        try {
            return RuntimeAccess.terminalExtract(player, stack, probe, amount);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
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

        static GlobalPos terminalLink(ItemStack stack) {
            if (!isAdvancedTerminal(stack)) {
                return null;
            }
            com.tom.storagemod.components.WorldPos bound = stack.get(
                    com.tom.storagemod.Content.boundPosComponent.get());
            return bound == null ? null : GlobalPos.of(bound.dim(), bound.pos());
        }

        static Set<String> terminalIdentities(ServerPlayer player, ItemStack stack) {
            var terminal = terminal(player, stack);
            return terminal == null ? null : identities(terminal);
        }

        static List<RefinedStorageNetworkAccess.Entry> terminalSnapshot(ServerPlayer player,
                                                                        ItemStack stack) {
            var terminal = terminal(player, stack);
            if (terminal == null) {
                return null;
            }
            IItemHandler handler = terminalHandler(terminal);
            if (handler == null) {
                return null;
            }
            List<RefinedStorageNetworkAccess.Entry> result = new ArrayList<>();
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                ItemStack item = handler.getStackInSlot(slot);
                if (item == null || item.isEmpty()) {
                    continue;
                }
                result.add(new RefinedStorageNetworkAccess.Entry(item, item.getCount()));
            }
            return List.copyOf(result);
        }

        static long terminalCount(ServerPlayer player, ItemStack stack, ItemStack probe) {
            if (probe == null || probe.isEmpty()) {
                return -1L;
            }
            var terminal = terminal(player, stack);
            if (terminal == null) {
                return -1L;
            }
            IItemHandler handler = terminalHandler(terminal);
            if (handler == null) {
                return -1L;
            }
            long total = 0L;
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                ItemStack item = handler.getStackInSlot(slot);
                if (item != null && !item.isEmpty()
                        && ItemStack.isSameItemSameComponents(item, probe)) {
                    total += item.getCount();
                }
            }
            return total;
        }

        private static IItemHandler terminalHandler(
                com.tom.storagemod.block.entity.StorageTerminalBlockEntity terminal) {
            if (!(terminal.getLevel() instanceof ServerLevel level) || terminal.isRemoved()) {
                return null;
            }
            BlockState state = level.getBlockState(terminal.getBlockPos());
            if (!(state.getBlock() instanceof com.tom.storagemod.block.AbstractStorageTerminalBlock)) {
                return null;
            }
            Direction facing = state.getValue(com.tom.storagemod.block.AbstractStorageTerminalBlock.FACING);
            com.tom.storagemod.block.AbstractStorageTerminalBlock.TerminalPos terminalPos =
                    state.getValue(com.tom.storagemod.block.AbstractStorageTerminalBlock.TERMINAL_POS);
            if (terminalPos == com.tom.storagemod.block.AbstractStorageTerminalBlock.TerminalPos.UP) {
                facing = Direction.UP;
            } else if (terminalPos == com.tom.storagemod.block.AbstractStorageTerminalBlock.TerminalPos.DOWN) {
                facing = Direction.DOWN;
            }
            BlockPos accessPos = terminal.getBlockPos().relative(facing);
            var network = new com.tom.storagemod.inventory.NetworkInventory();
            network.onLoad(level, accessPos, facing.getOpposite(), terminal);
            var access = network.getAccess(level, terminal.getBlockPos());
            if (access == null) {
                return null;
            }
            Object handler = access.getPlatformHandler();
            return handler instanceof IItemHandler itemHandler ? itemHandler : null;
        }

        static long terminalInsert(ServerPlayer player, ItemStack stack, ItemStack probe,
                                   long amount) {
            if (probe == null || probe.isEmpty() || amount <= 0L) {
                return 0L;
            }
            var terminal = terminal(player, stack);
            if (terminal == null) {
                return 0L;
            }
            long remaining = amount;
            long accepted = 0L;
            while (remaining > 0L) {
                int chunk = (int) Math.min(remaining, probe.getMaxStackSize());
                ItemStack input = probe.copyWithCount(chunk);
                ItemStack leftover = terminal.pushStack(input);
                int moved = chunk - (leftover == null ? 0 : leftover.getCount());
                if (moved <= 0) {
                    break;
                }
                accepted += moved;
                remaining -= moved;
            }
            return accepted;
        }

        static long terminalExtract(ServerPlayer player, ItemStack stack, ItemStack probe,
                                    long amount) {
            if (probe == null || probe.isEmpty() || amount <= 0L) {
                return 0L;
            }
            var terminal = terminal(player, stack);
            if (terminal == null) {
                return 0L;
            }
            long remaining = amount;
            long extracted = 0L;
            while (remaining > 0L) {
                long chunk = Math.min(remaining, probe.getMaxStackSize());
                var pulled = terminal.pullStack(
                        new com.tom.storagemod.inventory.StoredItemStack(probe), chunk);
                if (pulled == null || pulled.getQuantity() <= 0L) {
                    break;
                }
                long moved = Math.min(chunk, pulled.getQuantity());
                extracted += moved;
                remaining -= moved;
            }
            return extracted;
        }

        private static com.tom.storagemod.block.entity.StorageTerminalBlockEntity terminal(
                ServerPlayer player, ItemStack stack) {
            if (player == null || stack == null || stack.isEmpty()
                    || !(stack.getItem() instanceof com.tom.storagemod.item.WirelessTerminal wireless)) {
                return null;
            }
            GlobalPos linked = terminalLink(stack);
            if (linked == null || player.getServer() == null) {
                return null;
            }
            ServerLevel level = player.getServer().getLevel(linked.dimension());
            if (level == null || !level.isLoaded(linked.pos())
                    || !level.getBlockState(linked.pos())
                    .is(com.tom.storagemod.StorageTags.REMOTE_ACTIVATE)) {
                return null;
            }
            BlockEntity blockEntity = level.getBlockEntity(linked.pos());
            if (!(blockEntity instanceof com.tom.storagemod.block.entity.StorageTerminalBlockEntity terminal)
                    || terminal.isRemoved()
                    || !terminal.canInteractWith(player, false)) {
                return null;
            }
            if (player.level() == level) {
                int range = wireless.getRange(player, stack);
                double distanceSquared = player.distanceToSqr(
                        linked.pos().getX() + 0.5,
                        linked.pos().getY() + 0.5,
                        linked.pos().getZ() + 0.5);
                if (range <= 0 || distanceSquared > (double) range * range) {
                    return null;
                }
            }
            return terminal;
        }

        private static Set<String> identities(
                com.tom.storagemod.block.entity.StorageTerminalBlockEntity terminal) {
            if (!(terminal.getLevel() instanceof ServerLevel level)) {
                return null;
            }
            String dimension = level.dimension().location().toString();
            LinkedHashSet<String> result = new LinkedHashSet<>();
            result.add("tom_terminal:" + dimension + ":" + terminal.getBlockPos().asLong());
            try {
                java.util.Collection<BlockPos> networkNodes =
                        com.tom.storagemod.inventory.InventoryCableNetwork.getNetwork(level)
                                .getNetworkNodes(terminal.getBlockPos());
                if (networkNodes != null) {
                    java.util.TreeSet<String> sorted = new java.util.TreeSet<>();
                    for (BlockPos node : networkNodes) {
                        if (node == null) {
                            continue;
                        }
                        sorted.add(dimension + ":" + node.asLong());
                        if (level.isLoaded(node) && isConnectorBlock(level.getBlockState(node))) {
                            result.add("tom_connector:" + dimension + ":" + node.asLong());
                        }
                    }
                    if (!sorted.isEmpty()) {
                        result.add("tom_network:" + String.join(",", sorted));
                    }
                }
            } catch (RuntimeException | LinkageError failure) {
                // 网络节点只用于去重；终端真实库存仍由 getStacks/push/pull 提供。
            }
            return Set.copyOf(result);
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
