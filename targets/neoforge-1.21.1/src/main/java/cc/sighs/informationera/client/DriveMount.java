package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;

/**
 * 客户端持有的一块已挂载磁盘。
 *
 * @param id      稳定身份：储存卡为 {@code card}，背包为 {@code bp:<uuid>}
 * @param iconKey 背包磁盘的物品图标（含组件）；储存卡磁盘为 null，沿用原磁盘图标
 * @param name    服务端下发的显示名（背包自定义名可能带英文默认名，客户端会按本地语言重算）
 * @param disk    只读镜像；数量来自服务端同步
 * @param backpack 是否由精妙背包提供
 */
public record DriveMount(String id, ItemKey iconKey, String name, PlayerDisk disk, boolean backpack) {

    public boolean card() {
        return !backpack;
    }
}
