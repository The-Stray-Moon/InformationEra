package cc.sighs.informationera.net;

import cc.sighs.informationera.server.disk.GeneratorChunkPlan;
import cc.sighs.informationera.server.disk.LocatorAccess;
import cc.sighs.informationera.server.disk.StorageGeneratorPanel;
import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.NetworkManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 发生器面板的服务端分发。
 *
 * <p>请求里的 owner/状态从不被信任：只使用 generatorId + 维度 + 方块位置定位索引记录，
 * 然后由 {@link StorageGeneratorPanel} 重新校验所有者、方块实体、运行态与 revision。
 */
public final class GeneratorRequestDispatcher {

    /** 允许解析的原始区块参数上限；超过后整包拒绝，避免构造超大集合。 */
    private static final int MAX_RAW_CHUNKS = 256;

    private GeneratorRequestDispatcher() {
    }

    public static void handle(GeneratorRequestPacket packet, INetworkContext context) {
        ServerPlayer player = context.sender();
        if (player == null) {
            return;
        }
        if (!LocatorAccess.installed(player)) {
            reply(player, arg(packet.args(), 0, ""), false,
                    "informationera.generator.msg.locator_required", "", null);
            return;
        }
        List<String> args = packet.args() == null ? List.of() : packet.args();
        String requestId = arg(args, 0, "");
        try {
            UUID generatorId = parseUuid(arg(args, 1, ""));
            String dimension = arg(args, 2, "");
            BlockPos pos = parsePos(args);
            if (pos == null || dimension.isEmpty()) {
                reply(player, requestId, false, "informationera.generator.msg.gone", "", null);
                return;
            }
            if (packet.kind() == GeneratorRequestType.OPEN) {
                StorageGeneratorPanel.Result result = generatorId == null
                        ? StorageGeneratorPanel.statusAt(player, dimension, pos)
                        : StorageGeneratorPanel.status(player, generatorId, dimension, pos);
                reply(player, requestId, result.ok(), result.messageKey(), "",
                        result.status());
                return;
            }
            if (packet.kind() == GeneratorRequestType.SAVE) {
                if (generatorId == null) {
                    reply(player, requestId, false, "informationera.generator.msg.gone", "", null);
                    return;
                }
                int revision = parseInt(arg(args, 6, "-1"), -1);
                Set<Long> chunks = parseChunks(args);
                if (chunks == null) {
                    reply(player, requestId, false,
                            "informationera.generator.msg.too_many", "", null);
                    return;
                }
                StorageGeneratorPanel.Result result = StorageGeneratorPanel.save(
                        player, generatorId, dimension, pos, revision, chunks);
                reply(player, requestId, result.ok(), result.messageKey(), "",
                        result.status());
                return;
            }
            reply(player, requestId, false, "informationera.msg.unknown_request", "", null);
        } catch (RuntimeException failure) {
            reply(player, requestId, false, "informationera.msg.internal_error", "", null);
        }
    }

    private static void reply(ServerPlayer player, String requestId, boolean ok,
                              String messageKey, String messageArg,
                              StorageGeneratorPanel.Status status) {
        NetworkManager.sendToPlayer(GeneratorStatePacket.of(requestId, ok, messageKey,
                messageArg, GeneratorPanelState.encode(status)), player);
    }

    /** @return null 表示原始参数过多；空集合表示没有附加区块。 */
    private static Set<Long> parseChunks(List<String> args) {
        if (args.size() <= 7) {
            return Set.of();
        }
        if (args.size() - 7 > MAX_RAW_CHUNKS) {
            return null;
        }
        LinkedHashSet<Long> result = new LinkedHashSet<>();
        for (int i = 7; i < args.size(); i++) {
            String raw = args.get(i);
            if (raw == null || raw.isEmpty()) {
                continue;
            }
            int comma = raw.indexOf(',');
            if (comma <= 0 || comma == raw.length() - 1) {
                return null;
            }
            int x = parseInt(raw.substring(0, comma), Integer.MIN_VALUE);
            int z = parseInt(raw.substring(comma + 1), Integer.MIN_VALUE);
            if (x == Integer.MIN_VALUE || z == Integer.MIN_VALUE) {
                return null;
            }
            result.add(GeneratorChunkPlan.chunkKey(x, z));
        }
        return result;
    }

    private static BlockPos parsePos(List<String> args) {
        int x = parseInt(arg(args, 3, ""), Integer.MIN_VALUE);
        int y = parseInt(arg(args, 4, ""), Integer.MIN_VALUE);
        int z = parseInt(arg(args, 5, ""), Integer.MIN_VALUE);
        if (x == Integer.MIN_VALUE || y == Integer.MIN_VALUE || z == Integer.MIN_VALUE) {
            return null;
        }
        return new BlockPos(x, y, z);
    }

    private static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    private static String arg(List<String> args, int index, String fallback) {
        return index >= 0 && index < args.size() && args.get(index) != null
                ? args.get(index) : fallback;
    }
}
