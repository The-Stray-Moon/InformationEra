package cc.sighs.informationera.item;

import net.minecraft.world.item.ItemStack;

import java.util.UUID;

/**
 * 路径规则芯片身份组件读写。
 *
 * <p>芯片缺少 UUID 时由服务端在装入设备的那一刻生成；生成后写入设备里的真实 ItemStack，
 * 随状态包同步回客户端。客户端发来的 chip id 只用于匹配当前已装芯片，永远不会被写进物品。
 */
public final class PathRuleChipData {

    private PathRuleChipData() {
    }

    /** 卡上的身份；缺失或损坏返回 null。 */
    public static UUID uuid(ItemStack stack) {
        if (!isChip(stack)) {
            return null;
        }
        String raw = stack.get(ModDataComponents.PATH_RULE_CHIP_UUID.get());
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    public static boolean hasUuid(ItemStack stack) {
        return uuid(stack) != null;
    }

    /**
     * 写入身份；只允许服务端在真实设备/物品栈上调用。
     *
     * @return 是否真的写入了组件
     */
    public static boolean assignUuid(ItemStack stack, UUID id) {
        if (!isChip(stack) || id == null) {
            return false;
        }
        stack.set(ModDataComponents.PATH_RULE_CHIP_UUID.get(), id.toString());
        return true;
    }

    /** 服务端首次装入时保证有身份；返回当前身份（非芯片返回 null）。 */
    public static UUID ensureUuid(ItemStack stack) {
        if (!isChip(stack)) {
            return null;
        }
        UUID existing = uuid(stack);
        if (existing != null) {
            return existing;
        }
        UUID created = UUID.randomUUID();
        assignUuid(stack, created);
        return created;
    }

    public static boolean isChip(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.is(ModItems.PATH_RULE_CHIP.get());
    }
}
