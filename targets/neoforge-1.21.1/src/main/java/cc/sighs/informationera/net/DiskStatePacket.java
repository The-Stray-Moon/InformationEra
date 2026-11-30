package cc.sighs.informationera.net;

import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.INetworkPacket;
import com.sighs.apricityui.network.api.NetworkPacket;
import com.sighs.apricityui.network.api.Side;

import java.util.UUID;

/**
 * 服务端 → 客户端：磁盘的权威状态。
 *
 * <p>{@code payload} 是 {@code DiskCodec} 编码后的行式文本（大磁盘经 {@link DiskPayload}
 * 压缩），客户端解码成只读镜像；{@code device} 是 {@code DeviceSlots} 编码后的插槽内容。
 *
 * <p>规则状态按当前已装芯片下发：{@code chipId} 为空表示没装芯片，{@code chipInitialized}
 * 为 false 表示需要先由玩家选择初始化方式。{@code pathRules} 是规则行文本，包含特殊规则与
 * 根兜底；{@code automaticRules}/{@code autoCreateFolders} 分别是自动整理与自动建目录开关。
 */
@NetworkPacket(modId = "informationera", id = "disk_state", side = Side.CLIENT, chunkThreshold = 24000)
public record DiskStatePacket(String payload, String device, String pathRules, String chipId,
                              boolean chipInitialized, String chipInitMode, boolean automaticRules,
                              boolean autoCreateFolders, int rulesRevision, boolean ok,
                              String messageKey, String messageArg)
        implements INetworkPacket<DiskStatePacket> {

    public static DiskStatePacket of(String payload, String device, String pathRules, UUID chipId,
                                     boolean chipInitialized, String chipInitMode,
                                     boolean automaticRules, boolean autoCreateFolders,
                                     int rulesRevision, boolean ok, String messageKey, String messageArg) {
        return new DiskStatePacket(payload == null ? "" : payload,
                device == null ? "" : device,
                pathRules == null ? "" : pathRules,
                chipId == null ? "" : chipId.toString(),
                chipInitialized,
                chipInitMode == null ? "" : chipInitMode,
                automaticRules,
                autoCreateFolders,
                rulesRevision,
                ok,
                messageKey == null ? "" : messageKey,
                messageArg == null ? "" : messageArg);
    }

    @Override
    public void handle(INetworkContext context) {
        DiskStateHandler.apply(this);
    }
}
