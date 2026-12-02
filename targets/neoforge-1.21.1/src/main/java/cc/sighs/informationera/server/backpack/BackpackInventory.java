package cc.sighs.informationera.server.backpack;

import cc.sighs.informationera.disk.ItemKey;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;

import java.util.Map;

/**
 * 一只真实背包的只读身份与读写入口。
 *
 * <p>数量、槽位、组件和容量全部由精妙背包自己的 handler 决定；信息时代的磁盘布局只保存
 * 「玩家把哪些物品种类放在哪个文件夹、叫什么名字」这层元数据，不复制物品。
 *
 * <p>本接口刻意不出现任何精妙背包/核心类型：未安装模组时，服务端只加载这个普通接口，
 * 不会因为缺少可选依赖而崩溃。
 */
public interface BackpackInventory {

    /** 背包里的真实内容统计（含显示名），用于把 Explorer 的库存同步成背包的镜像。 */
    Contents contents(HolderLookup.Provider registries);

    /** 按真实 handler 的容量/组件/过滤规则插入，返回实际接收的数量。绝不复制物品。 */
    long insert(ItemKey key, long amount, HolderLookup.Provider registries);

    /** 按真实 handler 取出最多 {@code amount} 个，返回实际取出的物品堆（可能为空）。 */
    ItemStack extract(ItemKey key, long amount, HolderLookup.Provider registries);

    /** 丢弃最多 {@code amount} 个（彻底删除），返回实际丢弃数量。 */
    long discard(ItemKey key, long amount, HolderLookup.Provider registries);

    /** 把背包里该物品的数量精确统计出来。 */
    long count(ItemKey key, HolderLookup.Provider registries);

    /**
     * 这只背包的真实储存身份：自定义 drive id 与精妙背包 contents UUID。
     *
     * <p>不同物品栈（不同自定义 drive id）可能指向同一份精妙背包 contents，因此只比较
     * drive id 不够；嵌套检查必须同时看真实库存身份。
     *
     * @return null 表示无法读取；调用方必须按“无法证明安全”拒绝嵌套，不能 fail-open
     */
    java.util.Set<String> identities();

    /**
     * 递归检查本背包的真实库存里是否包含目标身份之一。
     *
     * <p>返回 {@link Nesting#ABSENT} 只表示在深度上限内完整读完了所有可达背包且未命中；
     * 深度超限、读不到子背包、发现循环等任何无法证明安全的情况都返回
     * {@link Nesting#UNKNOWN}，调用方必须拒绝。
     */
    Nesting containsAny(java.util.Set<String> targetIdentities);

    /** 嵌套检查结果；只有 {@link #ABSENT} 可以视为安全。 */
    enum Nesting {
        ABSENT,
        FOUND,
        UNKNOWN
    }

    /** 背包物品当前的显示名（自定义名优先，否则本地化默认名）。 */
    String displayName();

    /** 修改背包物品的自定义名称；磁盘名称随物品名称一起变化。 */
    boolean rename(String displayName);

    /** 把 handler 的变更写回物品组件/背包存档数据。 */
    void save();

    /** 背包内容统计快照。 */
    record Contents(Map<ItemKey, Long> counts, Map<ItemKey, String> names, boolean complete) {
        public Contents {
            counts = counts == null ? Map.of() : Map.copyOf(counts);
            names = names == null ? Map.of() : Map.copyOf(names);
        }

        public static Contents empty() {
            return new Contents(Map.of(), Map.of(), true);
        }

        /** 无法完整读取真实库存；调用方不得把它当作空库存对账。 */
        public static Contents failed() {
            return new Contents(Map.of(), Map.of(), false);
        }
    }
}
