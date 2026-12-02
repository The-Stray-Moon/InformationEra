package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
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
 * 物品在提供方自己的 {@link IItemHandler} 里，数量型磁盘（储存卡）则只有布局库存。
 * 调用方只按 {@link #hasItemHandler()} 分支，不再检查具体实现类。
 */
public interface DiskBackend {

    DiskId id();

    default String driveId() {
        return id().wire();
    }

    PlayerDisk disk();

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

    /** 真实、完整的槽位 handler；数量型磁盘返回 null。只在本次请求/回调内有效。 */
    IItemHandler itemHandler();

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

    /** 重命名节点；根节点就是磁盘本身。 */
    default OpResult renameNode(String nodeId, String name) {
        if (DiskFolder.ROOT_ID.equals(nodeId)) {
            return rename(name)
                    ? OpResult.ok("informationera.msg.renamed", name)
                    : OpResult.fail("informationera.msg.rename_rejected");
        }
        return disk().rename(nodeId, name);
    }

    /** 入账到真实库存/布局，返回实际接收数量。 */
    long insert(ItemKey key, long amount, String displayName, String folderId);

    /** 从真实库存取出并同步布局；返回实际取出的物品堆。 */
    ItemStack extract(ItemKey key, long amount);

    /** 只从真实库存取出，不改布局；用于确认票据流程。 */
    ItemStack extractRaw(ItemKey key, long amount);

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
        if (!hasItemHandler()) {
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
        if (!hasItemHandler()) {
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
