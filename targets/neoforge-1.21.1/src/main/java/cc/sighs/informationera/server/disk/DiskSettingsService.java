package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFile;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.server.share.SharedDiskBackend;
import cc.sighs.informationera.server.share.SharedDiskService;
import net.minecraft.server.level.ServerPlayer;

/**
 * 磁盘级设置的权威入口。
 *
 * <p>设置只按真实储存身份保存（卡 UUID / provider drive id）；共享盘使用真实后端，
 * 不按虚拟 shared drive、目录或客户端默认值索引。读写都必须能证明盘级管理权：
 * 本地盘的所有者，或共享盘根目录 ACL 的 MANAGE。
 */
public final class DiskSettingsService {

    private DiskSettingsService() {
    }

    /** 设置页所需状态；只有通过权限校验才会返回。 */
    public record State(String storageId, String displayName, String ownerName,
                        boolean keepZeroStock, int revision, int zeroFileCount, boolean editable) {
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

    /**
     * 保存设置；storageId 必须等于当前真实盘绑定，expectRevision 必须匹配。
     *
     * <p>换卡、换盘、权限撤销或客户端拿另一个盘/旧值提交都会失败，且不会写入。
     */
    public static Result save(ServerPlayer player, String driveOrKey, String storageId,
                              int expectedRevision, boolean keepZeroStock) {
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
        int revision = store.set(target.storageId, keepZeroStock, expectedRevision);
        if (revision < 0) {
            State current = state(target);
            return new Result(false, current, "informationera.msg.disk_settings_conflict");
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
        return new State(target.storageId, target.displayName, target.ownerName,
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
            return new Target(player.getServer(), delegate, storageId, mount.displayName(),
                    mount.entry().ownerName(), delegate.disk());
        }
        DiskBackend backend = PlayerDiskService.resolveLocal(player, id);
        if (backend == null) {
            return null;
        }
        String storageId = backend.settingsStorageId();
        if (storageId == null || storageId.isBlank()) {
            return null;
        }
        return new Target(player.getServer(), backend, storageId, backend.displayName(),
                "", backend.disk());
    }

    private record Target(net.minecraft.server.MinecraftServer server, DiskBackend backend,
                          String storageId, String displayName, String ownerName,
                          cc.sighs.informationera.disk.PlayerDisk disk) {
    }
}
