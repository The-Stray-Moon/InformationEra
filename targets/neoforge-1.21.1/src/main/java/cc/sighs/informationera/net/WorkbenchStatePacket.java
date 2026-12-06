package cc.sighs.informationera.net;

import cc.sighs.informationera.client.WorkbenchClient;
import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.INetworkPacket;
import com.sighs.apricityui.network.api.NetworkPacket;
import com.sighs.apricityui.network.api.Side;

/**
 * 服务端 → 客户端：工作台的权威状态。
 *
 * <p>{@code kind} 回显请求类型，客户端据此把回包交给对应请求（打开失败、状态刷新或
 * 合成结果）。{@code containerId} 是服务端实际使用的菜单 id；客户端只接受与当前
 * 菜单一致的回复。{@code maxBatches} 是服务端按真实磁盘与当前配方算出的上限，
 * {@code crafted} 是本次真实完成的批次数。
 */
@NetworkPacket(modId = "informationera", id = "workbench_state", side = Side.CLIENT)
public record WorkbenchStatePacket(String requestId, int kind, int containerId, boolean ok,
                                   String messageKey, String messageArg, String diskName,
                                   String diskDrive, String disks, long maxBatches,
                                   long crafted)
        implements INetworkPacket<WorkbenchStatePacket> {

    public static WorkbenchStatePacket of(String requestId, int kind, int containerId, boolean ok,
                                          String messageKey, String messageArg, String diskName,
                                          String diskDrive, String disks, long maxBatches,
                                          long crafted) {
        return new WorkbenchStatePacket(requestId == null ? "" : requestId, kind, containerId, ok,
                messageKey == null ? "" : messageKey, messageArg == null ? "" : messageArg,
                diskName == null ? "" : diskName, diskDrive == null ? "" : diskDrive,
                disks == null ? "" : disks, Math.max(0L, maxBatches), Math.max(0L, crafted));
    }

    @Override
    public void handle(INetworkContext context) {
        WorkbenchClient.apply(this);
    }
}
