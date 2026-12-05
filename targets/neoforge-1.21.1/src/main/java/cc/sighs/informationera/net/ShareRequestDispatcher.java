package cc.sighs.informationera.net;

import cc.sighs.informationera.server.disk.LocatorAccess;
import cc.sighs.informationera.server.share.SharedDiskService;
import cc.sighs.informationera.server.share.SharedDiskStore;
import cc.sighs.informationera.server.share.SharedEntry;
import cc.sighs.informationera.share.ShareRule;
import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.NetworkManager;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * 共享窗口的服务端入口。
 *
 * <p>客户端只提交磁盘/节点、revision 与规则草稿；真实绑定、所有者、可用性与权限全部由
 * 服务端重新解析。保存冲突返回当前 revision，客户端保留自己的草稿。
 */
public final class ShareRequestDispatcher {

    private ShareRequestDispatcher() {
    }

    public static void handle(ShareRequestPacket packet, INetworkContext context) {
        ServerPlayer player = context.sender();
        if (player == null) {
            return;
        }
        if (!LocatorAccess.installed(player)) {
            NetworkManager.sendToPlayer(ShareStatePacket.of("", false,
                    "informationera.msg.locator_required", "", 0), player);
            return;
        }
        try {
            dispatch(packet, player);
        } catch (RuntimeException failure) {
            reply(player, null, false, "informationera.msg.internal_error",
                    failure.getClass().getSimpleName(), 0);
        }
    }

    private static void dispatch(ShareRequestPacket packet, ServerPlayer player) {
        List<String> args = packet.args() == null ? List.of() : packet.args();
        String drive = arg(args, 0, "");
        String node = arg(args, 1, "");
        switch (packet.kind()) {
            case ShareRequestType.SELECT, ShareRequestType.OPEN -> {
                SharedDiskService.Target target = drive.isBlank() || node.isBlank()
                        ? null : SharedDiskService.target(player, drive, node);
                reply(player, target, target != null || drive.isBlank(),
                        target == null && !drive.isBlank()
                                ? "informationera.msg.share_target_missing" : "",
                        "", target == null ? 0 : target.revision());
            }
            case ShareRequestType.SAVE -> {
                int revision = parseInt(arg(args, 2, "-1"), -1);
                List<ShareRule> rules = ShareCodec.decodeRules(arg(args, 3, ""));
                SharedDiskService.SaveResult result = SharedDiskService.saveRules(player, drive, node,
                        revision, rules);
                SharedDiskService.Target target = SharedDiskService.target(player, drive, node);
                reply(player, target, result.saved(),
                        result.saved() ? "informationera.msg.share_saved" : result.errorKey(),
                        result.saved() ? "" : String.valueOf(result.revision()),
                        result.saved() ? result.revision() : result.revision());
            }
            case ShareRequestType.CLEAR -> {
                int revision = parseInt(arg(args, 2, "-1"), -1);
                SharedDiskService.SaveResult result = SharedDiskService.clearRules(player, drive,
                        node, revision);
                SharedDiskService.Target target = SharedDiskService.target(player, drive, node);
                reply(player, target, result.saved(),
                        result.saved() ? "informationera.msg.share_cleared" : result.errorKey(),
                        "", result.revision());
            }
            case ShareRequestType.REVOKE -> {
                boolean revoked = SharedDiskService.revokeAll(player, drive);
                reply(player, null, revoked,
                        revoked ? "informationera.msg.share_revoked"
                                : "informationera.msg.share_revoke_failed", "", 0);
            }
            case ShareRequestType.SUBJECTS -> reply(player, null, true, "", "", 0);
            default -> reply(player, null, false, "informationera.msg.unknown_request",
                    String.valueOf(packet.kind()), 0);
        }
    }

    private static void reply(ServerPlayer player, SharedDiskService.Target target, boolean ok,
                              String messageKey, String messageArg, int revision) {
        SharedDiskStore store = SharedDiskStore.get(player.getServer());
        if (store == null) {
            NetworkManager.sendToPlayer(ShareStatePacket.of("", false,
                    "informationera.msg.no_disk", "", 0), player);
            return;
        }
        List<SharedEntry> mine = new ArrayList<>();
        for (SharedEntry entry : store.all()) {
            if (entry.isOwner(player.getUUID())) {
                mine.add(entry);
            }
        }
        mine.sort(java.util.Comparator.comparing(SharedEntry::diskName,
                String.CASE_INSENSITIVE_ORDER));
        List<SharedEntry> shared = SharedDiskService.visibleEntries(player);
        SharedDiskService.SubjectCatalog catalog = SharedDiskService.catalog(player);
        String raw = ShareCodec.encode(target, mine, shared, catalog, player);
        String payload = DiskPayload.encodeOpaque(raw);
        if (payload == null) {
            NetworkManager.sendToPlayer(ShareStatePacket.of("", false,
                    "informationera.msg.share_state_too_large", "", revision), player);
            return;
        }
        NetworkManager.sendToPlayer(ShareStatePacket.of(payload, ok, messageKey, messageArg,
                revision), player);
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
