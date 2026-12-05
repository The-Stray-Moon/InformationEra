package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.item.ModItems;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.util.DeviceSlots;
import net.minecraft.server.level.ServerPlayer;

/** 服务器权威的定位锚能力检查：只看当前设备第三行的真实安装项。 */
public final class LocatorAccess {

    private LocatorAccess() {
    }

    public static boolean installed(ServerPlayer player) {
        if (player == null) {
            return false;
        }
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return false;
        }
        DeviceSlots device = store.deviceOf(player.getUUID());
        return device != null && device.locatorAnchor().is(ModItems.LOCATOR_ANCHOR.get());
    }
}
