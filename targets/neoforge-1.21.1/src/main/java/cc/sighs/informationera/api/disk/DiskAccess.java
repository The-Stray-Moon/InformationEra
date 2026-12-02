package cc.sighs.informationera.api.disk;

import cc.sighs.informationera.disk.ItemKey;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * {@link InformationEraNeoForge121#withDisk} 回调期间可用的磁盘访问面。
 *
 * <p>该对象只在回调执行期间有效。框架每次回调都会重新解析玩家当前仍持有的磁盘；
 * 不要把 {@link #itemHandler()} 保存到字段、缓存到别处或跨 tick 使用。精妙背包等
 * 可选模组的类型不会出现在这里。
 */
public interface DiskAccess {

    /** 本次解析到的磁盘描述。 */
    DiskInfo info();

    /**
     * 真实槽位型磁盘的物品接口；储存卡等数量型磁盘返回 {@code null}。
     *
     * <p>返回的是 NeoForge 标准 {@link IItemHandler}，不是具体实现类。调用方必须检查
     * {@link DiskCapability#ITEM_HANDLER} 或 null，不能把 null 当成空库存对账。
     */
    IItemHandler itemHandler();

    /** 数量型磁盘（含储存卡）当前该物品的真实数量；槽位型磁盘也会按真实 handler 统计。 */
    long quantity(ItemKey key);
}
