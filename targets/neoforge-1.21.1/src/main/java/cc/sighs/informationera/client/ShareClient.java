package cc.sighs.informationera.client;

import cc.sighs.informationera.net.ShareCodec;
import cc.sighs.informationera.net.ShareRequestPacket;
import cc.sighs.informationera.net.ShareRequestType;
import cc.sighs.informationera.net.ShareStatePacket;
import cc.sighs.informationera.server.share.SharedDiskService;
import cc.sighs.informationera.share.ShareRule;
import com.sighs.apricityui.ui.ToastManager;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

/**
 * 共享窗口的客户端通道。
 *
 * <p>服务端每次回推完整权威状态；这里只保存最近一份并交给窗口重建。窗口草稿不在这里，
 * 因此状态包乱序不会覆盖正在编辑的规则。
 */
public final class ShareClient {

    private static volatile ShareCodec.State state;
    private static volatile boolean lastOk = true;
    private static volatile String lastMessageKey = "";
    private static volatile String lastMessageArg = "";
    private static volatile int lastRevision;
    private static volatile String pendingDrive = "";
    private static volatile String pendingNode = "";
    private static volatile boolean closeAfterSave;

    private ShareClient() {
    }

    public static ShareCodec.State state() {
        return state;
    }

    public static int revision() {
        return state == null ? 0 : state.revision;
    }

    public static void open(String driveId, String nodeKey) {
        String drive = driveId == null ? "" : driveId;
        String node = nodeKey == null ? "" : nodeKey;
        closeAfterSave = false;
        ShareWindowController.open();
        ShareWindowController.guardedOpen(() -> {
            pendingDrive = drive;
            pendingNode = node;
            request(ShareRequestType.OPEN, pendingDrive, pendingNode);
        });
    }

    public static void select(String driveId, String nodeKey) {
        String drive = driveId == null ? "" : driveId;
        String node = nodeKey == null ? "" : nodeKey;
        ShareWindowController.guardedOpen(() -> {
            pendingDrive = drive;
            pendingNode = node;
            request(ShareRequestType.SELECT, pendingDrive, pendingNode);
        });
    }

    public static void refresh() {
        request(ShareRequestType.OPEN, pendingDrive, pendingNode);
    }

    public static void save(List<ShareRule> rules, boolean close) {
        if (state == null) {
            return;
        }
        String encoded = ShareCodec.encodeRules(rules);
        if (encoded == null) {
            ToastManager.show(FileExplorerText.t("informationera.share.too_many"));
            return;
        }
        closeAfterSave = close;
        request(ShareRequestType.SAVE, state.editDriveId, state.folderId,
                String.valueOf(state.revision), encoded);
    }

    public static void clear() {
        if (state == null) {
            return;
        }
        request(ShareRequestType.CLEAR, state.editDriveId, state.folderId,
                String.valueOf(state.revision), "");
    }

    public static void revoke() {
        if (state == null) {
            return;
        }
        request(ShareRequestType.REVOKE, state.entryId, "");
    }

    public static void subjects() {
        request(ShareRequestType.SUBJECTS);
    }

    private static void request(int kind, String... args) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        new ShareRequestPacket(kind, List.of(args)).sendToServer();
    }

    /** 网络回调。 */
    public static void apply(ShareStatePacket packet) {
        Minecraft.getInstance().execute(() -> {
            ShareCodec.State decoded = ShareCodec.decodePayload(packet.payload());
            boolean isValidState = decoded != null;
            if (isValidState) {
                state = decoded;
            }
            lastOk = packet.ok();
            lastMessageKey = packet.messageKey();
            lastMessageArg = packet.messageArg();
            lastRevision = packet.revision();
            if (!packet.ok()) {
                closeAfterSave = false;
            }
            if (!isValidState && state == null) {
                ToastManager.show(FileExplorerText.t("informationera.msg.share_state_invalid"));
            } else if (!packet.ok() && packet.messageKey() != null && !packet.messageKey().isEmpty()) {
                ShareWindowController.onError(packet.messageKey(), packet.messageArg(),
                        packet.revision());
                String text = packet.messageArg() == null || packet.messageArg().isEmpty()
                        ? FileExplorerText.t(packet.messageKey())
                        : FileExplorerText.t(packet.messageKey(), packet.messageArg());
                ToastManager.show(text);
            } else {
                ShareWindowController.onState(decoded, packet.revision());
                if (closeAfterSave && packet.ok()) {
                    closeAfterSave = false;
                    ShareWindowController.close();
                }
            }
        });
    }

    static void cancelPendingClose() {
        closeAfterSave = false;
    }

    public static boolean canEdit() {
        return state != null && state.editable && state.available;
    }

    public static List<SharedDiskService.SubjectOption> players() {
        return state == null ? List.of() : state.players;
    }

    public static List<SharedDiskService.SubjectOption> teams() {
        return state == null ? List.of() : state.teams;
    }

    /** 仅用于窗口测试/调试：把当前状态作为本地草稿来源。 */
    public static List<ShareRule> currentRules() {
        return state == null ? List.of() : new ArrayList<>(state.rules);
    }

}
