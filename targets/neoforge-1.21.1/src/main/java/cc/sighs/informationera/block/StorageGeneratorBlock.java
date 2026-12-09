package cc.sighs.informationera.block;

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
 * 只能放在受支持的储存网络锚点正上方的储存发生器。
 *
 * <p>方块本身不认识可选模组的 Java 类型：只按注册 id 判断下方是否为受支持的锚点
 * （精妙存储、Storage Drawers、Tom、Refined Storage、AE2 或超越维度）。
 * 锚点被拆除、替换或发生器的支撑失效时，发生器会自行掉落并释放强加载票据。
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

    /**
     * 右键发生器打开管理面板。
     *
     * <p>只走 {@code useWithoutItem}：手持物品时原版仍会先给物品/方块机会，潜行放置等
     * 普通互动不受影响。客户端发包请求状态，服务端在 {@code GeneratorRequestDispatcher}
     * 里重新核所有者、方块实体与网络运行态。
     */
    @Override
    protected net.minecraft.world.InteractionResult useWithoutItem(BlockState state, Level level,
                                                                   BlockPos pos,
                                                                   net.minecraft.world.entity.player.Player player,
                                                                   net.minecraft.world.phys.BlockHitResult hitResult) {
        if (level.isClientSide) {
            cc.sighs.informationera.client.GeneratorPanelClient.requestOpen(pos);
        }
        return net.minecraft.world.InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, net.minecraft.world.item.Item.TooltipContext context,
                                java.util.List<net.minecraft.network.chat.Component> lines,
                                net.minecraft.world.item.TooltipFlag flag) {
        super.appendHoverText(stack, context, lines, flag);
        lines.add(net.minecraft.network.chat.Component.translatable("block.informationera.storage_generator.hint")
                .withStyle(net.minecraft.ChatFormatting.GRAY));
        lines.add(net.minecraft.network.chat.Component.translatable("block.informationera.storage_generator.prereq")
                .withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        if (context.getClickedFace() != Direction.UP) {
            return null;
        }
        BlockPos below = context.getClickedPos().below();
        var anchor = context.getLevel().getBlockState(below);
        if (StorageGeneratorDisks.requiresSneaking(anchor) && !context.isSecondaryUseActive()) return null;
        return StorageGeneratorDisks.isAnchorBlock(anchor)
                ? defaultBlockState() : null;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return StorageGeneratorDisks.isAnchorBlock(level.getBlockState(pos.below()));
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
