package cc.sighs.informationera.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/**
 * 路径规则芯片：插进设备的规则槽后，服务端才会保存规则并执行自动归类。
 *
 * <p>芯片本身不存数据——规则放在服务端 SavedData 里，跟着玩家走。芯片只决定「这台设备
 * 是否启用规则」，拔下来就立即停止自动归类。
 */
public class PathRuleChipItem extends Item {

    public PathRuleChipItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.informationera.path_rule_chip.tooltip")
                .withStyle(ChatFormatting.GRAY));
    }
}
