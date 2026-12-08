package cc.sighs.informationera.api.disk;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.Set;

/**
 * 第三方「物品即磁盘」的解析器。
 *
 * <p>框架会扫描玩家主物品栏、盔甲、副手与 Curios，对每个物品栈调用本接口。返回非 null
 * {@link DiskId} 表示这个物品栈是一块磁盘；框架负责为它建立/同步文件夹布局，并把
 * {@link #itemHandler(ItemStack)} 暴露给 {@link DiskAccess}。
 *
 * <p>实现要求：
 * <ul>
 *   <li>{@link #identify(ItemStack)} 只能依据物品自身的稳定数据（例如自定义组件里的 UUID），
 *       不能依据名称、槽位或当前菜单。</li>
 *   <li>{@link #itemHandler(ItemStack)} 每次都要返回该物品栈当前真实库存的完整 handler。
 *       不要返回过滤后的 capability 视图，也不要缓存跨 tick 的 handler。</li>
 *   <li>返回 null / 抛异常表示无法安全访问；框架会安全拒绝这次解析，绝不回退到别的盘，
 *       也不会把失败的 handler 当成空库存。</li>
 * </ul>
 */
public interface ItemDiskProvider {

    /** 这个物品栈对应的稳定磁盘身份；不是本 provider 的磁盘时返回 null。 */
    DiskId identify(ItemStack stack);

    /** 磁盘显示名；默认使用物品当前名称。 */
    default Component displayName(ItemStack stack) {
        return stack.getHoverName();
    }

    /** 磁盘图标副本；默认使用物品本身。 */
    default ItemStack icon(ItemStack stack) {
        return stack.copy();
    }

    /**
     * 挂载已有磁盘时如何决定显示名。
     *
     * <p>默认保留已有名称，避免每次挂载都把玩家自定义名称覆盖成物品当前名称。
     * 需要把旧默认名迁移到新默认名的 provider 可以覆写此方法；不得凭猜测覆盖自定义名。
     */
    default String migrateName(String currentName, String defaultName) {
        return currentName == null || currentName.isBlank() ? defaultName : currentName;
    }

    /** 该物品栈当前真实、完整的库存 handler；无法安全访问时返回 null。 */
    IItemHandler itemHandler(ItemStack stack);

    /**
     * 该物品栈指向的真实储存身份集合（例如底层库存 UUID）。
     *
     * <p>框架总会追加稳定 drive id；实现应返回额外的底层身份。返回 null 表示无法证明
     * 身份，跨盘转移会拒绝，不能当成空集合。
     */
    default Set<String> storageIdentities(ItemStack stack) {
        return Set.of();
    }

    /** 修改磁盘名称（通常是物品的自定义名）；不支持时返回 false。 */
    default boolean rename(ItemStack stack, String name) {
        return false;
    }

    /** 把 handler 的变更写回物品数据；默认什么也不做。 */
    default void save(ItemStack stack) {
    }

    /**
     * 是否允许把 {@code incoming} 存入 {@code target} 这块盘。
     *
     * <p>默认允许。需要防止自套/循环的 provider（例如背包）必须在这里做 fail-closed 检查：
     * 无法证明安全时返回 false，而不是让物品进入 handler。
     */
    default boolean allowsDeposit(ServerPlayer player, ItemStack target, ItemStack incoming) {
        return true;
    }
}
