package cc.sighs.informationera.net;

import cc.sighs.informationera.client.DiskSettingsClient;
import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.INetworkPacket;
import com.sighs.apricityui.network.api.NetworkPacket;
import com.sighs.apricityui.network.api.Side;

/**
 * 服务端 → 客户端：选中的真实磁盘设置状态。
 *
 * <p>{@code storageId} 是服务端按卡 UUID/provider 稳定身份生成的绑定键；保存时必须原样
 * 带回去，换卡/换盘会使保存失败。
 */
@NetworkPacket(modId = "informationera", id = "disk_settings_state", side = Side.CLIENT)
public record DiskSettingsStatePacket(String requestId, String storageId, String displayName,
                                      String ownerName, boolean keepZeroStock, int revision,
                                      int zeroFileCount, boolean editable, boolean ok,
                                      String messageKey, String messageArg)
        implements INetworkPacket<DiskSettingsStatePacket> {

    public static DiskSettingsStatePacket of(String requestId, String storageId, String displayName,
                                              String ownerName, boolean keepZeroStock, int revision,
                                              int zeroFileCount, boolean editable, boolean ok,
                                              String messageKey, String messageArg) {
        return new DiskSettingsStatePacket(requestId == null ? "" : requestId,
                storageId == null ? "" : storageId, displayName == null ? "" : displayName,
                ownerName == null ? "" : ownerName, keepZeroStock, revision,
                Math.max(0, zeroFileCount), editable, ok,
                messageKey == null ? "" : messageKey, messageArg == null ? "" : messageArg);
    }

    @Override
    public void handle(INetworkContext context) {
        DiskSettingsClient.apply(this);
    }
}
