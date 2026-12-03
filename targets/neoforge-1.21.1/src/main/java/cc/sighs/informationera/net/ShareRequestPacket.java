package cc.sighs.informationera.net;

import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.INetworkPacket;
import com.sighs.apricityui.network.api.NetworkPacket;
import com.sighs.apricityui.network.api.Side;

import java.util.List;

/** 客户端 → 服务端：一次共享窗口请求。 */
@NetworkPacket(modId = "informationera", id = "share_request", side = Side.SERVER)
public record ShareRequestPacket(int kind, List<String> args)
        implements INetworkPacket<ShareRequestPacket> {

    public ShareRequestPacket(int kind) {
        this(kind, List.of());
    }

    public ShareRequestPacket(int kind, String... args) {
        this(kind, List.of(args));
    }

    @Override
    public void handle(INetworkContext context) {
        ShareRequestDispatcher.handle(this, context);
    }
}
