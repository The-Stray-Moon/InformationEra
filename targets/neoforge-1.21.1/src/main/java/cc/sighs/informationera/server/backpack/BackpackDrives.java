package cc.sighs.informationera.server.backpack;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

import java.util.List;

/**
 * 精妙背包联动的可选依赖闸门。
 *
 * <p>发布 jar 不包含精妙背包/核心。未安装时这里只返回空列表，所有既有磁盘功能保持原样；
 * 直接引用精妙背包 API 的实现类 {@code SophisticatedBackpackRuntime} 只会在模组确实加载后
 * 通过这个分支被解析，因此不会触发 NoClassDefFoundError，也没有反射。
 */
public final class BackpackDrives {

    private static final String MOD_ID = "sophisticatedbackpacks";

    private BackpackDrives() {
    }

    public static boolean available() {
        return ModList.get().isLoaded(MOD_ID);
    }

    /** 玩家当前带在物品栏/盔甲/副手/饰品栏里的全部背包。 */
    public static List<BackpackDriveInfo> drives(ServerPlayer player) {
        if (player == null || !available()) {
            return List.of();
        }
        return SophisticatedBackpackRuntime.drives(player);
    }

    /** 按稳定身份找背包；找不到说明它已经不在玩家身上。 */
    public static BackpackDriveInfo find(ServerPlayer player, String driveId) {
        if (driveId == null || driveId.isEmpty() || !available()) {
            return null;
        }
        return SophisticatedBackpackRuntime.find(player, driveId);
    }

    /** 物品栈如果是背包，返回其稳定身份（必要时在服务端分配一次）；否则 null。 */
    public static String driveIdForStack(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !available()) {
            return null;
        }
        return SophisticatedBackpackRuntime.driveIdForStack(stack);
    }

    /** 物品栈的真实身份集合；读不出来返回 null，调用方必须拒绝嵌套。 */
    public static java.util.Set<String> identitiesForStack(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !available()) {
            return java.util.Set.of();
        }
        return SophisticatedBackpackRuntime.identitiesForStack(stack);
    }

    /** {@code stack} 这只背包的库存（递归）是否包含目标身份；无法证明安全返回 UNKNOWN。 */
    public static BackpackInventory.Nesting contentsContainAny(ItemStack stack,
                                                              java.util.Set<String> targetIdentities) {
        if (stack == null || stack.isEmpty() || !available()) {
            return BackpackInventory.Nesting.UNKNOWN;
        }
        return SophisticatedBackpackRuntime.contentsContainAny(stack, targetIdentities);
    }
}
