package cc.sighs.informationera.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.UUID;

/**
 * 路径规则芯片：插进设备的规则槽后，用作路径规则的编辑工作区。
 *
 * <p>芯片本身不执行自动归类；规则必须保存到目标磁盘并在该磁盘开启“自动整理”后才会生效。
 * 规则不在芯片物品的 NBT 里重复保存——芯片只携带稳定的身份 UUID，规则集在服务端
 * SavedData 里按这个 UUID 分片。因此同一枚芯片换玩家/重进世界仍是同一套配置；拔下来后
 * 自动归类立即停止，但配置不会丢。
 */
public class PathRuleChipItem extends Item {

    public PathRuleChipItem(Properties properties) {
        super(properties);
    }

    /** 手持右键按图集顺序循环颜色；芯片 uuid 与规则数据不变。 */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        return ItemColorVariants.cycleInHand(level, player, hand);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.informationera.path_rule_chip.tooltip")
                .withStyle(ChatFormatting.GRAY));
        UUID id = PathRuleChipData.uuid(stack);
        if (id != null) {
            tooltip.add(Component.translatable("item.informationera.path_rule_chip.identity", shortId(id))
                    .withStyle(ChatFormatting.DARK_GRAY));
        } else {
            tooltip.add(Component.translatable("item.informationera.path_rule_chip.unbound")
                    .withStyle(ChatFormatting.DARK_GRAY));
        }
    }

    /** 只显示前 8 位；完整 UUID 留在组件与规则状态里。 */
    public static String shortId(UUID id) {
        return id == null ? "" : id.toString().substring(0, 8);
    }
}
