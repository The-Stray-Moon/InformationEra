package cc.sighs.informationera.server.share;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.DriveKey;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.item.StorageCardItem;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.server.disk.DiskBackend;
import cc.sighs.informationera.server.disk.LocatorAccess;
import cc.sighs.informationera.server.disk.PlayerDiskService;
import cc.sighs.informationera.server.disk.StorageGeneratorDisks;
import cc.sighs.informationera.share.ShareAccess;
import cc.sighs.informationera.share.ShareAcl;
import cc.sighs.informationera.share.ShareRule;
import cc.sighs.informationera.util.DeviceSlots;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.scores.PlayerTeam;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 共享业务入口：绑定真实磁盘、解析离线储存卡、生成投影、校验编辑权限。
 *
 * <p>这里不复制库存。储存卡通过卡 UUID 从 {@link PlayerDiskStore} 直接读取；槽位型
 * 第三方磁盘只在所有者在线且仍持有该物品时挂载真实后端。没有实现持久离线解析的
 * provider 不会被空盘或快照冒充，而是在共享列表中标记为不可用。
 */
public final class SharedDiskService {

    private SharedDiskService() {
    }

    /** 编辑器目标：真实条目、文件夹、路径、当前查看者权限与 revision。 */
    public record Target(SharedEntry entry, String folderId, List<String> folderPath,
                         boolean owner, ShareAccess access, int revision, boolean available,
                         String driveId, String editDriveId, String diskName, UUID ownerId,
                         String ownerName, List<ShareRule> rules, List<ShareRule> inheritedRules) {

        public boolean editable() {
            return available && (owner || (access.canManage() && !DiskFolder.ROOT_ID.equals(folderId)));
        }
    }

    /** ACL 保存结果；冲突时 revision 为当前服务端值。 */
    public record SaveResult(boolean saved, int revision, String errorKey) {
        public static SaveResult ok(int revision) {
            return new SaveResult(true, revision, "");
        }

        public static SaveResult conflict(int revision) {
            return new SaveResult(false, revision, "informationera.msg.share_conflict");
        }

        public static SaveResult denied(String key) {
            return new SaveResult(false, -1, key);
        }
    }

    // ---------------------------------------------------------------- 身份与队伍

    public static boolean isSharedDriveId(DiskId id) {
        return id != null && DiskId.NAMESPACE.equals(id.namespace())
                && id.path().startsWith("shared/");
    }

    private static boolean isCarriedTerminalDisk(DiskId id) {
        return id != null && DiskId.NAMESPACE.equals(id.namespace())
                && id.path().startsWith("terminal/");
    }

