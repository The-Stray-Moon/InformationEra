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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.List;

/** No AE2 types in the outer class's descriptors; resolve RuntimeAccess only when installed. */
final class Ae2NetworkAccess {
    private static final ResourceLocation CONTROLLER = ResourceLocation.fromNamespaceAndPath("ae2", "controller");

    private Ae2NetworkAccess() {}

    static boolean available() {
        return ModList.get() != null && ModList.get().isLoaded("ae2");
    }

    static boolean isControllerBlock(BlockState state) {
        return state != null && CONTROLLER.equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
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
