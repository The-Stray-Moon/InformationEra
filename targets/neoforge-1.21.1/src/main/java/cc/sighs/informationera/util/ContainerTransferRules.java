package cc.sighs.informationera.util;

import cc.sighs.informationera.disk.ItemKey;

/**
 * 容器槽位与 carried 物品之间转移的纯规则。
 *
 * <p>服务端在执行任何真实库存改动前按这些规则重新校验；客户端只负责表达意图，不能用
 * 客户端看到的数量/槽位状态代替这里的判断。规则保持纯数据，便于在 JUnit 里覆盖
 * 菜单身份、槽位有效性、组件/数量一致性和容量边界。
 */
public final class ContainerTransferRules {

    public enum SlotCheck {
        OK,
        INACTIVE,
        FAKE,
        LOCKED,
        REJECTED,
        SAME_STORAGE,
        OCCUPIED,
        FULL
    }

    private ContainerTransferRules() {
    }

    /**
     * 判断一个真实槽位能否接收从磁盘取出的物品。
     *
     * @param allowModification {@code Slot#allowModification(player)}：同时允许取出与放入
     * @param mayPlace          真实物品探针的 {@code Slot#mayPlace(stack)}
     * @param sameStorage       目标槽位是否属于同一份真实储存（禁止自己倒回自己）
     * @param existingEmpty     槽位是否为空
     * @param existingSame      槽位已有物品是否与目标 item key 完全一致（含组件）
     * @param room              槽位按真实堆叠上限计算出的剩余空间
     */
    public static SlotCheck checkSlot(boolean active, boolean fake, boolean allowModification,
                                      boolean mayPlace, boolean sameStorage, boolean existingEmpty,
                                      boolean existingSame, int room) {
        if (!active) {
            return SlotCheck.INACTIVE;
        }
        if (fake) {
            return SlotCheck.FAKE;
        }
        if (!allowModification) {
            return SlotCheck.LOCKED;
        }
        if (!mayPlace) {
            return SlotCheck.REJECTED;
        }
        if (sameStorage) {
            return SlotCheck.SAME_STORAGE;
        }
        if (!existingEmpty && !existingSame) {
            return SlotCheck.OCCUPIED;
        }
        if (room <= 0) {
            return SlotCheck.FULL;
        }
        return SlotCheck.OK;
    }

    /** 请求绑定的菜单必须仍是当前菜单、id 一致且 stillValid。 */
    public static boolean menuMatches(int requestedMenuId, int currentMenuId, boolean stillValid) {
        return requestedMenuId >= 0 && requestedMenuId == currentMenuId && stillValid;
    }

    /**
     * 服务端重新读取到的 carried 必须与点击时看到的一致：同 item + 同组件 + 同数量。
     * 任一变化都说明状态已过期，不能把另一堆物品存进去。
     */
    public static boolean carriedMatches(ItemKey expected, ItemKey actual,
                                         long expectedCount, long actualCount) {
        return expected != null && expected.equals(actual)
                && expectedCount > 0L && expectedCount == actualCount;
    }

    /** 实际接收量不能超过请求量；后端报告负数按 0 处理。 */
    public static long accepted(long requested, long reported) {
        if (requested <= 0L || reported <= 0L) {
            return 0L;
        }
        return Math.min(requested, reported);
    }
}
