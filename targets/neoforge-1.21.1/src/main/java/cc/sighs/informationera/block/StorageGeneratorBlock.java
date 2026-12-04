package cc.sighs.informationera.block;

import cc.sighs.informationera.server.disk.ControllerNetworkAccess;
import cc.sighs.informationera.server.disk.StorageGeneratorDisks;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 只能放在精妙存储控制器正上方的储存发生器。
 *
 * <p>方块本身不认识精妙存储的 Java 类型：只按注册 id 判断下方是否为控制器。控制器被拆除、
 * 替换或发生器的支撑失效时，发生器会自行掉落并释放强加载票据。
 */
public class StorageGeneratorBlock extends BaseEntityBlock {

    public StorageGeneratorBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(StorageGeneratorBlock::new);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (context.getClickedFace() != Direction.UP) {
            return null;
        }
        BlockPos below = context.getClickedPos().below();
        return ControllerNetworkAccess.isControllerBlock(context.getLevel().getBlockState(below))
                ? defaultBlockState() : null;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return ControllerNetworkAccess.isControllerBlock(level.getBlockState(pos.below()));
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            LivingEntity placer, ItemStack stack) {
        if (level.isClientSide) {
            return;
        }
        if (!(level instanceof ServerLevel) || !(placer instanceof ServerPlayer player)) {
            level.destroyBlock(pos, false);
            return;
        }
        if (!(level.getBlockEntity(pos) instanceof StorageGeneratorBlockEntity generator)
                || !generator.bindOwner(player)) {
            level.destroyBlock(pos, !player.isCreative());
        }
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos,
                                net.minecraft.world.level.block.Block sourceBlock,
                                BlockPos sourcePos, boolean movedByPiston) {
        super.neighborChanged(state, level, pos, sourceBlock, sourcePos, movedByPiston);
        if (!level.isClientSide && !state.canSurvive(level, pos)) {
            level.destroyBlock(pos, true);
        }
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos,
                         BlockState newState, boolean movedByPiston) {
        if (state.getBlock() != newState.getBlock() && level instanceof ServerLevel serverLevel) {
            StorageGeneratorDisks.release(serverLevel, pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new StorageGeneratorBlockEntity(pos, state);
    }
}
