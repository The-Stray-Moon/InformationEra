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
 *
 * <p>{@code withdrawTicket} 是服务端为「取出会清空多个别名的库存」签发的短时确认票据；
 * {@code withdrawAliasCount} 是受影响（会被移除或保留为 0）的别名引用数；
 * {@code withdrawRequestId} 是客户端预检请求的随机标识，用来把票据对应回发起它的窗口，
 * 避免状态包乱序时把旧票据弹到新的操作上。{@code backpacks} 是全部非储存卡磁盘的复合载荷；
 * 字段名保留旧协议名，内容已泛化为任意槽位型磁盘。{@code crossTicket}/{@code crossPlan}/
 * {@code crossRequestId} 是跨盘真实转移的预检票据、数量计划与请求关联标识。
 */
@NetworkPacket(modId = "informationera", id = "disk_state", side = Side.CLIENT, chunkThreshold = 24000)
public record DiskStatePacket(String payload, String device, String pathRules, String chipId,
                              boolean chipInitialized, String chipInitMode, boolean automaticRules,
                              boolean autoCreateFolders, int rulesRevision, boolean ok,
                              String messageKey, String messageArg,
                              String withdrawTicket, int withdrawAliasCount, String withdrawRequestId,
                              String backpacks, String crossTicket, String crossPlan,
                              String crossRequestId, String ruleContainers, String ruleContainer)
        implements INetworkPacket<DiskStatePacket> {

    public static DiskStatePacket of(String payload, String device, String pathRules, UUID chipId,
                                     boolean chipInitialized, String chipInitMode,
                                     boolean automaticRules, boolean autoCreateFolders,
                                     int rulesRevision, boolean ok, String messageKey, String messageArg) {
        return of(payload, device, pathRules, chipId, chipInitialized, chipInitMode, automaticRules,
                autoCreateFolders, rulesRevision, ok, messageKey, messageArg, "", 0, "", "");
    }

    public static DiskStatePacket of(String payload, String device, String pathRules, UUID chipId,
                                     boolean chipInitialized, String chipInitMode,
                                     boolean automaticRules, boolean autoCreateFolders,
                                     int rulesRevision, boolean ok, String messageKey, String messageArg,
                                     String withdrawTicket, int withdrawAliasCount,
                                     String withdrawRequestId) {
        return of(payload, device, pathRules, chipId, chipInitialized, chipInitMode, automaticRules,
                autoCreateFolders, rulesRevision, ok, messageKey, messageArg, withdrawTicket,
                withdrawAliasCount, withdrawRequestId, "");
    }

    public static DiskStatePacket of(String payload, String device, String pathRules, UUID chipId,
                                     boolean chipInitialized, String chipInitMode,
                                     boolean automaticRules, boolean autoCreateFolders,
                                     int rulesRevision, boolean ok, String messageKey, String messageArg,
                                     String withdrawTicket, int withdrawAliasCount,
                                     String withdrawRequestId, String backpacks) {
        return of(payload, device, pathRules, chipId, chipInitialized, chipInitMode, automaticRules,
                autoCreateFolders, rulesRevision, ok, messageKey, messageArg, withdrawTicket,
                withdrawAliasCount, withdrawRequestId, backpacks, "", "", "");
    }

    public static DiskStatePacket of(String payload, String device, String pathRules, UUID chipId,
                                     boolean chipInitialized, String chipInitMode,
                                     boolean automaticRules, boolean autoCreateFolders,
                                     int rulesRevision, boolean ok, String messageKey, String messageArg,
                                     String withdrawTicket, int withdrawAliasCount,
                                     String withdrawRequestId, String backpacks,
                                     String crossTicket, String crossPlan, String crossRequestId) {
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
                messageArg == null ? "" : messageArg,
                withdrawTicket == null ? "" : withdrawTicket,
                withdrawAliasCount,
                withdrawRequestId == null ? "" : withdrawRequestId,
                backpacks == null ? "" : backpacks,
                crossTicket == null ? "" : crossTicket,
                crossPlan == null ? "" : crossPlan,
                crossRequestId == null ? "" : crossRequestId,
                "", "");
    }

    public static DiskStatePacket of(String payload, String device, String pathRules, UUID chipId,
                                     boolean chipInitialized, String chipInitMode,
                                     boolean automaticRules, boolean autoCreateFolders,
                                     int rulesRevision, boolean ok, String messageKey, String messageArg,
                                     String withdrawTicket, int withdrawAliasCount,
                                     String withdrawRequestId, String backpacks,
                                     String crossTicket, String crossPlan, String crossRequestId,
                                     String ruleContainers, String ruleContainer) {
        DiskStatePacket base = of(payload, device, pathRules, chipId, chipInitialized, chipInitMode,
                automaticRules, autoCreateFolders, rulesRevision, ok, messageKey, messageArg,
                withdrawTicket, withdrawAliasCount, withdrawRequestId, backpacks,
                crossTicket, crossPlan, crossRequestId);
        return new DiskStatePacket(base.payload(), base.device(), base.pathRules(), base.chipId(),
                base.chipInitialized(), base.chipInitMode(), base.automaticRules(),
                base.autoCreateFolders(), base.rulesRevision(), base.ok(), base.messageKey(),
                base.messageArg(), base.withdrawTicket(), base.withdrawAliasCount(),
                base.withdrawRequestId(), base.backpacks(), base.crossTicket(), base.crossPlan(),
                base.crossRequestId(), ruleContainers == null ? "" : ruleContainers,
                ruleContainer == null ? "" : ruleContainer);
    }

    @Override
    public void handle(INetworkContext context) {
        DiskStateHandler.apply(this);
    }
}
