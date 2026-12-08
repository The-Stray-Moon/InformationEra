package cc.sighs.informationera.net;

import cc.sighs.informationera.server.disk.DiskSettingsService;
import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.NetworkManager;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/** 磁盘设置的服务端分发。 */
public final class DiskSettingsRequestDispatcher {

    private DiskSettingsRequestDispatcher() {
    }

    public static void handle(DiskSettingsRequestPacket packet, INetworkContext context) {
        ServerPlayer player = context.sender();
        if (player == null) {
            return;
        }
        List<String> args = packet.args() == null ? List.of() : packet.args();
        String requestId = arg(args, 1, "");
        String drive = arg(args, 0, "");
        try {
            if (packet.kind() == DiskSettingsRequestType.GET) {
                DiskSettingsService.State state = DiskSettingsService.get(player, drive);
                if (state == null) {
                    replyError(player, requestId, "informationera.msg.disk_settings_denied");
                    return;
                }
                reply(player, requestId, state, true, "", "");
                return;
            }
            if (packet.kind() == DiskSettingsRequestType.SAVE) {
                String storageId = arg(args, 2, "");
                int revision = parseInt(arg(args, 3, "-1"), -1);
                boolean keepZero = "1".equals(arg(args, 4, ""));
                // 旧客户端没有名称参数时按“不改名”处理；新客户端总是显式发送。
                String name = args.size() > 5 ? arg(args, 5, "") : null;
                DiskSettingsService.Result result = DiskSettingsService.save(player, drive,
                        storageId, revision, keepZero, name);
                if (result.state() != null) {
                    reply(player, requestId, result.state(), result.ok(), result.errorKey(), "");
                } else {
                    replyError(player, requestId, result.errorKey());
                }
                if (result.ok()) {
                    // 卡上名字副本、设备槽与资源管理器镜像一起回同步；改名后 tooltip 立即更新。
                    DiskRequestDispatcher.pushState(player);
                }
                return;
            }
            replyError(player, requestId, "informationera.msg.unknown_request");
        } catch (RuntimeException failure) {
            replyError(player, requestId, "informationera.msg.internal_error");
        }
    }

    private static void replyError(ServerPlayer player, String requestId, String key) {
        NetworkManager.sendToPlayer(DiskSettingsStatePacket.error(requestId, key), player);
    }

    private static void reply(ServerPlayer player, String requestId,
                              DiskSettingsService.State state, boolean ok,
                              String messageKey, String messageArg) {
        NetworkManager.sendToPlayer(DiskSettingsStatePacket.of(requestId, state.storageId(),
                state.displayName(), state.ownerName(), state.sourceKind(), state.sourceName(),
                state.sourceDetail(), state.colorVariant(), state.keepZeroStock(),
                state.revision(), state.zeroFileCount(), state.editable(), ok, messageKey,
                messageArg), player);
    }

    private static String arg(List<String> args, int index, String fallback) {
        return index >= 0 && index < args.size() && args.get(index) != null
                ? args.get(index) : fallback;
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }
}
