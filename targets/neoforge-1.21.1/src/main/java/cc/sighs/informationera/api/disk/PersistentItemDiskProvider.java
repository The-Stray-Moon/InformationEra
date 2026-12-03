package cc.sighs.informationera.api.disk;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * 可选扩展：让物品型磁盘在所有者离线时仍能被共享访问。
 *
 * <p>普通 {@link ItemDiskProvider} 的真实库存只存在于物品栈的 handler 里；所有者离线且
 * 物品不在任何已加载实体/容器中时无法访问。实现本接口的 provider 必须能从自己持久化的
 * 描述数据重建**真实、完整**的 handler，而不是返回快照或空库存。
 *
 * <p>Information Era 在所有者在线挂载时调用 {@link #persist(ItemStack)} 更新描述数据；
 * 接收者访问共享盘时，如果所有者离线，会调用 {@link #persistId(CompoundTag)} 匹配
 * {@link #itemHandler(CompoundTag, HolderLookup.Provider)}。任何读取失败都安全拒绝，
 * 不会把空盘当作真实库存，也不会写回一份影子库存。
 *
 * <p>内置精妙背包 provider 未实现本接口：它的 handler 来自物品栈本体，离线时没有可验证的
 * 真实储存位置，因此共享列表会将它标记为不可用，而不是用物品 NBT 快照冒充。
 */
public interface PersistentItemDiskProvider extends ItemDiskProvider {

    /** 返回可持久化的真实储存描述；必须来自该物品的稳定数据。 */
    CompoundTag persist(ItemStack stack);

    /** 描述数据对应的稳定磁盘身份；无法识别返回 null。 */
    DiskId persistId(CompoundTag data);

    /** 由描述数据重建真实完整 handler；不可安全重建时返回 null。 */
    IItemHandler itemHandler(CompoundTag data, HolderLookup.Provider registries);

    /** 把 handler 的变更写回描述数据；默认不需要。 */
    default void save(CompoundTag data) {
    }
}
