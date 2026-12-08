package cc.sighs.informationera.client;

import cc.sighs.informationera.net.DiskSettingsRequestPacket;
import cc.sighs.informationera.net.DiskSettingsRequestType;
import cc.sighs.informationera.net.DiskSettingsStatePacket;
import com.sighs.apricityui.ui.ToastManager;
import net.minecraft.client.Minecraft;

import java.util.UUID;

/**
 * 单盘设置窗口的客户端通道。
 *
 * <p>窗口的 checkbox 值只来自服务端 GET/SAVE 回包；打开时先用加载状态禁用控件，
 * 绝不使用客户端默认值。保存时原样回传服务端 storageId 与 revision。
 */
public final class DiskSettingsClient {

    private static volatile DiskSettingsStatePacket state;
    private static volatile String pendingDrive = "";
    private static volatile String requestId = "";
    private static volatile boolean saving;

    private DiskSettingsClient() {
    }

    public static void open(String driveId) {
        String drive = driveId == null ? "" : driveId;
        pendingDrive = drive;
        requestId = UUID.randomUUID().toString();
        saving = false;
        state = null;
        DiskSettingsWindowController.open();
        DiskSettingsWindowController.onLoading();
        request(DiskSettingsRequestType.GET, drive, requestId);
    }

    public static void refresh() {
        if (pendingDrive.isEmpty()) {
            return;
        }
        requestId = UUID.randomUUID().toString();
        saving = false;
        state = null;
        DiskSettingsWindowController.onLoading();
        request(DiskSettingsRequestType.GET, pendingDrive, requestId);
    }

    public static void save(boolean keepZeroStock, String displayName) {
        if (state == null || !state.editable() || state.storageId().isEmpty()) {
            return;
        }
        saving = true;
        requestId = UUID.randomUUID().toString();
        request(DiskSettingsRequestType.SAVE, pendingDrive, requestId, state.storageId(),
                String.valueOf(state.revision()), keepZeroStock ? "1" : "0",
                displayName == null ? "" : displayName);
    }

    public static DiskSettingsStatePacket state() {
        return state;
    }

    public static boolean isSaving() {
        return saving;
    }

    private static void request(int kind, String... args) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        new DiskSettingsRequestPacket(kind, args).sendToServer();
    }

    public static void apply(DiskSettingsStatePacket packet) {
        Minecraft.getInstance().execute(() -> {
            if (!requestId.equals(packet.requestId())) {
                return;
            }
            boolean wasSaving = saving;
            saving = false;
            if (!packet.ok()) {
                if (!packet.storageId().isEmpty()) {
                    state = packet;
                    DiskSettingsWindowController.onRejected(packet, packet.messageKey(),
                            packet.messageArg());
                } else {
                    state = null;
                    DiskSettingsWindowController.onError(packet.messageKey(), packet.messageArg());
                }
                if (packet.messageKey() != null && !packet.messageKey().isEmpty()) {
                    ToastManager.show(FileExplorerText.t(packet.messageKey()));
                }
                return;
            }
            if (packet.storageId().isEmpty()) {
                state = null;
                DiskSettingsWindowController.onError(packet.messageKey(), packet.messageArg());
                return;
            }
            state = packet;
            DiskSettingsWindowController.onState(packet, wasSaving);
        });
    }
}
