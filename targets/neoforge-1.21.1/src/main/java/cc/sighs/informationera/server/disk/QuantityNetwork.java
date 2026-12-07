package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;
import java.util.Set;

/** Dispatch for network-backed quantity disks. No optional mod types in signatures. */
enum QuantityNetwork {
    RS("rs_controller:"), AE2("ae2_controller:"), BD("beyonddimensions_net:");

    final String identityPrefix;

    QuantityNetwork(String identityPrefix) {
        this.identityPrefix = identityPrefix;
    }

    static QuantityNetwork of(BlockState state) {
        if (Ae2NetworkAccess.isControllerBlock(state)) return AE2;
        if (RefinedStorageNetworkAccess.isControllerBlock(state)) return RS;
        return BeyondDimensionsNetworkAccess.isAnchorBlock(state) ? BD : null;
    }

    boolean available() {
        return switch (this) {
            case AE2 -> Ae2NetworkAccess.available();
            case RS -> RefinedStorageNetworkAccess.available();
            case BD -> BeyondDimensionsNetworkAccess.available();
        };
    }

    boolean usable(ServerLevel level, BlockPos pos, ServerPlayer player) {
        return switch (this) {
            case AE2 -> Ae2NetworkAccess.gridIdentity(level, pos) != null;
            case RS -> RefinedStorageNetworkAccess.usable(level, pos, player);
            case BD -> BeyondDimensionsNetworkAccess.usable(level, pos, player);
        };
    }

    /** 网络是否在线；AE2/RS 同时检查供电，不检查玩家权限，供服务端启动校验收货。 */
    boolean networkOnline(ServerLevel level, BlockPos pos) {
        return switch (this) {
            case AE2 -> Ae2NetworkAccess.gridIdentity(level, pos) != null;
            case RS -> RefinedStorageNetworkAccess.powered(level, pos);
            case BD -> BeyondDimensionsNetworkAccess.networkOnline(level, pos);
        };
    }

    boolean sameNetwork(ServerLevel level, BlockPos first, BlockPos second) {
        return switch (this) {
            case RS -> RefinedStorageNetworkAccess.sameNetwork(level, first, second);
            case BD -> BeyondDimensionsNetworkAccess.sameNetwork(level, first, second);
            case AE2 -> {
                Object a = Ae2NetworkAccess.gridIdentity(level, first);
                yield a != null && a == Ae2NetworkAccess.gridIdentity(level, second);
            }
        };
    }

    List<RefinedStorageNetworkAccess.Entry> snapshot(ServerLevel level, BlockPos pos, ServerPlayer player) {
        return switch (this) {
            case AE2 -> Ae2NetworkAccess.snapshot(level, pos, player);
            case RS -> RefinedStorageNetworkAccess.snapshot(level, pos, player);
            case BD -> BeyondDimensionsNetworkAccess.snapshot(level, pos, player);
        };
    }

    long count(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack) {
        return switch (this) {
            case AE2 -> Ae2NetworkAccess.count(level, pos, player, stack);
            case RS -> RefinedStorageNetworkAccess.count(level, pos, player, stack);
            case BD -> BeyondDimensionsNetworkAccess.count(level, pos, player, stack);
        };
    }

    long insert(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack, long amount) {
        return switch (this) {
            case AE2 -> Ae2NetworkAccess.move(level, pos, player, stack, amount, true);
            case RS -> RefinedStorageNetworkAccess.insert(level, pos, player, stack, amount);
            case BD -> BeyondDimensionsNetworkAccess.insert(level, pos, player, stack, amount);
        };
    }

    long extract(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack, long amount) {
        return switch (this) {
            case AE2 -> Ae2NetworkAccess.move(level, pos, player, stack, amount, false);
            case RS -> RefinedStorageNetworkAccess.extract(level, pos, player, stack, amount);
            case BD -> BeyondDimensionsNetworkAccess.extract(level, pos, player, stack, amount);
        };
    }

    long simulateExtraction(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack, long amount) {
        return switch (this) {
            case AE2 -> Ae2NetworkAccess.simulateExtraction(level, pos, player, stack, amount);
            case RS -> RefinedStorageNetworkAccess.simulateExtraction(level, pos, player, stack, amount);
            case BD -> BeyondDimensionsNetworkAccess.simulateExtraction(level, pos, player, stack, amount);
        };
    }

    /** 稳定网络身份；控制器网络返回控制器位置，读不出来时返回 null。 */
    Set<String> identities(ServerLevel level, BlockPos pos) {
        return switch (this) {
            case AE2 -> Ae2NetworkAccess.identities(level, pos);
            case RS -> RefinedStorageNetworkAccess.identities(level, pos);
            case BD -> BeyondDimensionsNetworkAccess.identities(level, pos);
        };
    }
}
