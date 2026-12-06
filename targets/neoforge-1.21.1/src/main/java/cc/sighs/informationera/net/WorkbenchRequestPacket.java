package cc.sighs.informationera.net;

import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.INetworkPacket;
import com.sighs.apricityui.network.api.NetworkPacket;
import com.sighs.apricityui.network.api.Side;

import java.util.List;

/**
 * 客户端 → 服务端：打开工作台、查询当前最大批次或提交批量合成。
 *
 * <p>客户端只发送请求标识、自己看到的容器 id 与期望批次数。配方、结果、真实磁盘数量、
 * 物品栏空间和会话都由服务端重新校验；批次数只是意图，不是授权。
 */
@NetworkPacket(modId = "informationera", id = "workbench_request", side = Side.SERVER)
public record WorkbenchRequestPacket(int kind, List<String> args)
        implements INetworkPacket<WorkbenchRequestPacket> {

    public WorkbenchRequestPacket(int kind, String... args) {
        this(kind, List.of(args));
    }

    @Override
    public void handle(INetworkContext context) {
        WorkbenchRequestDispatcher.handle(this, context);
    }
}
