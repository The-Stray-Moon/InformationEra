package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFile;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.DiskNameRules;
import cc.sighs.informationera.item.ItemColorVariants;
import cc.sighs.informationera.server.share.SharedDiskBackend;
import cc.sighs.informationera.server.share.SharedDiskService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.UUID;

/**
 * 磁盘级设置的权威入口。
 *
 * <p>设置只按真实储存身份保存（卡 UUID / provider drive id）；共享盘使用真实后端，
 * 不按虚拟 shared drive、目录或客户端默认值索引。读写都必须能证明盘级管理权：
 * 本地盘的所有者，或共享盘根目录 ACL 的 MANAGE。
 *
 * <p>所有者、来源与颜色都在服务端从真实磁盘/卡栈重新解析；客户端只提交名称与开关，
 * 不能伪造所有者或来源。改名沿用各后端自己的持久化路径，重新挂载后保留。
 */
public final class DiskSettingsService {

    public static final String SOURCE_CARD = "informationera.disk_settings.source.card";
    public static final String SOURCE_GENERATOR = "informationera.disk_settings.source.generator";
    public static final String SOURCE_TERMINAL = "informationera.disk_settings.source.terminal";
    public static final String SOURCE_LOCAL = "informationera.disk_settings.source.local";
    public static final String SOURCE_SHARED = "informationera.disk_settings.source.shared";

    private DiskSettingsService() {
    }

    /** 设置页所需状态；只有通过权限校验才会返回。 */
    public record State(String storageId, String displayName, String ownerName,
                        String sourceKind, String sourceName, String sourceDetail,
                        int colorVariant, boolean keepZeroStock, int revision,
                        int zeroFileCount, boolean editable) {
    }

    public record Result(boolean ok, State state, String errorKey) {
        static Result denied(String key) {
            return new Result(false, null, key);
        }
    }

    public static State get(ServerPlayer player, String driveOrKey) {
        Target target = resolve(player, driveOrKey, true);
        return target == null ? null : state(target);
    }

    public static Result save(ServerPlayer player, String driveOrKey, String storageId,
                              int expectedRevision, boolean keepZeroStock) {
        return save(player, driveOrKey, storageId, expectedRevision, keepZeroStock, null);
    }

    /**
     * 保存设置；storageId 必须等于当前真实盘绑定，expectRevision 必须匹配。
     *
     * <p>{@code newName} 为 null 表示不改名；空串/过长/非法字符会被拒绝。名称与服务端
     * 当前显示名相同（去空白后）时视为未改名，避免只切换 0 库存开关也要经过一次重命名。
     *
     * <p>换卡、换盘、权限撤销或客户端拿另一个盘/旧值提交都会失败，且不会写入。
     */
    public static Result save(ServerPlayer player, String driveOrKey, String storageId,
                              int expectedRevision, boolean keepZeroStock, String newName) {
        Target target = resolve(player, driveOrKey, true);
        if (target == null) {
            return Result.denied("informationera.msg.disk_settings_denied");
        }
        if (target.storageId == null || target.storageId.isBlank()) {
            return Result.denied("informationera.msg.disk_settings_unknown");
        }
        if (expectedRevision < 0 || storageId == null || !storageId.equals(target.storageId)) {
            return Result.denied("informationera.msg.disk_settings_stale");
        }
        DiskSettingsStore store = DiskSettingsStore.get(player.getServer());
        if (store == null) {
            return Result.denied("informationera.msg.disk_settings_unknown");
        }

        String cleanName = DiskNameRules.normalize(newName);
        boolean renameRequested = newName != null
                && !cleanName.equals(target.backend.displayName());
        if (newName != null) {
            if (cleanName.isEmpty()) {
                return new Result(false, state(target), DiskNameRules.ERROR_EMPTY);
            }
            if (renameRequested) {
                String invalid = DiskNameRules.validateNormalized(cleanName);
                if (!invalid.isEmpty()) {
                    return new Result(false, state(target), invalid);
                }
            }
        }

        DiskSettingsStore.Value current = store.value(target.storageId);
        if (current.revision() != expectedRevision) {
            return new Result(false, state(target), "informationera.msg.disk_settings_conflict");
        }
        if (renameRequested) {
            boolean renamed;
            try {
                renamed = target.renameBackend.rename(cleanName);
            } catch (RuntimeException | LinkageError failure) {
                renamed = false;
            }
            if (!renamed) {
                return new Result(false, state(target), DiskNameRules.ERROR_REJECTED);
            }
        }

        int revision = store.set(target.storageId, keepZeroStock, expectedRevision);
        if (revision < 0) {
            return new Result(false, state(target), "informationera.msg.disk_settings_conflict");
        }
        return new Result(true, state(target), "");
    }

    private static State state(Target target) {
        DiskSettingsStore store = DiskSettingsStore.get(target.server);
        DiskSettingsStore.Value value = store == null
                ? new DiskSettingsStore.Value(true, 0) : store.value(target.storageId);
        int zeroFiles = 0;
        for (DiskFile file : target.disk.files().values()) {
            if (target.disk.quantityOf(file.key()) <= 0L) {
                zeroFiles++;
            }
        }
        return new State(target.storageId, target.backend.displayName(), target.ownerName,
                target.sourceKind, target.sourceName, target.sourceDetail, target.colorVariant,
                value.keepZeroStock(), value.revision(), zeroFiles, true);
    }

