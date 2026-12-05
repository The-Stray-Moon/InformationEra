package cc.sighs.informationera.net;

import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.INetworkPacket;
import com.sighs.apricityui.network.api.NetworkPacket;
import com.sighs.apricityui.network.api.Side;

import java.util.List;

/** 客户端 → 服务端：打开面板或保存附加区块选择。 */
@NetworkPacket(modId = "informationera", id = "generator_request", side = Side.SERVER)
public record GeneratorRequestPacket(int kind, List<String> args)
        implements INetworkPacket<GeneratorRequestPacket> {

    public GeneratorRequestPacket(int kind, String... args) {
        this(kind, List.of(args));
    }

    @Override
    public void handle(INetworkContext context) {
        GeneratorRequestDispatcher.handle(this, context);
    }
}
