package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.share.ShareAccess;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 网络层与公开 API 共同依赖的磁盘抽象。
 *
 * <p>磁盘的布局（文件夹/文件/数量镜像）始终在 {@link PlayerDisk} 里。槽位型磁盘的真实
 * 物品在提供方自己的 {@link IItemHandler} 里，外部数量盘的真实数量在提供方自己的长数量
 * 库存里，数量型磁盘（储存卡）则只有布局库存。调用方必须按 {@link #hasRealStorage()} 与
 * {@link #hasItemHandler()} 分支，不再检查具体实现类。
 */
public interface DiskBackend {

    DiskId id();

    default String driveId() {
        return id().wire();
    }

    PlayerDisk disk();

    /**
     * 发给客户端/公开视图的只读磁盘。
     *
     * <p>本地磁盘就是 {@link #disk()}；共享盘返回按 ACL 过滤后的投影，绝不把整盘下发后
     * 再让客户端隐藏。写操作仍必须走 {@link #disk()} 背后的真实后端并逐次校验权限。
     */
    default PlayerDisk view() {
        return disk();
    }

    /** 共享盘为 true；本地盘为 false。 */
    default boolean isRestricted() {
        return false;
    }

    /**
     * 是否依赖临时运行状态（例如玩家持有的无线终端、距离、电量、活动网络）。
     *
     * <p>临时盘不会进入路径规则自动归类；磁盘消失不能当作空盘或删除布局。
     */
    default boolean isTransientStorage() {
        return false;
    }

    /**
     * 节点（文件夹或文件）的有效权限。本地盘恒为管理。
     *
     * <p>共享盘按真实路径与当前查看者的实时队伍重新求值，不能使用客户端状态。
     */
    default ShareAccess accessLevel(String nodeId) {
        return ShareAccess.MANAGE;
    }

    /** 节点是否出现在当前视图里（隐藏节点不能被任何请求引用）。 */
    default boolean nodeVisible(String nodeId) {
        return true;
    }

    /** 按物品 key / 点选文件判断是否可以取出；共享盘要求该别名对查看者可见且有写权限。 */
    default boolean canWithdraw(ItemKey key, String fileId) {
        return true;
    }

    /** 布局快照；用于取出/删除事务回滚。 */
    default PlayerDisk.Snapshot snapshot() {
        return disk().snapshot();
    }

    /** 恢复布局快照。 */
    default void restore(PlayerDisk.Snapshot snapshot) {
        disk().restore(snapshot);
    }

    String displayName();

    ItemStack iconStack();

    Set<DiskCapability> capabilities();

    default boolean hasItemHandler() {
        return capabilities().contains(DiskCapability.ITEM_HANDLER);
    }

    /**
     * 是否有独立于布局库存的真实储存。
     *
     * <p>槽位型磁盘和网络数量盘为 true；储存卡这类“布局本身就是唯一库存”的数量盘为
     * false。调用方必须按本方法决定是否执行真实取出/丢弃，不能只按 {@link #hasItemHandler()}
     * 分支，否则外部数量盘会被当成卡盘凭空加减。
     */
    default boolean hasRealStorage() {
        return hasItemHandler();
    }

    /** 真实、完整的槽位 handler；数量型磁盘返回 null。只在本次请求/回调内有效。 */
    IItemHandler itemHandler();

    /**
     * 目标 handler 是否属于本磁盘的同一份真实储存。
     *
     * <p>用于阻止「从背包盘取出后又放进背包自己打开的槽位」这类同源转移：真实库存只
     * 减不增、布局却会减少，等于凭空复制。无法证明身份时返回 false，由调用方继续走
     * 其他校验；能确认同源时必须拒绝。
     */
    default boolean sharesStorageWith(IItemHandler other) {
        return false;
    }

    /**
     * 目标原版容器是否就是本磁盘真实 handler 背后的容器。
     *
     * <p>有些槽位直接包装 {@link net.minecraft.world.Container}，不暴露 handler；这条重载
     * 让 {@code InvWrapper} 之类的桥接也能被识别为同源。
     */
    default boolean sharesStorageWith(net.minecraft.world.Container other) {
        return false;
    }

    /**
     * 真实储存身份集合：卡为 {@code card:<uuid>}，槽位型磁盘包含稳定 drive id 和
     * provider 提供的底层身份（例如精妙背包 contents UUID）。
     *
     * @return null 表示无法证明身份；跨盘转移必须拒绝，不能当成空集合
     */
    Set<String> storageIdentities();

    /** 身份集合的稳定键；无法读取时返回 null。 */
    default String storageKey() {
        Set<String> identities = storageIdentities();
        if (identities == null || identities.isEmpty()) {
            return null;
        }
        return String.join("\u001f", new java.util.TreeSet<>(identities));
    }

    boolean rename(String name);

    /** 重命名节点；根节点就是磁盘本身。共享盘覆盖此方法做权限与可见性校验。 */
    default OpResult renameNode(String nodeId, String name) {
        if (DiskFolder.ROOT_ID.equals(nodeId)) {
            return rename(name)
                    ? OpResult.ok("informationera.msg.renamed", name)
                    : OpResult.fail("informationera.msg.rename_rejected");
        }
        return disk().rename(nodeId, name);
    }

    default OpResult createFolder(String parentId, String name) {
        return disk().createFolder(parentId, name);
    }

    default OpResult transfer(List<String> nodeIds, String targetFolderId, boolean copy) {
        return disk().transfer(nodeIds, targetFolderId, copy);
    }

    default OpResult toRecycleBin(List<String> nodeIds) {
        return disk().toRecycleBin(nodeIds);
    }

    default OpResult restoreFromRecycleBin(List<String> nodeIds) {
        return disk().restoreFromRecycleBin(nodeIds);
    }

    /** Cap a transfer before writing the destination when the source has powered/permission-limited extraction. */
    default long transferableAmount(ItemKey key, long requested) {
        return requested;
    }

    /** 入账到真实库存/布局，返回实际接收数量。 */
    long insert(ItemKey key, long amount, String displayName, String folderId);

    /** 从真实库存取出并同步布局；返回实际取出的物品堆。 */
    ItemStack extract(ItemKey key, long amount);

    /**
     * 带保留文件上下文的取出；默认忽略 keepFileId。
     *
     * <p>共享盘覆盖它，确保取空时保留不可见/不可写别名而不是删除它们。
     */
    default ItemStack extract(ItemKey key, long amount, String keepFileId) {
        return extract(key, amount);
    }

    /**
     * 当前查看者可见的该物品别名。默认是磁盘上的全部别名；共享盘只返回 ACL 可见的别名，
     * 供确认框计数/指纹使用，避免泄露隐藏别名数量。
     */
    default Set<String> visibleAliases(ItemKey key) {
        return new java.util.LinkedHashSet<>(disk().aliasFileIds(key));
    }

    /**
     * 取空时必须保留的别名（不可见或不可写）。默认没有。
     *
     * <p>共享盘覆盖它；这些别名在取空后保留在原位置并显示 0，不会被删除或改写。
     */
    default Set<String> protectedAliases(ItemKey key) {
        return Set.of();
    }

    /**
     * 真实磁盘设置键；必须来自卡 UUID / provider 稳定身份，不能是虚拟共享 drive。
     *
     * @return null 表示无法证明真实身份；设置页应拒绝，不能使用客户端默认值
     */
    default String settingsStorageId() {
        return storageKey();
    }

    /** 该盘是否开启“允许 0 库存物品”。默认 true（旧存档/未知盘安全默认）。 */
    default boolean keepsZeroStockAliases() {
        return true;
    }

    /**
     * 取空时必须保留的别名集合。包含 ACL 红线（隐藏/只读）以及该盘“允许 0 库存”策略。
     */
    default Set<String> preservedAliases(ItemKey key) {
        java.util.LinkedHashSet<String> preserve = new java.util.LinkedHashSet<>();
        if (key != null) {
            preserve.addAll(protectedAliases(key));
            if (keepsZeroStockAliases()) {
                preserve.addAll(disk().aliasFileIds(key));
            }
        }
        return Set.copyOf(preserve);
    }

    /**
     * 只按布局库存取出（数量型盘），并在取空时保留受保护别名。
     *
     * <p>保留哪些别名完全由磁盘设置与 ACL 决定：开启时保留全部，关闭时只保留 ACL 红线。
     * 参数 {@code keepFileId} 为旧的客户端“保留一个”入口，已不再参与策略，保留它只为兼容
     * 现有调用签名；客户端 KEEP 选择和旧票据都不能改变取空结果。
     *
     * <p>槽位型盘的真实物品取出走 {@link #extract(ItemKey, long, String)}；本方法用于
     * 数量盘和已经完成真实提取后的布局同步。返回实际取出的数量。
     */
    default long withdrawStored(ItemKey key, long amount, String keepFileId) {
        if (key == null || amount <= 0L) {
            return 0L;
        }
        PlayerDisk disk = disk();
        long available = disk.quantityOf(key);
        long take = Math.min(available, amount);
        if (take <= 0L) {
            return 0L;
        }
        if (take >= available) {
            Set<String> preserved = preservedAliases(key);
            if (!preserved.isEmpty()) {
                int removed = disk.withdrawAllPreservingAliases(key, preserved, Set.of());
                return removed < 0 ? 0L : take;
            }
        }
        return disk.withdraw(key, take);
    }

    /** 只从真实库存取出，不改布局；用于确认票据流程。 */
    ItemStack extractRaw(ItemKey key, long amount);

    /**
     * 只从真实库存取出长数量，不改布局；用于跨盘真实转移。
     *
     * <p>默认实现受 {@link ItemStack} 数量上限约束；支持原生长数量的外部盘应覆盖。
     */
    default long extractRawAmount(ItemKey key, long amount) {
        ItemStack stack = extractRaw(key, amount);
        return stack == null || stack.isEmpty() ? 0L : stack.getCount();
    }

    /**
     * 只把长数量放回真实库存，不改布局；用于跨盘失败回滚。
     */
    default long reinsertAmount(ItemKey key, long amount, HolderLookup.Provider registries) {
        if (key == null || amount <= 0L) {
            return 0L;
        }
        long remaining = amount;
        long accepted = 0L;
        while (remaining > 0L) {
            int chunk = (int) Math.min(remaining, Integer.MAX_VALUE);
            ItemStack stack = ItemStacks.stackOf(key, 1L, registries);
            if (stack.isEmpty()) {
                break;
            }
            stack.setCount(chunk);
            long moved = reinsert(stack);
            accepted += moved;
            remaining -= moved;
            if (moved <= 0L || moved < chunk) {
                break;
            }
        }
        return accepted;
    }

    /** 真实数量；读不出来返回 -1，调用方不得当成 0。 */
    long count(ItemKey key);

    /** 彻底丢弃真实库存里的数量；布局由调用方另行处理。 */
    long discard(ItemKey key, long amount);

    /** 把已经取出的物品放回真实库存。 */
    long reinsert(ItemStack stack);

    void save();

    /** 是否允许把该物品栈存入本盘；默认允许，需要防嵌套的 provider 必须覆盖。 */
    default boolean allowsDeposit(ServerPlayer player, ItemStack stack) {
        return true;
    }

    /** 确认票据使用的储存身份：卡 UUID 字符串，或槽位型磁盘的稳定 drive id。 */
    String ticketStorageId();

    /** 确认票据重新解析后是否仍是同一块盘。 */
    boolean matchesTicketStorage(String storageId);

    /**
     * 永久删除节点。槽位型磁盘会先校验真实数量足够，再从真实 handler 丢弃同样的数量。
     */
    default OpResult purge(List<String> nodeIds) {
        PlayerDisk disk = disk();
        Map<ItemKey, Long> before = new HashMap<>(disk.inventory());
        PlayerDisk.Snapshot snapshot = disk.snapshot();
        OpResult result = disk.purge(nodeIds);
        if (!result.isOk()) {
            return result;
        }
        if (!hasRealStorage()) {
            save();
            return result;
        }
        Map<ItemKey, Long> after = disk.inventory();
        Map<ItemKey, Long> lost = new HashMap<>();
        for (Map.Entry<ItemKey, Long> entry : before.entrySet()) {
            long remaining = after.getOrDefault(entry.getKey(), 0L);
            long amount = entry.getValue() - remaining;
            if (amount > 0L) {
                if (count(entry.getKey()) < amount) {
                    disk.restore(snapshot);
                    return OpResult.fail("informationera.msg.disk_unstable");
                }
                lost.put(entry.getKey(), amount);
            }
        }
        for (Map.Entry<ItemKey, Long> entry : lost.entrySet()) {
            discard(entry.getKey(), entry.getValue());
        }
        save();
        return result;
    }

    /** 清空回收站。槽位型磁盘通过逐项 purge，保证真实库存同步丢弃。 */
    default OpResult emptyRecycleBin() {
        if (!hasRealStorage()) {
            OpResult result = disk().emptyRecycleBin();
            if (result.isOk()) {
                save();
            }
            return result;
        }
        List<String> recycled = new ArrayList<>(disk().childrenOf(DiskFolder.RECYCLE_ID));
        if (recycled.isEmpty()) {
            return OpResult.fail("informationera.msg.recycle_empty");
        }
        return purge(recycled);
    }
}
