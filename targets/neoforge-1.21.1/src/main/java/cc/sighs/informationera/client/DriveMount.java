package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;

/**
 * 客户端持有的一块非储存卡磁盘的只读镜像。
 *
 * @param id      稳定磁盘身份（{@code bp:<uuid>} 或 {@code namespace:path}）
 * @param iconKey 磁盘图标的物品标识（含组件）；用于按本地语言重算显示名
 * @param name    服务端下发的显示名
 * @param disk      只读镜像；数量来自服务端同步
 * @param ownerId   共享盘所有者 UUID；本地盘为空
 * @param ownerName 共享盘所有者显示名；本地盘为空
 * @param shared    是否共享盘
 * @param storageKey 服务端派生的稳定去重键（不是原始储存 UUID）；用于避免同一份库存
 *                   以不同 drive id 出现时被重复统计，无法证明身份时为空
 */
public record DriveMount(String id, ItemKey iconKey, String name, PlayerDisk disk,
                         String ownerId, String ownerName, boolean shared, String storageKey) {

    public DriveMount {
        ownerId = ownerId == null ? "" : ownerId;
        ownerName = ownerName == null ? "" : ownerName;
        storageKey = storageKey == null ? "" : storageKey;
    }

    public DriveMount(String id, ItemKey iconKey, String name, PlayerDisk disk) {
        this(id, iconKey, name, disk, "", "", false, "");
    }

    public DriveMount(String id, ItemKey iconKey, String name, PlayerDisk disk,
                      String ownerId, String ownerName, boolean shared) {
        this(id, iconKey, name, disk, ownerId, ownerName, shared, "");
    }
}
