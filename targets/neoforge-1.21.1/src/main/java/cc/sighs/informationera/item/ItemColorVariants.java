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

    /**
     * 一种储存卡外观：翻译键 + 纹理主色。
     *
     * <p>{@code rgb} 取自对应纹理里面积最大的彩色像素，用来在设置页画色块；颜色名与
     * 变体序号一一对应，默认外观也有自己的名字。数值只做展示，不参与磁盘身份。
     */
    public record CardColor(String nameKey, int rgb) {
    }

    /**
     * 变体 0..16 的显式颜色映射，顺序由图集切图顺序固定，不能按名称重排。
     *
     * <p>16 种颜色里存在相近色（靛蓝/蓝、橙/朱红、淡紫/品红），因此使用各自的
     * 翻译键而不是复用了原版染料名，避免设置页出现两个无法区分的“蓝色”。
     */
    private static final CardColor[] STORAGE_CARD_COLORS = {
            cardColor("default", 0x288D8D),
            cardColor("indigo", 0x5D51C2),
            cardColor("lime", 0x73C40C),
            cardColor("orange", 0xE09919),
            cardColor("orchid", 0xC18FC8),
            cardColor("vermilion", 0xDE6530),
            cardColor("red", 0xD33936),
            cardColor("ivory", 0xE7CEAD),
            cardColor("emerald", 0x48A875),
            cardColor("blue", 0x3065B6),
            cardColor("cyan", 0x31CABE),
            cardColor("purple", 0x7C3AAA),
            cardColor("yellow", 0xCEC220),
            cardColor("sky", 0x8BC3CD),
            cardColor("brown", 0x6F4E37),
            cardColor("black", 0x474747),
            cardColor("magenta", 0xD14EC9)
    };

    private ItemColorVariants() {
    }

    /** 默认 + 16 色，覆盖 {@link #STORAGE_CARD_COUNT} 个合法变体。 */
    public static int storageCardColorCount() {
        return STORAGE_CARD_COLORS.length;
    }

    /**
     * 变体对应的颜色；越界/损坏值按取模夹回，与 {@link #variantOf(ItemStack)} 的容错一致。
     */
    public static CardColor storageCardColor(int variant) {
        int index = Math.floorMod(variant, STORAGE_CARD_COLORS.length);
        return STORAGE_CARD_COLORS[index];
    }

    /** 直接按物品栈读取颜色，供设置页/提示等只读展示使用。 */
    public static CardColor storageCardColorOf(ItemStack stack) {
        return storageCardColor(variantOf(stack));
    }

    private static CardColor cardColor(String name, int rgb) {
        return new CardColor("informationera.disk_settings.card_color." + name, rgb);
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
