package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;

/**
 * 客户端持有的一块非储存卡磁盘的只读镜像。
 *
 * @param id      稳定磁盘身份（{@code bp:<uuid>} 或 {@code namespace:path}）
 * @param iconKey 磁盘图标的物品标识（含组件）；用于按本地语言重算显示名
 * @param name    服务端下发的显示名
 * @param disk    只读镜像；数量来自服务端同步
 */
public record DriveMount(String id, ItemKey iconKey, String name, PlayerDisk disk) {
}
