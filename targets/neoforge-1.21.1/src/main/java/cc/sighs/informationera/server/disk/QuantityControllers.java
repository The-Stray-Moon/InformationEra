package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

final class QuantityControllers {
    private QuantityControllers() {}

    static boolean available() {
        return QuantityNetwork.RS.available() || QuantityNetwork.AE2.available()
                || QuantityNetwork.BD.available();
    }

    static boolean isControllerBlock(BlockState state) {
        return QuantityNetwork.of(state) != null;
    }

    static boolean usable(ServerLevel level, BlockPos pos, ServerPlayer player) {
        QuantityNetwork kind = QuantityNetwork.of(level.getBlockState(pos));
        return kind != null && kind.usable(level, pos, player);
    }

    static boolean sameNetwork(ServerLevel level, BlockPos first, BlockPos second) {
        QuantityNetwork kind = QuantityNetwork.of(level.getBlockState(first));
        return kind != null && kind == QuantityNetwork.of(level.getBlockState(second)) && kind.sameNetwork(level, first, second);
    }
}
