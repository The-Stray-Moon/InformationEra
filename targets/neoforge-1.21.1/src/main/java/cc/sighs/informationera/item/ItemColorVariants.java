package cc.sighs.informationera.item;

import cc.sighs.informationera.InformationEraNeoForge121;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * 储存卡与规则芯片的颜色变体。
 *
 * <p>变体只是外观，序号存在 {@link ModDataComponents#COLOR_VARIANT} 里；磁盘 uuid、磁盘名、
 * 芯片 uuid 等真实数据完全不动。客户端模型按 {@link #VARIANT_PROPERTY} 选择对应贴图，
 * 所以物品栏、手持、掉落物、展示框等所有走物品模型的场景都会跟着变。
 */
public final class ItemColorVariants {

    /** 储存卡：原默认外观 + 图集左四列的 16 种颜色。 */
    public static final int STORAGE_CARD_COUNT = 17;

    /** 规则芯片：图集右四列第一行第二格作为默认，其余 15 格为附加颜色。 */
    public static final int PATH_RULE_CHIP_COUNT = 16;

    /** 物品模型 override 使用的自定义 predicate。 */
    public static final ResourceLocation VARIANT_PROPERTY =
            ResourceLocation.fromNamespaceAndPath(InformationEraNeoForge121.MOD_ID, "variant");

    private ItemColorVariants() {
    }

    /** 该物品一共有多少种外观；不是这两件物品时返回 1。 */
    public static int countOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 1;
        }
        if (stack.is(ModItems.STORAGE_CARD.get())) {
            return STORAGE_CARD_COUNT;
        }
        if (stack.is(ModItems.PATH_RULE_CHIP.get())) {
            return PATH_RULE_CHIP_COUNT;
        }
        return 1;
    }

    /** 当前外观序号，越界/损坏的值按取模夹回合法范围。 */
    public static int variantOf(ItemStack stack) {
        return variantOf(stack, countOf(stack));
    }

    public static int variantOf(ItemStack stack, int count) {
        if (count <= 1 || stack == null || stack.isEmpty()) {
            return 0;
        }
        Integer raw = stack.get(ModDataComponents.COLOR_VARIANT.get());
        if (raw == null) {
            return 0;
        }
        int value = raw;
        if (value >= 0 && value < count) {
            return value;
        }
        return Math.floorMod(value, count);
    }

    /**
     * 换成下一种外观并返回新序号；回到 0 时删掉组件，保持默认外观的物品数据干净。
     *
     * <p>只允许在服务端真实物品栈上调用。
     */
    public static int cycle(ItemStack stack) {
        int count = countOf(stack);
        if (count <= 1) {
            return 0;
        }
        int next = (variantOf(stack, count) + 1) % count;
        setVariant(stack, next);
        return next;
    }

    public static void setVariant(ItemStack stack, int index) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        if (index <= 0) {
            stack.remove(ModDataComponents.COLOR_VARIANT.get());
        } else {
            stack.set(ModDataComponents.COLOR_VARIANT.get(), index);
        }
    }

    /**
     * 右键循环外观。
     *
     * <p>只改服务端的真实物品栈，结果随物品栏同步回客户端；客户端不自行改组件，
     * 避免连续点击时两端各自递增造成外观错位。
     */
    public static InteractionResultHolder<ItemStack> cycleInHand(
            Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide) {
            cycle(stack);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }
}
