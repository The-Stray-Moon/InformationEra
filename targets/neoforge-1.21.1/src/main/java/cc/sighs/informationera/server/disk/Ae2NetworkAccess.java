package cc.sighs.informationera.server.disk;

import appeng.api.config.Actionable;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.pathing.ControllerState;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** No AE2 types in the outer class's descriptors; resolve RuntimeAccess only when installed. */
final class Ae2NetworkAccess {
    private static final ResourceLocation CONTROLLER = ResourceLocation.fromNamespaceAndPath("ae2", "controller");
    private static final Set<ResourceLocation> WIRELESS_TERMINALS = Set.of(
            ResourceLocation.fromNamespaceAndPath("ae2", "wireless_terminal"),
            ResourceLocation.fromNamespaceAndPath("ae2", "wireless_crafting_terminal"));

    private Ae2NetworkAccess() {}

    static boolean available() {
        return ModList.get() != null && ModList.get().isLoaded("ae2");
    }

    static boolean isControllerBlock(BlockState state) {
        return state != null && CONTROLLER.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }

    static boolean isWirelessTerminal(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && WIRELESS_TERMINALS.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    static GlobalPos terminalLink(ItemStack stack) {
        if (!available() || !isWirelessTerminal(stack)) {
            return null;
        }
        try {
            return RuntimeAccess.terminalLink(stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    static Set<String> terminalIdentities(ServerPlayer player, ItemStack stack) {
        try {
            return available() && player != null && stack != null
                    ? RuntimeAccess.terminalIdentities(player, stack) : null;
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    static List<RefinedStorageNetworkAccess.Entry> terminalSnapshot(ServerPlayer player, ItemStack stack) {
        try {
            return available() && player != null ? RuntimeAccess.terminalSnapshot(player, stack) : null;
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    static long terminalCount(ServerPlayer player, ItemStack stack, ItemStack probe) {
        try {
            return available() && player != null ? RuntimeAccess.terminalCount(player, stack, probe) : -1;
        } catch (RuntimeException | LinkageError failure) {
            return -1;
        }
    }

    static long terminalMove(ServerPlayer player, ItemStack stack, ItemStack probe,
                             long amount, boolean insert) {
        try {
            return available() && player != null && amount > 0
                    ? RuntimeAccess.terminalMove(player, stack, probe, amount, insert) : 0;
        } catch (RuntimeException | LinkageError failure) {
            return 0;
        }
    }

    static long terminalSimulateExtraction(ServerPlayer player, ItemStack stack,
                                           ItemStack probe, long amount) {
        try {
            return available() && player != null && amount > 0
                    ? RuntimeAccess.terminalSimulateExtraction(player, stack, probe, amount) : 0;
        } catch (RuntimeException | LinkageError failure) {
            return 0;
        }
    }

    static Set<String> identities(ServerLevel level, BlockPos pos) {
        try {
            return available() ? RuntimeAccess.identities(level, pos) : null;
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    static Object gridIdentity(ServerLevel level, BlockPos pos) {
        try {
            return available() ? RuntimeAccess.identity(level, pos) : null;
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    static List<RefinedStorageNetworkAccess.Entry> snapshot(ServerLevel level, BlockPos pos, ServerPlayer player) {
        try {
            return available() && player != null ? RuntimeAccess.snapshot(level, pos) : null;
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    static long count(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack) {
        try {
            return available() && player != null ? RuntimeAccess.count(level, pos, stack) : -1;
        } catch (RuntimeException | LinkageError failure) {
            return -1;
        }
    }

    static long move(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack, long amount, boolean insert) {
        try {
            return available() && player != null && amount > 0
                    ? RuntimeAccess.move(level, pos, player, stack, amount, insert) : 0;
        } catch (RuntimeException | LinkageError failure) {
            return 0;
        }
    }

    static long simulateExtraction(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack, long amount) {
        try {
            return available() && player != null && amount > 0
                    ? RuntimeAccess.simulateExtraction(level, pos, player, stack, amount) : 0;
        } catch (RuntimeException | LinkageError failure) {
            return 0;
        }
    }

    private static final class RuntimeAccess {
        private static long simulateExtraction(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack, long amount) {
            var grid = grid(level, pos);
            return grid == null ? 0 : StorageHelper.poweredExtraction(grid.getEnergyService(), grid.getStorageService().getInventory(),
                    AEItemKey.of(stack), amount, IActionSource.ofPlayer(player), Actionable.SIMULATE);
        }

        static GlobalPos terminalLink(ItemStack stack) {
            return stack.getItem() instanceof appeng.items.tools.powered.WirelessTerminalItem terminal
                    ? terminal.getLinkedPosition(stack) : null;
        }

        static Set<String> terminalIdentities(ServerPlayer player, ItemStack stack) {
            var grid = terminalGrid(player, stack);
            return grid == null ? null : identities(grid, (ServerLevel) player.level());
        }

        static List<RefinedStorageNetworkAccess.Entry> terminalSnapshot(ServerPlayer player, ItemStack stack) {
            var grid = terminalGrid(player, stack);
            if (grid == null) {
                return null;
            }
            MEStorage storage = grid.getStorageService().getInventory();
            var result = new ArrayList<RefinedStorageNetworkAccess.Entry>();
            for (var entry : storage.getAvailableStacks()) {
                if (entry.getKey() instanceof AEItemKey key && entry.getLongValue() > 0) {
                    result.add(new RefinedStorageNetworkAccess.Entry(key.toStack(), entry.getLongValue()));
                }
            }
            return result;
        }

        static long terminalCount(ServerPlayer player, ItemStack stack, ItemStack probe) {
            if (probe == null || probe.isEmpty()) {
                return -1;
            }
            var grid = terminalGrid(player, stack);
            return grid == null ? -1 : grid.getStorageService().getInventory()
                    .getAvailableStacks().get(AEItemKey.of(probe));
        }

        static long terminalMove(ServerPlayer player, ItemStack stack, ItemStack probe,
                                 long amount, boolean insert) {
            if (probe == null || probe.isEmpty() || amount <= 0) {
                return 0;
            }
            var grid = terminalGrid(player, stack);
            if (grid == null) {
                return 0;
            }
            var key = AEItemKey.of(probe);
            var energy = grid.getEnergyService();
            var storage = grid.getStorageService().getInventory();
            var source = IActionSource.ofPlayer(player);
            long simulated = insert
                    ? StorageHelper.poweredInsert(energy, storage, key, amount, source, Actionable.SIMULATE)
                    : StorageHelper.poweredExtraction(energy, storage, key, amount, source, Actionable.SIMULATE);
            long allowed = Math.min(amount, simulated);
            if (allowed <= 0) {
                return 0;
            }
            return insert
                    ? StorageHelper.poweredInsert(energy, storage, key, allowed, source, Actionable.MODULATE)
                    : StorageHelper.poweredExtraction(energy, storage, key, allowed, source, Actionable.MODULATE);
        }

        static long terminalSimulateExtraction(ServerPlayer player, ItemStack stack,
                                               ItemStack probe, long amount) {
            if (probe == null || probe.isEmpty() || amount <= 0) {
                return 0;
            }
            var grid = terminalGrid(player, stack);
            return grid == null ? 0 : StorageHelper.poweredExtraction(grid.getEnergyService(),
                    grid.getStorageService().getInventory(), AEItemKey.of(probe), amount,
                    IActionSource.ofPlayer(player), Actionable.SIMULATE);
        }

        static Set<String> identities(ServerLevel level, BlockPos pos) {
            var grid = grid(level, pos);
            return grid == null ? null : identities(grid, level);
        }

        private static Set<String> identities(IGrid grid, ServerLevel sourceLevel) {
            if (grid == null || sourceLevel == null || sourceLevel.getServer() == null) {
                return null;
            }
            java.util.TreeSet<String> networkPositions = new java.util.TreeSet<>();
            Set<String> controllers = new LinkedHashSet<>();
            for (appeng.blockentity.networking.ControllerBlockEntity controller
                    : grid.getMachines(appeng.blockentity.networking.ControllerBlockEntity.class)) {
                if (controller == null || controller.getLevel() == null) {
                    continue;
                }
                String dimension = controller.getLevel().dimension().location().toString();
                long packed = controller.getBlockPos().asLong();
                networkPositions.add(dimension + ":" + packed);
                controllers.add("ae2_controller:" + dimension + ":" + packed);
            }
            for (appeng.blockentity.networking.WirelessAccessPointBlockEntity accessPoint
                    : grid.getMachines(appeng.blockentity.networking.WirelessAccessPointBlockEntity.class)) {
                if (accessPoint == null || accessPoint.getLevel() == null) {
                    continue;
                }
                networkPositions.add(accessPoint.getLevel().dimension().location() + ":"
                        + accessPoint.getBlockPos().asLong());
            }
            if (networkPositions.isEmpty()) {
                return null;
            }
            LinkedHashSet<String> result = new LinkedHashSet<>(controllers);
            result.add("ae2_network:" + String.join(",", networkPositions));
            return Set.copyOf(result);
        }

        private static IGrid terminalGrid(ServerPlayer player, ItemStack stack) {
            if (player == null || stack == null || stack.isEmpty()
                    || !(stack.getItem() instanceof appeng.items.tools.powered.WirelessTerminalItem terminal)) {
                return null;
            }
            GlobalPos linked = terminal.getLinkedPosition(stack);
            if (linked == null || player.getServer() == null) {
                return null;
            }
            ServerLevel linkedLevel = player.getServer().getLevel(linked.dimension());
            if (linkedLevel == null || player.level() != linkedLevel
                    || !linkedLevel.isLoaded(linked.pos())) {
                return null;
            }
            BlockEntity blockEntity = appeng.util.Platform.getTickingBlockEntity(
                    linkedLevel, linked.pos());
            if (!(blockEntity instanceof appeng.api.implementations.blockentities.IWirelessAccessPoint accessPoint)
                    || !accessPoint.isActive()) {
                return null;
            }
            IGrid grid = accessPoint.getGrid();
            if (grid == null) {
                return null;
            }
            double distanceSquared = player.distanceToSqr(
                    accessPoint.getLocation().getPos().getX() + 0.5,
                    accessPoint.getLocation().getPos().getY() + 0.5,
                    accessPoint.getLocation().getPos().getZ() + 0.5);
            double range = accessPoint.getRange();
            if (range <= 0.0 || distanceSquared > range * range) {
                return null;
            }
            // 无线终端打开/保持连接需要至少一 tick 的能量；创造模式由终端自身放行。
            if (!player.isCreative() && terminal.getAECurrentPower(stack) < 0.5) {
                return null;
            }
            if (grid.getPathingService().isNetworkBooting()
                    || !grid.getEnergyService().isNetworkPowered()) {
                return null;
            }
            return grid;
        }

        private static Object identity(ServerLevel level, BlockPos pos) {
            return grid(level, pos);
        }

        private static IGrid grid(ServerLevel level, BlockPos pos) {
            if (level == null || pos == null || !level.isLoaded(pos) || !isControllerBlock(level.getBlockState(pos))) return null;
            var node = GridHelper.getExposedNode(level, pos, Direction.UP);
            if (node == null || !node.isActive()) return null;
            var grid = node.getGrid();
            if (grid == null || grid.getPathingService().isNetworkBooting()
                    || grid.getPathingService().getControllerState() != ControllerState.CONTROLLER_ONLINE
                    || !grid.getEnergyService().isNetworkPowered()) return null;
            return grid;
        }

        private static List<RefinedStorageNetworkAccess.Entry> snapshot(ServerLevel level, BlockPos pos) {
            var grid = grid(level, pos);
            if (grid == null) return null;
            MEStorage storage = grid.getStorageService().getInventory();
            var result = new ArrayList<RefinedStorageNetworkAccess.Entry>();
            for (var entry : storage.getAvailableStacks()) {
                if (entry.getKey() instanceof AEItemKey key && entry.getLongValue() > 0) {
                    result.add(new RefinedStorageNetworkAccess.Entry(key.toStack(), entry.getLongValue()));
                }
            }
            return result;
        }

        private static long count(ServerLevel level, BlockPos pos, ItemStack stack) {
            var grid = grid(level, pos);
            return grid == null ? -1 : grid.getStorageService().getInventory().getAvailableStacks().get(AEItemKey.of(stack));
        }

        private static long move(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack, long amount, boolean insert) {
            var grid = grid(level, pos);
            if (grid == null) return 0;
            var key = AEItemKey.of(stack);
            var energy = grid.getEnergyService();
            var storage = grid.getStorageService().getInventory();
            var source = IActionSource.ofPlayer(player);
            long simulated = insert ? StorageHelper.poweredInsert(energy, storage, key, amount, source, Actionable.SIMULATE)
                    : StorageHelper.poweredExtraction(energy, storage, key, amount, source, Actionable.SIMULATE);
            long allowed = Math.min(amount, simulated);
            if (allowed <= 0) return 0;
            return insert ? StorageHelper.poweredInsert(energy, storage, key, allowed, source, Actionable.MODULATE)
                    : StorageHelper.poweredExtraction(energy, storage, key, allowed, source, Actionable.MODULATE);
        }
    }
}