    public static SharedEntry entryByDriveId(String raw) {
        DiskId id = DiskId.parse(raw);
        if (!isSharedDriveId(id)) {
            return null;
        }
        String rawEntry = id.path().substring("shared/".length());
        try {
            UUID entryId = UUID.fromString(rawEntry);
            MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
            SharedDiskStore store = SharedDiskStore.get(server);
            return store == null ? null : store.entry(entryId);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public static Set<String> teamsOf(ServerPlayer player) {
        if (player == null || player.getServer() == null) {
            return Set.of();
        }
        try {
            PlayerTeam team = player.getServer().getScoreboard()
                    .getPlayersTeam(player.getGameProfile().getName());
            return team == null ? Set.of() : Set.of(team.getName());
        } catch (RuntimeException failure) {
            return Set.of();
        }
    }

    public static Set<String> teamsOf(UUID playerId) {
        MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null || playerId == null) {
            return Set.of();
        }
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        return player == null ? Set.of() : teamsOf(player);
    }

    // ---------------------------------------------------------------- 本地绑定 / 编辑器目标

    /**
     * 把当前玩家自己的一块本地磁盘（或其中的文件夹）绑定到共享记录。
     *
     * <p>磁盘身份只来自储存卡 UUID 或稳定 provider drive id；节点必须是真实文件夹。
     */
    public static Target bindLocal(ServerPlayer player, String driveOrKey, String nodeKey) {
        if (player == null || !LocatorAccess.installed(player)) {
            return null;
        }
        String driveId = PlayerDiskService.normalizeDriveId(driveOrKey);
        DiskId id = DiskId.parse(driveId);
        if (id == null || isSharedDriveId(id)) {
            return null;
        }
        if (StorageGeneratorDisks.isGeneratorDisk(id)) {
            // 世界方块磁盘只属于放置者本人，不能作为共享盘暴露。
            return null;
        }
        if (isCarriedTerminalDisk(id)) {
            // 随身体终端依赖距离、电量和活动网络，离线/共享无法证明，不提供快照。
            return null;
        }
        DiskBackend backend = PlayerDiskService.resolveLocal(player, id);
        if (backend == null) {
            return null;
        }
        String folderId = resolveFolder(backend.disk(), DriveKey.strip(nodeKey));
        if (folderId == null) {
            return null;
        }
        SharedDiskStore store = SharedDiskStore.get(player.getServer());
        if (store == null) {
            return null;
        }
        Binding binding = bindingOf(player, id, backend);
        if (binding == null) {
            return null;
        }
        SharedEntry entry = store.findByStorage(binding.storageKey());
        if (entry != null && !entry.isOwner(player.getUUID())) {
            // 实体转手：新持有者不继承旧所有者的 ACL 管理；旧共享立即失效。
            store.revokeOnTransfer(entry.entryId(), player.getUUID(), player.getGameProfile().getName());
        }
        ItemKey icon = iconOf(backend, player);
        entry = store.findOrCreate(player.getUUID(), player.getGameProfile().getName(),
                binding.kind(), binding.bindingId(), binding.storageKey(),
                backend.displayName(), icon);
        if (entry == null) {
            return null;
        }
        entry.setDiskName(backend.disk().diskName());
        store.setDirty();
        return targetOf(entry, backend, folderId, player, id.wire());
    }

    /**
     * 打开共享编辑器：所有者用自己的磁盘 id，受托管理者用共享盘 id + 真实 folderId。
     */
    public static Target target(ServerPlayer player, String driveOrKey, String nodeKey) {
        if (player == null || !LocatorAccess.installed(player)) {
            return null;
        }
        DiskId parsed = DiskId.parse(PlayerDiskService.normalizeDriveId(driveOrKey));
        if (parsed == null) {
            return null;
        }
        if (isSharedDriveId(parsed)) {
            SharedEntry entry = entryByDriveId(parsed.wire());
            if (entry == null || entry.isOwner(player.getUUID())) {
                return null;
            }
            SharedDiskBackend mount = mount(player, parsed);
            if (mount == null) {
                return null;
            }
            String folderId = resolveFolder(mount.disk(), DriveKey.strip(nodeKey));
            if (folderId == null) {
                return null;
            }
            ShareAccess access = mount.accessLevel(folderId);
            if (!access.canManage()) {
                return null;
            }
            return targetOf(entry, mount.delegate(), folderId, player, parsed.wire());
        }
        return bindLocal(player, parsed.wire(), nodeKey);
    }

    private static Target targetOf(SharedEntry entry, DiskBackend backend, String folderId,
                                   ServerPlayer viewer, String editDriveId) {
        boolean owner = entry.isOwner(viewer.getUUID());
        ShareAccess access = owner ? ShareAccess.MANAGE
                : entry.acl().evaluateFolder(folderId, backend.disk()::parentOf,
                viewer.getUUID(), teamsOf(viewer));
        List<ShareRule> rules = entry.acl().rules(folderId);
        List<ShareRule> inherited = inheritedRules(entry, backend.disk(), folderId);
        return new Target(entry, folderId, pathOf(backend.disk(), folderId), owner, access,
                entry.acl().revision(), true, entry.driveId(), editDriveId,
                backend.disk().diskName(), entry.owner(), entry.ownerName(), rules, inherited);
    }

    private static List<ShareRule> inheritedRules(SharedEntry entry, PlayerDisk disk, String folderId) {
        List<String> path = ShareAcl.pathTo(folderId, disk::parentOf);
        List<ShareRule> result = new ArrayList<>();
        for (String ancestor : path) {
            if (ancestor.equals(folderId)) {
                continue;
            }
            result.addAll(entry.acl().rules(ancestor));
        }
        return List.copyOf(result);
    }

    private static Binding bindingOf(ServerPlayer player, DiskId id, DiskBackend backend) {
        String cardKey = cc.sighs.informationera.server.RuleContainerKey.card(backend);
        if (cardKey != null && cardKey.startsWith(cc.sighs.informationera.server.RuleContainerKey.CARD_PREFIX)) {
            String cardId = cardKey.substring(cc.sighs.informationera.server.RuleContainerKey.CARD_PREFIX.length());
            return new Binding(SharedEntry.KIND_CARD, cardId, "card:" + cardId);
        }
        if (id.isCard()) {
            PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
            if (store == null) {
                return null;
            }
            DeviceSlots device = store.deviceOf(player.getUUID());
            if (device.cardCount() == 0) {
                return null;
            }
            UUID cardId = StorageCardItem.ensureDiskId(device.card());
            if (cardId == null) {
                return null;
            }
            return new Binding(SharedEntry.KIND_CARD, cardId.toString(), "card:" + cardId);
        }
        String wire = id.wire();
        String delegateDrive = backend.driveId();
        if (delegateDrive == null || !delegateDrive.equals(wire)) {
            return null;
        }
        return new Binding(SharedEntry.KIND_ITEM, wire, "drive:" + wire);
    }

    private record Binding(String kind, String bindingId, String storageKey) {
    }

    private static ItemKey iconOf(DiskBackend backend, ServerPlayer viewer) {
        try {
            ItemStack icon = backend.iconStack();
            return icon == null || icon.isEmpty() ? null
                    : ItemStacks.keyOf(icon, viewer.registryAccess());
        } catch (RuntimeException failure) {
            return null;
        }
    }

    // ---------------------------------------------------------------- 挂载

    /** 解析共享盘；所有者不能通过共享入口绕权，必须走自己的本地盘。 */
    public static SharedDiskBackend mount(ServerPlayer viewer, DiskId id) {
        if (viewer == null || !isSharedDriveId(id) || !LocatorAccess.installed(viewer)) {
            return null;
        }
        SharedEntry entry = entryByDriveId(id.wire());
        if (entry == null || entry.isOwner(viewer.getUUID())) {
            return null;
        }
        DiskBackend delegate = delegate(entry);
        if (delegate == null) {
            return null;
        }
        Set<String> teams = teamsOf(viewer);
        ShareAccess max = maxAccess(entry, delegate.disk(), viewer.getUUID(), teams);
        if (!max.canRead()) {
            return null;
        }
        return new SharedDiskBackend(viewer.getServer(), entry, delegate, viewer.getUUID(), teams,
                entry.diskName());
    }

    /** 接收者当前可挂载的全部共享盘；单条损坏只跳过自己。 */
    public static List<SharedDiskBackend> mounts(ServerPlayer viewer) {
        if (viewer == null || !LocatorAccess.installed(viewer)) {
            return List.of();
        }
        SharedDiskStore store = SharedDiskStore.get(viewer.getServer());
        if (store == null) {
            return List.of();
        }
        List<SharedDiskBackend> result = new ArrayList<>();
        for (SharedEntry entry : store.all()) {
            if (entry.isOwner(viewer.getUUID())) {
                continue;
            }
            try {
                SharedDiskBackend backend = mount(viewer, entry.sharedId());
                if (backend != null) {
                    result.add(backend);
                }
            } catch (RuntimeException failure) {
                // 单条坏共享不影响其它盘。
            }
        }
        result.sort(Comparator.comparing((SharedDiskBackend backend) -> backend.entry().ownerName())
                .thenComparing(backend -> backend.displayName())
                .thenComparing(backend -> backend.driveId()));
        return List.copyOf(result);
    }

    /** 某接收者在一条共享记录上的最高有效权限。 */
    public static ShareAccess accessOf(SharedEntry entry, ServerPlayer viewer) {
        if (entry == null || viewer == null || !LocatorAccess.installed(viewer)) {
            return ShareAccess.NONE;
        }
        if (entry.isOwner(viewer.getUUID())) {
            return ShareAccess.MANAGE;
        }
        DiskBackend delegate = delegate(entry);
        if (delegate == null) {
            return directRuleAccess(entry, viewer.getUUID(), teamsOf(viewer));
        }
        return maxAccess(entry, delegate.disk(), viewer.getUUID(), teamsOf(viewer));
    }

    /** 共享给我（含因所有者离线而暂时不可访问的条目）；用于窗口分组。 */
    public static List<SharedEntry> visibleEntries(ServerPlayer viewer) {
        if (viewer == null || !LocatorAccess.installed(viewer)) {
            return List.of();
        }
        SharedDiskStore store = SharedDiskStore.get(viewer.getServer());
        if (store == null) {
            return List.of();
        }
        Set<String> teams = teamsOf(viewer);
        List<SharedEntry> result = new ArrayList<>();
        for (SharedEntry entry : store.all()) {
            if (entry.isOwner(viewer.getUUID())) {
                continue;
            }
            DiskBackend delegate = delegate(entry);
            if (delegate == null) {
                // 无法解析真实库存时仍显示授权关系，但不伪装成空盘；仅当规则直接命中才列出。
                if (directRuleAccess(entry, viewer.getUUID(), teams).canRead()) {
                    result.add(entry);
                }
                continue;
            }
            if (maxAccess(entry, delegate.disk(), viewer.getUUID(), teams).canRead()) {
                result.add(entry);
            }
        }
        result.sort(Comparator.comparing(SharedEntry::ownerName)
                .thenComparing(SharedEntry::diskName)
                .thenComparing(SharedEntry::driveId));
        return List.copyOf(result);
    }

    public static boolean isAvailable(SharedEntry entry) {
        return delegate(entry) != null;
    }

    private static ShareAccess directRuleAccess(SharedEntry entry, UUID viewer, Set<String> teams) {
        ShareAccess result = ShareAccess.NONE;
        for (List<ShareRule> rules : entry.acl().folders().values()) {
            for (ShareRule rule : rules) {
                if (rule.matches(viewer, teams) && rule.access().rank() > result.rank()) {
                    result = rule.access();
                }
            }
        }
        return result;
    }

    private static ShareAccess maxAccess(SharedEntry entry, PlayerDisk disk, UUID viewer,
                                         Set<String> teams) {
        ShareAccess result = entry.acl().evaluateFolder(DiskFolder.ROOT_ID, disk::parentOf,
                viewer, teams);
        for (DiskFolder folder : disk.allFolders()) {
            if (DiskFolder.RECYCLE_ID.equals(folder.id()) || folder.isRecycleBin()) {
                continue;
            }
            ShareAccess access = entry.acl().evaluateFolder(folder.id(), disk::parentOf,
                    viewer, teams);
            if (access.rank() > result.rank()) {
                result = access;
            }
        }
        return result;
    }

    /** 解析真实后端；没有真实库存/离线能力时返回 null，不创建空盘。 */
    public static DiskBackend delegate(SharedEntry entry) {
        if (entry == null) {
            return null;
        }
        MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return null;
        }
        try {
            if (SharedEntry.KIND_CARD.equals(entry.bindingKind())) {
                UUID cardId = UUID.fromString(entry.bindingId());
                PlayerDiskStore store = PlayerDiskStore.get(server);
                if (store == null) {
                    return null;
                }
                PlayerDisk disk = store.diskOfCard(cardId,
                        entry.diskName().isBlank() ? "Information Disk" : entry.diskName());
                ItemStack icon = iconStack(entry, server);
                return new OfflineCardDiskBackend(server, store, cardId, disk,
                        disk.diskName(), icon);
            }
            UUID ownerId = entry.owner();
            ServerPlayer owner = server.getPlayerList().getPlayer(ownerId);
            DiskId diskId = DiskId.parse(entry.bindingId());
            if (diskId == null) {
                return null;
            }
            if (StorageGeneratorDisks.isGeneratorDisk(diskId)) {
                return null;
            }
            if (isCarriedTerminalDisk(diskId)) {
                return null;
            }
            if (owner == null) {
                PlayerDiskStore store = PlayerDiskStore.get(server);
                if (store == null || entry.providerData().isEmpty()) {
                    return null;
                }
                var offline = PlayerDiskService.offlineAccess(diskId, entry.providerData(),
                        server.registryAccess());
                if (offline == null) {
                    return null;
                }
                return OfflineItemDiskBackend.mount(server, store, entry, diskId,
                        offline.provider(), entry.providerData(), offline.handler());
            }
            DiskBackend backend = PlayerDiskService.resolveLocal(owner, diskId);
            if (backend == null || !entry.bindingId().equals(backend.driveId())) {
                return null;
            }
            // 实现了持久离线能力的 provider：把当前真实描述同步到共享记录。
            try {
                var persistent = PlayerDiskService.persistentProvider(owner, diskId);
                ItemStack stack = PlayerDiskService.carriedStack(owner, diskId);
                if (persistent != null && stack != null) {
                    entry.setProviderData(persistent.persist(stack));
                    SharedDiskStore store = SharedDiskStore.get(server);
                    if (store != null) {
                        store.setDirty();
                    }
                }
            } catch (RuntimeException | LinkageError ignored) {
                // 持久描述失败不影响在线访问。
            }
            return backend;
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    private static ItemStack iconStack(SharedEntry entry, MinecraftServer server) {
        ItemKey icon = entry.iconKey();
        if (icon == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = ItemStacks.stackOf(icon, 1L, server.registryAccess());
        return stack == null ? ItemStack.EMPTY : stack;
    }

    // ---------------------------------------------------------------- 保存 / 撤销

    /**
     * 保存某个文件夹的规则；乐观 revision 冲突时整份拒绝并返回当前 revision。
     *
     * <p>受托管理者只能编辑自己拥有 MANAGE 的文件夹，不能编辑根目录或所有者，也不能
     * 修改其它文件夹的规则。服务端只接受当前文件夹这一层，客户端提交的其它层被忽略。
     */
    public static SaveResult saveRules(ServerPlayer player, String driveOrKey, String nodeKey,
                                       int expectedRevision, List<ShareRule> rules) {
        Target target = target(player, driveOrKey, nodeKey);
        if (target == null) {
            return SaveResult.denied("informationera.msg.share_target_missing");
        }
        if (!target.editable()) {
            return SaveResult.denied("informationera.msg.share_manage_required");
        }
        if (expectedRevision != target.revision()) {
            return SaveResult.conflict(target.revision());
        }
        SharedDiskStore store = SharedDiskStore.get(player.getServer());
        if (store == null) {
            return SaveResult.denied("informationera.msg.no_disk");
        }
        ShareAcl draft = target.entry().acl().copy();
        draft.setRules(target.folderId(), rules == null ? List.of() : rules);
        int revision = store.replaceAcl(target.entry().entryId(), expectedRevision, draft);
        if (revision < 0) {
            return SaveResult.conflict(target.entry().acl().revision());
        }
        return SaveResult.ok(revision);
    }

    /** 停止共享某个文件夹；不修改父目录与所有者。 */
    public static SaveResult clearRules(ServerPlayer player, String driveOrKey, String nodeKey,
                                        int expectedRevision) {
        return saveRules(player, driveOrKey, nodeKey, expectedRevision, List.of());
    }

    /** 所有者停止整块盘的共享；受托管理者不能调用。 */
    public static boolean revokeAll(ServerPlayer player, String driveOrKey) {
        if (player == null || !LocatorAccess.installed(player)) {
            return false;
        }
        SharedEntry entry = entryByDriveId(driveOrKey);
        if (entry == null && driveOrKey != null) {
            try {
                UUID entryId = UUID.fromString(driveOrKey);
                SharedDiskStore store = SharedDiskStore.get(player.getServer());
                entry = store == null ? null : store.entry(entryId);
            } catch (IllegalArgumentException ignored) {
                // 不是条目 id，继续按磁盘绑定查找。
            }
        }
        if (entry == null) {
            DiskId id = DiskId.parse(PlayerDiskService.normalizeDriveId(driveOrKey));
            SharedEntry owned = id == null ? null : SharedDiskStore.get(player.getServer())
                    .findByBinding(player.getUUID(),
                            id.isCard() ? SharedEntry.KIND_CARD : SharedEntry.KIND_ITEM,
                            id.isCard() ? cardId(player) : id.wire());
            entry = owned;
        }
        if (entry == null || !entry.isOwner(player.getUUID())) {
            return false;
        }
        SharedDiskStore store = SharedDiskStore.get(player.getServer());
        return store != null && store.remove(entry.entryId());
    }

    private static String cardId(ServerPlayer player) {
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return "";
        }
        ItemStack card = store.deviceOf(player.getUUID()).card();
        UUID id = card.isEmpty() ? null : StorageCardItem.ensureDiskId(card);
        return id == null ? "" : id.toString();
    }

    // ---------------------------------------------------------------- 实体转手

    /**
     * 真实挂载时核对持有者。储存卡/物品磁盘换了持有者时清空旧 ACL，
     * 新持有者不会继承他人的共享管理，也不会保留旧接收者的访问。
     */
    public static void reconcileHolder(ServerPlayer holder, String kind, String bindingId) {
        if (holder == null || kind == null || bindingId == null) {
            return;
        }
        SharedDiskStore store = SharedDiskStore.get(holder.getServer());
        if (store == null) {
            return;
        }
        SharedEntry entry = store.findByBinding(holder.getUUID(), kind, bindingId);
        if (entry == null) {
            // 同一真实储存被另一个所有者持有：显式解绑旧所有者。
            for (SharedEntry candidate : store.all()) {
                if (candidate.bindingKind().equals(kind) && candidate.bindingId().equals(bindingId)
                        && !candidate.isOwner(holder.getUUID())) {
                    store.revokeOnTransfer(candidate.entryId(), holder.getUUID(),
                            holder.getGameProfile().getName());
                }
            }
            return;
        }
        entry.refreshOwnerName(holder.getGameProfile().getName());
        store.setDirty();
    }

    // ---------------------------------------------------------------- 工具

    private static String resolveFolder(PlayerDisk disk, String nodeId) {
        if (disk == null) {
            return null;
        }
        String raw = nodeId == null ? "" : nodeId;
        if (raw.isBlank() || DiskFolder.ROOT_ID.equals(raw) || DiskFolder.HOST_ID.equals(raw)) {
            return DiskFolder.ROOT_ID;
        }
        if (DiskFolder.RECYCLE_ID.equals(raw) || disk.isUnderRecycleBin(raw)) {
            return null;
        }
        if (disk.folder(raw) != null) {
            return raw;
        }
        if (disk.file(raw) != null) {
            String parent = disk.parentOf(raw);
            return parent == null || DiskFolder.RECYCLE_ID.equals(parent) ? null : parent;
        }
        return null;
    }

    public static List<String> pathOf(PlayerDisk disk, String folderId) {
        if (disk == null || folderId == null) {
            return List.of();
        }
        List<String> ids = ShareAcl.pathTo(folderId, disk::parentOf);
        List<String> names = new ArrayList<>();
        for (String id : ids) {
            if (DiskFolder.ROOT_ID.equals(id)) {
                continue;
            }
            DiskFolder folder = disk.folder(id);
            if (folder != null) {
                names.add(folder.name());
            }
        }
        return List.copyOf(names);
    }

    /** 列出所有已知主体（离线玩家 UUID + 在线玩家 + 原版队伍）。 */
    public static SubjectCatalog catalog(ServerPlayer viewer) {
        if (viewer == null || !LocatorAccess.installed(viewer)) {
            return new SubjectCatalog(List.of(), List.of());
        }
        return SubjectCatalog.build(viewer);
    }

    /** 已知玩家/队伍目录，供共享对象选择器使用。 */
    public record SubjectOption(String kind, String value, String displayName, boolean online) {
        public static final String PLAYER = "player";
        public static final String TEAM = "team";
    }

    public record SubjectCatalog(List<SubjectOption> players, List<SubjectOption> teams) {
        static SubjectCatalog build(ServerPlayer viewer) {
            LinkedHashSet<SubjectOption> players = new LinkedHashSet<>();
            MinecraftServer server = viewer == null ? null : viewer.getServer();
            if (server != null) {
                for (ServerPlayer online : server.getPlayerList().getPlayers()) {
                    players.add(new SubjectOption(SubjectOption.PLAYER,
                            online.getUUID().toString(), online.getGameProfile().getName(), true));
                }
                try {
                    java.nio.file.Path dir = server.getWorldPath(
                            net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR);
                    if (java.nio.file.Files.isDirectory(dir)) {
                        try (java.util.stream.Stream<java.nio.file.Path> files =
                                     java.nio.file.Files.list(dir)) {
                            files.map(path -> path.getFileName().toString())
                                    .filter(name -> name.endsWith(".dat"))
                                    .limit(256)
                                    .forEach(name -> {
                                        String raw = name.substring(0, name.length() - 4);
                                        try {
                                            UUID id = UUID.fromString(raw);
                                            if (players.stream().anyMatch(option ->
                                                    option.value().equals(id.toString()))) {
                                                return;
                                            }
                                            String display = server.getProfileCache() == null
                                                    ? raw : server.getProfileCache().get(id)
                                                    .map(profile -> profile.getName())
                                                    .orElse(raw);
                                            players.add(new SubjectOption(SubjectOption.PLAYER,
                                                    id.toString(), display, false));
                                        } catch (IllegalArgumentException ignored) {
                                            // 非 UUID 文件名不是玩家数据。
                                        }
                                    });
                        }
                    }
                } catch (RuntimeException | java.io.IOException failure) {
                    // 目录不可读时保留在线玩家列表，不阻断共享编辑。
                }
            }
            List<SubjectOption> teams = new ArrayList<>();
            if (server != null) {
                try {
                    for (PlayerTeam team : server.getScoreboard().getPlayerTeams()) {
                        teams.add(new SubjectOption(SubjectOption.TEAM, team.getName(),
                                team.getName(), false));
                    }
                } catch (RuntimeException failure) {
                    // 记分板不可用时没有队伍选项。
                }
            }
            teams.sort(Comparator.comparing(SubjectOption::displayName));
            List<SubjectOption> sortedPlayers = new ArrayList<>(players);
            sortedPlayers.sort(Comparator.comparing(SubjectOption::displayName,
                    String.CASE_INSENSITIVE_ORDER));
            return new SubjectCatalog(List.copyOf(sortedPlayers), List.copyOf(teams));
        }
    }
}
