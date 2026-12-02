package cc.sighs.informationera.api.disk;

/** 磁盘对外声明的交互能力。 */
public enum DiskCapability {
    /**
     * 磁盘背后有一个真实的、按槽位寻址的 {@code IItemHandler}。
     * 只有这种磁盘才允许通过 {@link DiskAccess#itemHandler()} 操作。
     */
    ITEM_HANDLER,
    /**
     * 磁盘是「长数量 + 文件别名」模型（例如储存卡）。它没有槽位，
     * {@link DiskAccess#itemHandler()} 返回 null，只能读 {@link DiskAccess#quantity}。
     */
    QUANTITY
}
