package cc.sighs.informationera.client;

import cc.sighs.informationera.net.GeneratorPanelState;
import cc.sighs.informationera.net.GeneratorRequestPacket;
import cc.sighs.informationera.net.GeneratorRequestType;
import cc.sighs.informationera.net.GeneratorStatePacket;
import com.sighs.apricityui.ui.ToastManager;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 发生器面板的客户端通道。
 *
 * <p>打开时创建真实的 {@link GeneratorPanelScreen} 并交给 {@link Minecraft#setScreen}；
 * 刷新与保存都发请求给服务端；窗口显示的状态只来自回包。保存时原样回传服务端的
 * generatorId、维度/位置与 revision。客户端从不本地写入票据，也不使用本地默认状态。
 *
 * <p>每次打开/刷新都会换一个新的 requestId，只有当前界面对应的回包会生效；界面关闭后
 * requestId 立即清空，迟到的回包不会创建窗口或写回状态。
 */
public final class GeneratorPanelClient {

    private static volatile GeneratorPanelState state;
    private static volatile String requestId = "";
    private static volatile boolean saving;
    private static BlockPos pendingPos;

    private GeneratorPanelClient() {
    }

    public static void requestOpen(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || pos == null) {
            return;
        }
        if (isOpen() && pos.equals(GeneratorPanelWindowController.pendingPos())) {
            requestRefresh();
            return;
        }
        if (isOpen()) {
            close();
        }
        pendingPos = pos.immutable();
        state = null;
        saving = false;
        requestId = UUID.randomUUID().toString();
        mc.setScreen(new GeneratorPanelScreen(pendingPos));
        if (!GeneratorPanelWindowController.isOpen()) {
            // 模板文档创建失败时不留下一个空白 Screen。
            reset();
            if (mc.screen instanceof GeneratorPanelScreen) {
                mc.setScreen(null);
            }
            ToastManager.show(FileExplorerText.t("informationera.generator.msg.denied"));
            return;
        }
        GeneratorPanelWindowController.onLoading();
        String dimension = mc.level.dimension().location().toString();
        send(GeneratorRequestType.OPEN, pendingPos, "", dimension, -1, Set.of());
    }

    public static void requestRefresh() {
        if (!isOpen()) {
            return;
        }
        if (state == null) {
            if (pendingPos == null) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) {
                return;
            }
            requestId = UUID.randomUUID().toString();
            saving = false;
            GeneratorPanelWindowController.onLoading();
            send(GeneratorRequestType.OPEN, pendingPos, "",
                    mc.level.dimension().location().toString(), -1, Set.of());
            return;
        }
        requestId = UUID.randomUUID().toString();
        saving = false;
        GeneratorPanelWindowController.onLoading();
        send(GeneratorRequestType.OPEN,
                new BlockPos(state.blockX(), state.blockY(), state.blockZ()),
                state.generatorId().toString(), state.dimension(), -1, Set.of());
    }

    public static void saveChunks(Set<Long> chunks) {
        if (!isOpen() || state == null || !state.editable() || saving) {
            return;
        }
        saving = true;
        requestId = UUID.randomUUID().toString();
        GeneratorPanelWindowController.onSaving();
        send(GeneratorRequestType.SAVE,
                new BlockPos(state.blockX(), state.blockY(), state.blockZ()),
                state.generatorId().toString(), state.dimension(), state.revision(), chunks);
    }

    public static void close() {
        GeneratorPanelScreen current = GeneratorPanelWindowController.screen();
        Minecraft mc = Minecraft.getInstance();
        if (current != null && mc.screen == current) {
            current.onClose();
            return;
        }
        reset();
    }

    public static GeneratorPanelState state() {
        return state;
    }

    public static boolean isSaving() {
        return saving;
    }

    /**
     * Screen 从游戏里移除时调用（ESC、关闭按钮、切界面、离开世界）。
     *
     * <p>只复位本次会话的请求状态；服务端已经独立完成并保存的票据不受影响。
     */
    static void onScreenClosed(GeneratorPanelScreen closed) {
        if (closed == null || GeneratorPanelWindowController.screen() != closed) {
            return;
        }
        reset();
    }

    public static void apply(GeneratorStatePacket packet) {
        if (packet == null) {
            return;
        }
        Minecraft.getInstance().execute(() -> {
            if (!requestId.equals(packet.requestId()) || !isOpen()) {
                return;
            }
            boolean wasSaving = saving;
            saving = false;
            GeneratorPanelState parsed = GeneratorPanelState.parse(packet.payload());
            if (parsed == null) {
                String key = packet.messageKey().isEmpty()
                        ? "informationera.generator.msg.denied" : packet.messageKey();
                state = null;
                close();
                ToastManager.show(FileExplorerText.t(key));
                return;
            }
            state = parsed;
            pendingPos = new BlockPos(parsed.blockX(), parsed.blockY(), parsed.blockZ());
            GeneratorPanelWindowController.onState(parsed, wasSaving, packet.ok(),
                    packet.messageKey());
        });
    }

    private static boolean isOpen() {
        return GeneratorPanelWindowController.isOpen();
    }

    private static void reset() {
        state = null;
        pendingPos = null;
        requestId = "";
        saving = false;
    }

    private static void send(int kind, BlockPos pos, String generatorId, String dimension,
                             int revision, Set<Long> chunks) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || pos == null) {
            return;
        }
        List<String> args = new ArrayList<>();
        args.add(requestId);
        args.add(generatorId == null ? "" : generatorId);
        args.add(dimension == null ? "" : dimension);
        args.add(String.valueOf(pos.getX()));
        args.add(String.valueOf(pos.getY()));
        args.add(String.valueOf(pos.getZ()));
        args.add(String.valueOf(revision));
        if (chunks != null) {
            for (Long key : chunks) {
                if (key == null) {
                    continue;
                }
                int x = cc.sighs.informationera.server.disk.GeneratorChunkPlan.chunkX(key);
                int z = cc.sighs.informationera.server.disk.GeneratorChunkPlan.chunkZ(key);
                args.add(x + "," + z);
            }
        }
        new GeneratorRequestPacket(kind, args).sendToServer();
    }
}
