package cc.sighs.informationera.item;

import cc.sighs.informationera.config.InformationEraCommonConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * 量子坍缩反应炉：模组的核心饰品，负责「物品 ↔ 信息」的虚实转换。
 *
 * <p>把它装备在 curios 的 {@code trinkets} 槽位（或者带在身上）时，玩家才可以把物品坍缩
 * 进磁盘、也可以把磁盘里的信息还原成物品。没有它的时候资源管理器只能浏览，存不进去也取不出来。
 */
public class QuantumCollapseReactorItem extends Item {

    public QuantumCollapseReactorItem(Properties properties) {
        super(properties);
    }

    /** 核心物品，自带附魔光效。 */
    @Override
    public boolean isFoil(ItemStack stack) {
        return true;
    }

    /**
     * 合成交付时按公共配置附带记忆卡。
     *
     * <p>由服务端的 {@code PlayerEvent.ItemCraftedEvent} 调用一次；卡保持未绑定，首次插入
     * 设备时才分配磁盘身份，因此不会改动玩家已有记忆卡、已有磁盘或其他设备。物品栏放不下
     * 时掉在玩家脚边，与原版合成产物放不下时的处理一致。
     */
    public static void grantCraftedMemoryCard(ServerPlayer player, int reactorCount) {
        if (player == null || !InformationEraCommonConfig.reactorComesWithMemoryCard()) {
            return;
        }
        int cards = Math.max(1, reactorCount);
        for (int i = 0; i < cards; i++) {
            ItemStack card = new ItemStack(ModItems.STORAGE_CARD.get());
            if (!player.getInventory().add(card)) {
                player.drop(card, false);
            }
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.informationera.quantum_collapse_reactor.tooltip")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.informationera.quantum_collapse_reactor.use")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
