package cc.sighs.informationera.net;

import cc.sighs.informationera.client.GeneratorPanelClient;
import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.INetworkPacket;
import com.sighs.apricityui.network.api.NetworkPacket;
import com.sighs.apricityui.network.api.Side;

/**
 * 服务端 → 客户端：储存发生器面板的权威状态。
 *
 * <p>{@code payload} 是行式文本；空字符串表示没有可展示的状态（不是所有者、方块已消失或
 * 请求非法）。客户端不根据本地推测补全任何字段。
 */
@NetworkPacket(modId = "informationera", id = "generator_state", side = Side.CLIENT)
public record GeneratorStatePacket(String requestId, boolean ok, String messageKey,
                                   String messageArg, String payload)
        implements INetworkPacket<GeneratorStatePacket> {

    public static GeneratorStatePacket of(String requestId, boolean ok, String messageKey,
                                          String messageArg, String payload) {
        return new GeneratorStatePacket(requestId == null ? "" : requestId, ok,
                messageKey == null ? "" : messageKey, messageArg == null ? "" : messageArg,
                payload == null ? "" : payload);
    }

    @Override
    public void handle(INetworkContext context) {
        GeneratorPanelClient.apply(this);
    }
}
