package cc.sighs.informationera.net;

/**
 * 客户端 → 服务端 的请求类型常量。
 *
 * <p>所有磁盘变更都只有这一个入口：客户端只描述意图，服务端校验并执行，再把权威状态推回。
 * 因此客户端永远不持有可被篡改的状态，也无法凭空造出物品。
 */
public final class RequestType {

    /** 打开磁盘：请求整棵树与库存。 */
    public static final int OPEN = 1;
    /** 新建文件夹。 */
    public static final int CREATE_FOLDER = 2;
    /** 重命名文件或文件夹。 */
    public static final int RENAME = 3;
    /** 移动节点。 */
    public static final int MOVE = 4;
    /** 复制节点（不产生物品，只增加对同一份库存的引用）。 */
    public static final int COPY = 5;
    /** 移入回收站。 */
    public static final int TO_RECYCLE = 6;
    /** 从回收站还原。 */
    public static final int RESTORE = 7;
    /** 彻底删除（会丢弃只被这些文件引用的物品数量）。 */
    public static final int PURGE = 8;
    /** 清空回收站。 */
    public static final int EMPTY_RECYCLE = 9;
    /** 把玩家背包/容器里的物品存入磁盘。 */
    public static final int DEPOSIT = 10;
    /** 把磁盘里的物品取出到某个容器槽位。 */
    public static final int WITHDRAW = 11;
    /** 设置磁盘名称。 */
    public static final int RENAME_DISK = 12;
    /** 把磁盘里的物品取出到玩家物品栏（自动合并进已有堆叠）。 */
    public static final int WITHDRAW_TO_INVENTORY = 13;
    /** 换槽：设备插槽（插卡区 / 功能模块）与玩家物品栏的一个槽位整体互换。 */
    public static final int SWAP_SLOT = 14;
    /** 只问一次设备与磁盘状态，不产生任何变更、也不报错。 */
    public static final int STATUS = 15;
    /** Set server-owned path rules and automatic inventory sweep state. */
    public static final int PATH_RULES = 16;
    /** Initialize the currently installed blank chip with one dynamic categorization mode. */
    public static final int PATH_RULE_INIT = 17;
    /** Confirm a pending "drain stock with multiple aliases" withdraw ticket. */
    public static final int WITHDRAW_CONFIRM = 18;
    /** Lightweight drive/backpack refresh that does not resend the storage-card body. */
    public static final int DRIVES = 19;
    /** Preflight a cross-drive copy; returns a ticket and a quantity plan, never mutates. */
    public static final int CROSS_DRIVE_COPY = 20;
    /** Preflight a cross-drive cut/drag (all quantity); returns a ticket, never mutates. */
    public static final int CROSS_DRIVE_TRANSFER = 21;
    /** Confirm a cross-drive ticket with the chosen quantity and source-alias choice. */
    public static final int CROSS_DRIVE_CONFIRM = 22;
    /** Preflight a multi-selection/folder cross-drive copy; one batch ticket, never mutates. */
    public static final int CROSS_DRIVE_BATCH_COPY = 23;
    /** Preflight a multi-selection/folder cross-drive cut/drag; one batch ticket, never mutates. */
    public static final int CROSS_DRIVE_BATCH_TRANSFER = 24;
    /** Load a chip/disk rule container into the editor; does not mutate rules. */
    public static final int PATH_RULE_LOAD = 25;
    /** Deposit the authoritative carried stack into a target folder without an inventory relay. */
    public static final int DEPOSIT_CARRIED = 26;

    private RequestType() {
    }
}
