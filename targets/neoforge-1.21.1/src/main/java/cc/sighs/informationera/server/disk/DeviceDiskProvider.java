package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.DiskInfo;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.util.DeviceSlots;
import net.minecraft.server.level.ServerPlayer;

/**
 * 内置的「玩家设备磁盘」来源。储存卡使用它接入同一套注册表；
 * 第三方公开 API 只暴露物品磁盘，避免把设备插槽语义扩散出去。
 */
interface DeviceDiskProvider {

    /** 当前玩家设备里是否有这块盘；没有返回 null。 */
    DiskId identify(ServerPlayer player, PlayerDiskStore store, DeviceSlots device);

    /** 只读描述；失败时返回 null。 */
    DiskInfo describe(ServerPlayer player, PlayerDiskStore store, DeviceSlots device);

    /** 重新挂载当前仍然有效的磁盘；卡被拔走时返回 null。 */
    DiskBackend mount(ServerPlayer player, PlayerDiskStore store, DeviceSlots device);
}
