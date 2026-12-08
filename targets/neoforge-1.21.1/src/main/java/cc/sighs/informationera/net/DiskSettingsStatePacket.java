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
 * 带回去，换卡/换盘会使保存失败。所有者、来源与颜色同样只来自服务端解析结果，
 * {@code colorVariant} 为 -1 表示不是储存卡。
 */
@NetworkPacket(modId = "informationera", id = "disk_settings_state", side = Side.CLIENT)
public record DiskSettingsStatePacket(String requestId, String storageId, String displayName,
                                      String ownerName, String sourceKind, String sourceName,
                                      String sourceDetail, int colorVariant,
                                      boolean keepZeroStock, int revision, int zeroFileCount,
                                      boolean editable, boolean ok, String messageKey,
                                      String messageArg)
        implements INetworkPacket<DiskSettingsStatePacket> {

    public static DiskSettingsStatePacket of(String requestId, String storageId, String displayName,
                                              String ownerName, String sourceKind,
                                              String sourceName, String sourceDetail,
                                              int colorVariant, boolean keepZeroStock,
                                              int revision, int zeroFileCount, boolean editable,
                                              boolean ok, String messageKey, String messageArg) {
        return new DiskSettingsStatePacket(requestId == null ? "" : requestId,
                storageId == null ? "" : storageId, displayName == null ? "" : displayName,
                ownerName == null ? "" : ownerName, sourceKind == null ? "" : sourceKind,
                sourceName == null ? "" : sourceName, sourceDetail == null ? "" : sourceDetail,
                Math.max(-1, colorVariant), keepZeroStock, revision,
                Math.max(0, zeroFileCount), editable, ok,
                messageKey == null ? "" : messageKey, messageArg == null ? "" : messageArg);
    }

    /** 没有可展示状态时的错误回包；所有身份/来源字段为空。 */
    public static DiskSettingsStatePacket error(String requestId, String messageKey) {
        return of(requestId, "", "", "", "", "", "", -1, true, 0, 0, false, false,
                messageKey, "");
    }

    @Override
    public void handle(INetworkContext context) {
        DiskSettingsClient.apply(this);
    }
}
