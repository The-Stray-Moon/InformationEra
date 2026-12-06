package cc.sighs.informationera.server.share;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFile;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.DiskProjection;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.server.disk.DiskBackend;
import cc.sighs.informationera.share.ShareAccess;
import cc.sighs.informationera.share.ShareAcl;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 接收者视角的共享磁盘后端。
 *
 * <p>真实库存是同一份：构造函数里保存的 {@code delegate} 仍指向储存卡 UUID 或第三方
 * provider 的真实 handler。所有读请求返回 ACL 投影；所有写请求先按真实节点路径重新求值，
 * 再调用真实后端。{@link #itemHandler()} 永远返回 null，共享盘不会把裸 handler 暴露给
 * 网络或公开 API，也不会进入自动归类路由。
 */
public final class SharedDiskBackend implements DiskBackend {

    private final MinecraftServer server;
    private final SharedEntry entry;
    private final DiskBackend delegate;
    private final ShareAcl acl;
    private final UUID viewer;
    private final Set<String> teams;
    private final String displayName;

    public SharedDiskBackend(MinecraftServer server, SharedEntry entry, DiskBackend delegate,
                             UUID viewer, Set<String> teams, String displayName) {
        this.server = server;
        this.entry = entry;
        this.delegate = delegate;
        this.acl = entry.acl();
        this.viewer = viewer;
        this.teams = teams == null ? Set.of() : Set.copyOf(teams);
        this.displayName = displayName == null || displayName.isBlank()
                ? entry.diskName() : displayName;
    }

    public SharedEntry entry() {
        return entry;
    }

    public DiskBackend delegate() {
        return delegate;
    }

    @Override
    public DiskId id() {
        return entry.sharedId();
    }

    @Override
    public String driveId() {
        return entry.driveId();
    }

    @Override
    public PlayerDisk disk() {
        return delegate.disk();
    }

    @Override
    public PlayerDisk view() {
        return DiskProjection.build(delegate.disk(), acl, viewer, teams, displayName).disk();
    }

    @Override
    public boolean isRestricted() {
        return true;
    }

    @Override
    public String displayName() {
        return displayName;
    }

    @Override
    public ItemStack iconStack() {
        ItemKey icon = entry.iconKey();
        if (icon != null && server != null) {
            ItemStack stack = ItemStacks.stackOf(icon, 1L, server.registryAccess());
            if (!stack.isEmpty()) {
                return stack;
            }
        }
        ItemStack fallback = delegate.iconStack();
        return fallback == null ? ItemStack.EMPTY : fallback;
    }

    @Override
    public Set<DiskCapability> capabilities() {
        return delegate.capabilities();
    }

    @Override
    public boolean hasItemHandler() {
        return delegate.hasItemHandler();
    }

    @Override
    public boolean hasRealStorage() {
        return delegate.hasRealStorage();
    }

    @Override
    public long extractRawAmount(ItemKey key, long amount) {
        return delegate.extractRawAmount(key, amount);
    }

    @Override
    public long reinsertAmount(ItemKey key, long amount, net.minecraft.core.HolderLookup.Provider registries) {
        return delegate.reinsertAmount(key, amount, registries);
    }

    /** 故意不暴露；真实 handler 只在本次服务端请求内部由 delegate 使用。 */
    @Override
    public IItemHandler itemHandler() {
        return null;
    }

    @Override
    public boolean sharesStorageWith(IItemHandler other) {
        return delegate.sharesStorageWith(other);
    }

    @Override
    public boolean sharesStorageWith(net.minecraft.world.Container other) {
        return delegate.sharesStorageWith(other);
    }

    @Override
    public Set<String> storageIdentities() {
        return delegate.storageIdentities();
    }

    @Override
    public String storageKey() {
        String key = delegate.storageKey();
        return key == null ? null : entry.storageKey();
    }

    @Override
    public String settingsStorageId() {
        return delegate.settingsStorageId();
    }

    @Override
    public boolean keepsZeroStockAliases() {
        // 共享盘使用真实后端策略，不能按虚拟 shared id 或客户端默认判定。
        return delegate.keepsZeroStockAliases();
    }

    @Override
    public ShareAccess accessLevel(String nodeId) {
        if (nodeId == null || nodeId.isBlank()) {
            return ShareAccess.NONE;
        }
        String node = nodeId;
        if (DiskFolder.RECYCLE_ID.equals(node) || delegate.disk().isUnderRecycleBin(node)) {
            return ShareAccess.NONE;
        }
        if (delegate.disk().folder(node) != null) {
            return acl.evaluateFolder(node, delegate.disk()::parentOf, viewer, teams);
        }
        DiskFile file = delegate.disk().file(node);
        if (file == null) {
            return ShareAccess.NONE;
        }
        String parent = delegate.disk().parentOf(node);
        if (parent == null || DiskFolder.RECYCLE_ID.equals(parent)
                || delegate.disk().isUnderRecycleBin(node)) {
            return ShareAccess.NONE;
        }
        return acl.evaluateFolder(parent, delegate.disk()::parentOf, viewer, teams);
    }

    @Override
    public boolean nodeVisible(String nodeId) {
        if (nodeId == null || nodeId.isBlank()) {
            return false;
        }
        String node = nodeId;
        if (DiskFolder.RECYCLE_ID.equals(node) || delegate.disk().isUnderRecycleBin(node)) {
            return false;
        }
        if (DiskFolder.ROOT_ID.equals(node)) {
            return true;
        }
        if (delegate.disk().folder(node) != null) {
            return accessLevel(node).canRead();
        }
        return delegate.disk().file(node) != null && accessLevel(node).canRead();
    }

    /**
     * 取出必须点选一个对查看者可见、且有写权限的别名；同时拒绝任何落在隐藏子树里的
     * 同 key 别名，避免借可见别名把隐藏目录的库存取走。
     */
    @Override
    public boolean canWithdraw(ItemKey key, String fileId) {
        if (key == null || delegate.disk().quantityOf(key) <= 0L) {
            return false;
        }
        List<String> aliases = delegate.disk().aliasFileIds(key);
        if (aliases.isEmpty()) {
            return false;
        }
        if (fileId != null && !fileId.isBlank()) {
            DiskFile chosen = delegate.disk().file(fileId);
            if (chosen == null || !chosen.key().equals(key) || !nodeVisible(fileId)
                    || !accessLevel(fileId).canWrite()) {
                return false;
            }
        }
        // 只要存在一个可见可写的别名就能取出同一份库存；隐藏/只读别名不会被删除或改写，
        // 取空时由 withdrawStored/withdrawAllPreservingAliases 保留为 0。
        for (String alias : aliases) {
            if (nodeVisible(alias) && accessLevel(alias).canWrite()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Set<String> visibleAliases(ItemKey key) {
        if (key == null) {
            return Set.of();
        }
        try {
            java.util.LinkedHashSet<String> visible = new java.util.LinkedHashSet<>();
            for (String alias : delegate.disk().aliasFileIds(key)) {
                if (nodeVisible(alias) && accessLevel(alias).canRead()) {
                    visible.add(alias);
                }
            }
            return Set.copyOf(visible);
        } catch (RuntimeException | LinkageError failure) {
            return Set.of();
        }
    }

    @Override
    public Set<String> protectedAliases(ItemKey key) {
        if (key == null) {
            return Set.of();
        }
        List<String> aliases = delegate.disk().aliasFileIds(key);
        try {
            java.util.LinkedHashSet<String> protectedIds = new java.util.LinkedHashSet<>();
            for (String alias : aliases) {
                if (!nodeVisible(alias) || !accessLevel(alias).canWrite()) {
                    protectedIds.add(alias);
                }
            }
            return Set.copyOf(protectedIds);
        } catch (RuntimeException | LinkageError failure) {
            // 无法证明哪些别名可安全清理时，保守地把全部别名都保留下来。
            return Set.copyOf(aliases);
        }
    }

    @Override
    public boolean rename(String name) {
        if (!acl.isOwner(viewer)) {
            return false;
        }
        if (!delegate.rename(name)) {
            return false;
        }
        entry.setDiskName(delegate.disk().diskName());
        markEntryDirty();
        return true;
    }

    @Override
    public OpResult renameNode(String nodeId, String name) {
        if (DiskFolder.ROOT_ID.equals(nodeId)) {
            return rename(name)
                    ? OpResult.ok("informationera.msg.renamed", name)
                    : OpResult.fail("informationera.msg.shared_owner_only");
        }
        OpResult denied = requireWrite(nodeId);
        if (!denied.isOk()) {
            return denied;
        }
        OpResult result = delegate.disk().rename(nodeId, name);
        if (result.isOk()) {
            delegate.save();
        }
        return result;
    }

    @Override
    public OpResult createFolder(String parentId, String name) {
        OpResult denied = requireWrite(parentId);
        if (!denied.isOk()) {
            return denied;
        }
        OpResult result = delegate.disk().createFolder(parentId, name);
        if (result.isOk()) {
            delegate.save();
        }
        return result;
    }

    @Override
    public OpResult transfer(List<String> nodeIds, String targetFolderId, boolean copy) {
        if (nodeIds == null || nodeIds.isEmpty()) {
            return OpResult.fail("informationera.msg.nothing_selected");
        }
        OpResult targetDenied = requireWrite(targetFolderId);
        if (!targetDenied.isOk()) {
            return targetDenied;
        }
        for (String nodeId : nodeIds) {
            OpResult denied = copy ? requireSubtree(nodeId, ShareAccess.READ)
                    : requireSubtree(nodeId, ShareAccess.WRITE);
            if (!denied.isOk()) {
                return denied;
            }
            if (DiskFolder.RECYCLE_ID.equals(nodeId) || DiskFolder.ROOT_ID.equals(nodeId)) {
                return OpResult.fail("informationera.msg.invalid_move");
            }
        }
        OpResult result = delegate.disk().transfer(nodeIds, targetFolderId, copy);
        if (result.isOk()) {
            delegate.save();
        }
        return result;
    }

    @Override
    public OpResult toRecycleBin(List<String> nodeIds) {
        if (nodeIds == null || nodeIds.isEmpty()) {
            return OpResult.fail("informationera.msg.nothing_selected");
        }
        for (String nodeId : nodeIds) {
            OpResult denied = requireSubtree(nodeId, ShareAccess.WRITE);
            if (!denied.isOk()) {
                return denied;
            }
            if (DiskFolder.RECYCLE_ID.equals(nodeId) || DiskFolder.ROOT_ID.equals(nodeId)) {
                return OpResult.fail("informationera.msg.protected_node");
            }
        }
        OpResult result = delegate.disk().toRecycleBin(nodeIds);
        if (result.isOk()) {
            delegate.save();
        }
        return result;
    }

    @Override
    public OpResult restoreFromRecycleBin(List<String> nodeIds) {
        // 共享视图不展示回收站，因此没有合法的恢复入口；伪造请求一律拒绝。
        return OpResult.fail("informationera.msg.shared_recycle_hidden");
    }

    @Override
    public OpResult purge(List<String> nodeIds) {
        if (nodeIds == null || nodeIds.isEmpty()) {
            return OpResult.fail("informationera.msg.nothing_selected");
        }
        for (String nodeId : nodeIds) {
            if (DiskFolder.ROOT_ID.equals(nodeId) || DiskFolder.RECYCLE_ID.equals(nodeId)) {
                return OpResult.fail("informationera.msg.protected_node");
            }
            OpResult denied = requireSubtree(nodeId, ShareAccess.MANAGE);
            if (!denied.isOk()) {
                return denied;
            }
        }
        OpResult result = delegate.purge(nodeIds);
        return result;
    }

    @Override
    public OpResult emptyRecycleBin() {
        return OpResult.fail("informationera.msg.shared_recycle_hidden");
    }

    @Override
    public long insert(ItemKey key, long amount, String displayName, String folderId) {
        if (!nodeVisible(folderId) || !accessLevel(folderId).canWrite()) {
            return 0L;
        }
        long accepted = delegate.insert(key, amount, displayName, folderId);
        if (accepted > 0L) {
            entry.setDiskName(delegate.disk().diskName());
        }
        return accepted;
    }

    @Override
    public ItemStack extract(ItemKey key, long amount) {
        return extract(key, amount, null);
    }

    @Override
    public ItemStack extract(ItemKey key, long amount, String keepFileId) {
        if (!canWithdraw(key, keepFileId)) {
            return ItemStack.EMPTY;
        }
        if (delegate.hasRealStorage()) {
            long taken = delegate.extractRawAmount(key, amount);
            if (taken <= 0L) {
                return ItemStack.EMPTY;
            }
            long stored = withdrawStored(key, taken, keepFileId);
            if (stored != taken) {
                delegate.reinsertAmount(key, taken, server.registryAccess());
                return ItemStack.EMPTY;
            }
            delegate.save();
            return ItemStacks.stackOf(key, taken, server.registryAccess());
        }
        long stored = withdrawStored(key, amount, keepFileId);
        if (stored <= 0L) {
            return ItemStack.EMPTY;
        }
        return ItemStacks.stackOf(key, stored, server.registryAccess());
    }

    @Override
    public ItemStack extractRaw(ItemKey key, long amount) {
        if (!canWithdraw(key, null)) {
            return ItemStack.EMPTY;
        }
        return delegate.extractRaw(key, amount);
    }

    @Override
    public long count(ItemKey key) {
        return delegate.count(key);
    }

    @Override
    public long discard(ItemKey key, long amount) {
        return delegate.discard(key, amount);
    }

    @Override
    public long reinsert(ItemStack stack) {
        return delegate.reinsert(stack);
    }

    @Override
    public void save() {
        delegate.save();
    }

    @Override
    public boolean allowsDeposit(ServerPlayer player, ItemStack stack) {
        return delegate.allowsDeposit(player, stack);
    }

    @Override
    public String ticketStorageId() {
        return entry.driveId();
    }

    @Override
    public boolean matchesTicketStorage(String storageId) {
        return entry.driveId().equals(storageId);
    }

    private void markEntryDirty() {
        SharedDiskStore store = SharedDiskStore.get(server);
        if (store != null) {
            store.setDirty();
        }
    }

    private OpResult requireSubtree(String nodeId, ShareAccess required) {
        if (nodeId == null || nodeId.isBlank()) {
            return OpResult.fail("informationera.msg.shared_node_hidden");
        }
        if (DiskFolder.RECYCLE_ID.equals(nodeId) || delegate.disk().isUnderRecycleBin(nodeId)) {
            return OpResult.fail("informationera.msg.shared_node_hidden");
        }
        if (!nodeVisible(nodeId) || !accessLevel(nodeId).atLeast(required)) {
            return OpResult.fail(required.canManage()
                    ? "informationera.msg.shared_manage_required"
                    : "informationera.msg.shared_write_required");
        }
        DiskFolder folder = delegate.disk().folder(nodeId);
        if (folder != null) {
            for (String child : delegate.disk().childrenOf(nodeId)) {
                OpResult denied = requireSubtree(child, required);
                if (!denied.isOk()) {
                    return denied;
                }
            }
        }
        return OpResult.ok("");
    }

    private OpResult requireRead(String nodeId) {
        if (!nodeVisible(nodeId)) {
            return OpResult.fail("informationera.msg.shared_node_hidden");
        }
        if (!accessLevel(nodeId).canRead()) {
            return OpResult.fail("informationera.msg.shared_read_required");
        }
        return OpResult.ok("");
    }

    private OpResult requireWrite(String nodeId) {
        if (!nodeVisible(nodeId)) {
            return OpResult.fail("informationera.msg.shared_node_hidden");
        }
        if (!accessLevel(nodeId).canWrite()) {
            return OpResult.fail("informationera.msg.shared_write_required");
        }
        return OpResult.ok("");
    }

    @Override
    public String toString() {
        return "SharedDiskBackend{" + entry.driveId() + ", viewer=" + viewer + '}';
    }
}
