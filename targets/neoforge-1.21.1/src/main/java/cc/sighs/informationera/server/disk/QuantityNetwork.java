package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/** Dispatch for controller-backed quantity disks. No optional mod types in signatures. */
enum QuantityNetwork {
    RS("rs_controller:"), AE2("ae2_controller:");

    final String identityPrefix;

    QuantityNetwork(String identityPrefix) {
        this.identityPrefix = identityPrefix;
    }

    static QuantityNetwork of(BlockState state) {
        if (Ae2NetworkAccess.isControllerBlock(state)) return AE2;
        return RefinedStorageNetworkAccess.isControllerBlock(state) ? RS : null;
    }

    boolean available() {
        return this == AE2 ? Ae2NetworkAccess.available() : RefinedStorageNetworkAccess.available();
    }

    boolean usable(ServerLevel level, BlockPos pos, ServerPlayer player) {
        return this == AE2 ? Ae2NetworkAccess.gridIdentity(level, pos) != null : RefinedStorageNetworkAccess.usable(level, pos, player);
    }

    boolean sameNetwork(ServerLevel level, BlockPos first, BlockPos second) {
        if (this == RS) return RefinedStorageNetworkAccess.sameNetwork(level, first, second);
        Object a = Ae2NetworkAccess.gridIdentity(level, first);
        return a != null && a == Ae2NetworkAccess.gridIdentity(level, second);
    }

    List<RefinedStorageNetworkAccess.Entry> snapshot(ServerLevel level, BlockPos pos, ServerPlayer player) {
        return this == AE2 ? Ae2NetworkAccess.snapshot(level, pos, player) : RefinedStorageNetworkAccess.snapshot(level, pos, player);
    }

    long count(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack) {
        return this == AE2 ? Ae2NetworkAccess.count(level, pos, player, stack) : RefinedStorageNetworkAccess.count(level, pos, player, stack);
    }

    long insert(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack, long amount) {
        return this == AE2 ? Ae2NetworkAccess.move(level, pos, player, stack, amount, true) : RefinedStorageNetworkAccess.insert(level, pos, player, stack, amount);
    }

    long extract(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack, long amount) {
        return this == AE2 ? Ae2NetworkAccess.move(level, pos, player, stack, amount, false) : RefinedStorageNetworkAccess.extract(level, pos, player, stack, amount);
    }
}
