package cc.sighs.informationera.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/** 定位锚：装入开始菜单的设备槽后，允许访问共享磁盘与发生器网络磁盘。 */
public class LocatorAnchorItem extends Item {

    public LocatorAnchorItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.informationera.locator_anchor.tooltip")
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("item.informationera.locator_anchor.hint")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
