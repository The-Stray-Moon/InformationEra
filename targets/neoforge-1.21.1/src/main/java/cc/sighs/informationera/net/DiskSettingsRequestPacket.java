package cc.sighs.informationera.net;

import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.INetworkPacket;
import com.sighs.apricityui.network.api.NetworkPacket;
import com.sighs.apricityui.network.api.Side;

import java.util.List;

/** 客户端 → 服务端：读取或保存单盘设置。 */
@NetworkPacket(modId = "informationera", id = "disk_settings_request", side = Side.SERVER)
public record DiskSettingsRequestPacket(int kind, List<String> args)
        implements INetworkPacket<DiskSettingsRequestPacket> {

    public DiskSettingsRequestPacket(int kind, String... args) {
        this(kind, List.of(args));
    }

    @Override
    public void handle(INetworkContext context) {
        DiskSettingsRequestDispatcher.handle(this, context);
    }
}
