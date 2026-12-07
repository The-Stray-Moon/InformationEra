package cc.sighs.informationera.net;

import cc.sighs.informationera.server.workbench.WorkbenchService;
import com.mojang.logging.LogUtils;
import com.sighs.apricityui.network.api.INetworkContext;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import java.util.List;

/** 工作台请求的服务端分发；参数只做解析，所有状态由 {@link WorkbenchService} 重新读取。 */
public final class WorkbenchRequestDispatcher {

    private static final Logger LOGGER = LogUtils.getLogger();

    private WorkbenchRequestDispatcher() {
    }

    public static void handle(WorkbenchRequestPacket packet, INetworkContext context) {
        ServerPlayer player = context.sender();
        if (player == null || packet == null) {
            return;
        }
        List<String> args = packet.args() == null ? List.of() : packet.args();
        String requestId = arg(args, 0, "");
        int containerId = parseInt(arg(args, 1, "-1"), -1);
        String requestedDrive = arg(args, 2, "");
        try {
            switch (packet.kind()) {
                case WorkbenchRequestType.OPEN -> WorkbenchService.open(player, requestId);
                case WorkbenchRequestType.STATUS ->
                        WorkbenchService.status(player, requestId, containerId, requestedDrive,
                                parseBoolean(arg(args, 4, "0")), arg(args, 5, "inventory"));
                case WorkbenchRequestType.CRAFT ->
                        WorkbenchService.craft(player, requestId, containerId, requestedDrive,
                                parseLong(arg(args, 3, "0"), 0L),
                                parseBoolean(arg(args, 4, "0")), arg(args, 5, "inventory"));
                default -> {
                    // 未知类型不改变任何状态。
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            // 坏配方/坏磁盘/意外异常不能把连接或界面一起带走；把失败回给当前界面，
            // 已完成的服务端状态仍按既有规则保留。
            LOGGER.warn("Workbench request {} (kind {}) failed for {}",
                    requestId, packet.kind(), player.getUUID(), failure);
            WorkbenchService.internalError(player, requestId, packet.kind(), containerId);
        }
    }

    private static String arg(List<String> args, int index, String fallback) {
        return index >= 0 && index < args.size() && args.get(index) != null
                ? args.get(index) : fallback;
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static boolean parseBoolean(String value) {
        return "1".equals(value) || "true".equalsIgnoreCase(value);
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
