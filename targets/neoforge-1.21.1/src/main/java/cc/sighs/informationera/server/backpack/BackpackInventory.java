package cc.sighs.informationera.server.backpack;

import java.util.Set;

/**
 * 一只真实背包的嵌套安全视图。
 *
 * <p>物品的数量、槽位、组件和容量全部由精妙背包自己的 handler 决定；需要真实读写时，
 * 通用磁盘后端通过 {@code ItemDiskProvider} 拿到完整 handler，不在这里复制一套库存实现。
 * 因此本接口只保留嵌套检查需要的身份与递归查询，刻意不出现任何精妙背包/核心类型。
 */
public interface BackpackInventory {

    /**
     * 这只背包的真实储存身份：自定义 drive id 与精妙背包 contents UUID。
     *
     * <p>不同物品栈（不同自定义 drive id）可能指向同一份精妙背包 contents，因此只比较
     * drive id 不够；嵌套检查必须同时看真实库存身份。
     *
     * @return null 表示无法读取；调用方必须按“无法证明安全”拒绝嵌套，不能 fail-open
     */
    Set<String> identities();

    /**
     * 递归检查本背包的真实库存里是否包含目标身份之一。
     *
     * <p>返回 {@link Nesting#ABSENT} 只表示在深度上限内完整读完了所有可达背包且未命中；
     * 深度超限、读不到子背包、发现循环等任何无法证明安全的情况都返回
     * {@link Nesting#UNKNOWN}，调用方必须拒绝。
     */
    Nesting containsAny(Set<String> targetIdentities);

    /** 嵌套检查结果；只有 {@link #ABSENT} 可以视为安全。 */
    enum Nesting {
        ABSENT,
        FOUND,
        UNKNOWN
    }
}
