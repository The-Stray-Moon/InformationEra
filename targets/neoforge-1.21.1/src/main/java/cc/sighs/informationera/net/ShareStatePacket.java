package cc.sighs.informationera.net;

import cc.sighs.informationera.client.ShareClient;
import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.INetworkPacket;
import com.sighs.apricityui.network.api.NetworkPacket;
import com.sighs.apricityui.network.api.Side;

/**
 * 服务端 → 客户端：共享窗口的权威状态。
 *
 * <p>{@code payload} 是 {@link ShareCodec} 的文本协议（必要时压缩）。解码失败时客户端
 * 保留上一份有效快照，不把空状态覆盖到界面上。
 */
@NetworkPacket(modId = "informationera", id = "share_state", side = Side.CLIENT,
        chunkThreshold = 24000)
public record ShareStatePacket(String payload, boolean ok, String messageKey, String messageArg,
                               int revision) implements INetworkPacket<ShareStatePacket> {

    public static ShareStatePacket of(String payload, boolean ok, String messageKey,
                                      String messageArg, int revision) {
        return new ShareStatePacket(payload == null ? "" : payload, ok,
                messageKey == null ? "" : messageKey, messageArg == null ? "" : messageArg,
                revision);
    }

    @Override
    public void handle(INetworkContext context) {
        ShareClient.apply(this);
    }
}