    private static Target resolve(ServerPlayer player, String driveOrKey, boolean needManage) {
        if (player == null || player.getServer() == null) {
            return null;
        }
        String raw = PlayerDiskService.normalizeDriveId(driveOrKey);
        DiskId id = DiskId.parse(raw);
        if (id == null) {
            return null;
        }
        if (SharedDiskService.isSharedDriveId(id)) {
            SharedDiskBackend mount = SharedDiskService.mount(player, id);
            if (mount == null) {
                return null;
            }
            if (needManage && !mount.accessLevel(DiskFolder.ROOT_ID).canManage()) {
                // 目录级 MANAGE 不够；必须有盘根管理权。
                return null;
            }
            DiskBackend delegate = mount.delegate();
            String storageId = delegate.settingsStorageId();
            if (storageId == null || storageId.isBlank()) {
                return null;
            }
            String owner = ownerLabel(player.getServer(), mount.entry().owner(),
                    mount.entry().ownerName());
            return new Target(player.getServer(), delegate, mount, storageId, owner,
                    SOURCE_SHARED, mount.displayName(), mount.entry().bindingId(), -1,
                    delegate.disk());
        }
        DiskBackend backend = PlayerDiskService.resolveLocal(player, id);
        if (backend == null) {
            return null;
        }
        String storageId = backend.settingsStorageId();
        if (storageId == null || storageId.isBlank()) {
            return null;
        }
        return localTarget(player, backend, storageId);
    }

    /**
     * 本地盘的来源/所有者全部从真实后端重新解析；任何一步读不到都退回“本地磁盘”，
     * 绝不显示成“未知”，也不因此拒绝原本可用的设置。
     */
    private static Target localTarget(ServerPlayer player, DiskBackend backend, String storageId) {
        MinecraftServer server = player.getServer();
        DiskId id = backend.id();
        if (StorageGeneratorDisks.isGeneratorDisk(id)) {
            StorageGeneratorDisks.SourceInfo source;
            try {
                source = StorageGeneratorDisks.sourceInfo(player, id);
            } catch (RuntimeException | LinkageError failure) {
                source = null;
            }
            if (source != null) {
                return new Target(server, backend, backend, storageId,
                        ownerLabel(server, source.owner(), ""), SOURCE_GENERATOR,
                        source.name(), source.detail(), -1, backend.disk());
            }
        }
        if (CarriedTerminalDisks.isTerminalDisk(id)) {
            CarriedTerminalDisks.SourceInfo source;
            try {
                source = CarriedTerminalDisks.sourceInfo(player, id);
            } catch (RuntimeException | LinkageError failure) {
                source = null;
            }
            if (source != null) {
                return new Target(server, backend, backend, storageId,
                        ownerLabel(server, player.getUUID(), ""), SOURCE_TERMINAL,
                        source.name(), source.detail(), -1, backend.disk());
            }
        }
        if (backend instanceof CardDiskBackend) {
            ItemStack icon = backend.iconStack();
            int colorVariant = ItemColorVariants.variantOf(icon);
            String cardName = icon.isEmpty()
                    ? backend.displayName() : icon.getHoverName().getString();
            String uuid = storageId.startsWith("card:")
                    ? storageId.substring("card:".length()) : storageId;
            DiskSettingsStore store = DiskSettingsStore.get(server);
            UUID owner = parseUuid(store == null ? "" : store.owner(storageId));
            if (owner == null) {
                owner = player.getUUID();
            }
            return new Target(server, backend, backend, storageId,
                    ownerLabel(server, owner, ""), SOURCE_CARD, cardName,
                    shorten(uuid), colorVariant, backend.disk());
        }
        ItemStack icon = backend.iconStack();
        String localName = icon.isEmpty()
                ? backend.displayName() : icon.getHoverName().getString();
        return new Target(server, backend, backend, storageId,
                ownerLabel(server, player.getUUID(), ""), SOURCE_LOCAL,
                localName, storageId, -1, backend.disk());
    }

    /**
     * 在线玩家优先，其次服务端玩家档案缓存，最后退回 UUID；不接受客户端提供名字。
     */
    private static String ownerLabel(MinecraftServer server, UUID owner, String fallback) {
        if (server != null && owner != null) {
            ServerPlayer online = server.getPlayerList().getPlayer(owner);
            if (online != null) {
                return online.getGameProfile().getName();
            }
            try {
                var cache = server.getProfileCache();
                if (cache != null) {
                    var profile = cache.get(owner);
                    if (profile.isPresent()) {
                        return profile.get().getName();
                    }
                }
            } catch (RuntimeException | LinkageError failure) {
                // 档案缓存不可用时退回 UUID。
            }
            return owner.toString();
        }
        return fallback == null ? "" : fallback;
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String shorten(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= 8 ? value : value.substring(0, 8);
    }

    private record Target(MinecraftServer server, DiskBackend backend, DiskBackend renameBackend,
                          String storageId, String ownerName,
                          String sourceKind, String sourceName, String sourceDetail,
                          int colorVariant, cc.sighs.informationera.disk.PlayerDisk disk) {
    }
}
