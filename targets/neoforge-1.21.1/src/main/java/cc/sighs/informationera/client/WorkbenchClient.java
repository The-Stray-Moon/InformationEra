package cc.sighs.informationera.client;

import cc.sighs.informationera.InformationEraNeoForge121;
import cc.sighs.informationera.net.WorkbenchRequestPacket;
import cc.sighs.informationera.net.WorkbenchRequestType;
import cc.sighs.informationera.net.WorkbenchStatePacket;
import com.sighs.apricityui.ui.ToastManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.util.List;
import java.util.UUID;

/**
 * 内建工作台的客户端通道。
 *
 * <p>任务栏点击后先向服务端请求打开真实 {@code CraftingMenu}；服务端用原版
 * {@code MenuType.CRAFTING} 打开菜单，客户端在 {@link ScreenEvent.Opening} 里把自动
 * 创建的 {@link CraftingScreen} 换成同样以该菜单构造的 {@link WorkbenchScreen}
 * （仍然是 CraftingScreen 子类，不是自造菜单）。所有配方、材料、结果与空间校验
 * 都在服务端完成，客户端只展示回包并提交批次意图。
 */
@EventBusSubscriber(modid = InformationEraNeoForge121.MOD_ID, value = Dist.CLIENT)
public final class WorkbenchClient {

    /** 服务端拒绝或超时后，不能再把之后的任意合成界面当成工作台。 */
    private static final long PENDING_TIMEOUT_MS = 5_000L;

    private static WorkbenchScreen screen;
    private static boolean pendingOpen;
    private static long pendingSince;
    private static Screen pendingPreviousScreen;
    private static String openRequestId = "";
    private static String statusRequestId = "";
    private static String craftRequestId = "";

    private WorkbenchClient() {
    }

    /** 打开请求已发出、服务端菜单尚未到达；桌面门控据此避免闪一帧任务栏。 */
    static boolean isWorkbenchPending() {
        return pendingOpen;
    }

    /** 任务栏入口：记住当前界面（仅用于关闭后恢复物品栏）并请求服务端打开工作台。 */
    public static void open() {
        Minecraft mc = Minecraft.getInstance();
        // 死亡/换屏等情况下 Screen 可能没有走 removed()，清掉不再显示的工作台引用，
        // 否则任务栏入口会被一个不存在的界面永久挡住。
        if (screen != null && mc.screen != screen) {
            screen = null;
        }
        if (mc.player == null || mc.level == null || screen != null) {
            return;
        }
        pendingOpen = true;
        pendingSince = System.currentTimeMillis();
        pendingPreviousScreen = mc.screen;
        openRequestId = UUID.randomUUID().toString();
        send(WorkbenchRequestType.OPEN, openRequestId, -1, "", 0L, false, false);
    }

    /**
     * 服务端打开菜单后，客户端会自动创建原版 CraftingScreen；这里在同一菜单上换成
     * {@link WorkbenchScreen}。窗口标题、槽位和菜单实例都不变。
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (!(event.getNewScreen() instanceof CraftingScreen crafting)) {
            return;
        }
        if (!pendingOpen) {
            return;
        }
        pendingOpen = false;
        if (System.currentTimeMillis() - pendingSince > PENDING_TIMEOUT_MS) {
            pendingPreviousScreen = null;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            pendingPreviousScreen = null;
            return;
        }
        Screen previous = pendingPreviousScreen;
        pendingPreviousScreen = null;
        event.setNewScreen(new WorkbenchScreen(crafting.getMenu(), mc.player.getInventory(),
                crafting.getTitle(), previous));
    }

    /** 打开请求失败、状态回包与合成回包都只在这里落地。 */
    public static void apply(WorkbenchStatePacket packet) {
        if (packet == null) {
            return;
        }
        Minecraft.getInstance().execute(() -> {
            if (packet.kind() == WorkbenchRequestType.OPEN) {
                pendingOpen = false;
                if (!packet.ok()) {
                    pendingPreviousScreen = null;
                    String key = packet.messageKey().isEmpty()
                            ? "informationera.workbench.msg.denied" : packet.messageKey();
                    ToastManager.show(messageText(key, packet.messageArg()));
                }
                return;
            }
            WorkbenchScreen current = screen;
            if (current == null || current.menuContainerId() != packet.containerId()) {
                return;
            }
            if (packet.kind() == WorkbenchRequestType.STATUS) {
                if (!packet.requestId().equals(statusRequestId)) {
                    return;
                }
            } else if (packet.kind() == WorkbenchRequestType.CRAFT) {
                if (!packet.requestId().equals(craftRequestId)) {
                    return;
                }
            } else {
                return;
            }
            current.applyServerState(packet);
        });
    }

    static void registerScreen(WorkbenchScreen opened) {
        screen = opened;
        statusRequestId = "";
        craftRequestId = "";
    }

    static void onScreenClosed(WorkbenchScreen closed) {
        if (screen == closed) {
            screen = null;
        }
    }

    static void requestStatus(int containerId, String drive, boolean readAllDisks,
                              boolean outputToDisk) {
        if (containerId < 0) {
            return;
        }
        statusRequestId = UUID.randomUUID().toString();
        send(WorkbenchRequestType.STATUS, statusRequestId, containerId, drive, 0L,
                readAllDisks, outputToDisk);
    }

    static void craft(int containerId, String drive, long batches, boolean readAllDisks,
                      boolean outputToDisk) {
        if (containerId < 0 || batches <= 0L) {
            return;
        }
        craftRequestId = UUID.randomUUID().toString();
        send(WorkbenchRequestType.CRAFT, craftRequestId, containerId, drive, batches,
                readAllDisks, outputToDisk);
    }

    /** 每 tick 的兜底：超时未到的打开请求不能继续污染之后的界面。 */
    static void tick() {
        if (pendingOpen && System.currentTimeMillis() - pendingSince > PENDING_TIMEOUT_MS) {
            pendingOpen = false;
            pendingPreviousScreen = null;
        }
        WorkbenchScreen current = screen;
        if (current != null && Minecraft.getInstance().screen != current) {
            screen = null;
        }
    }

    /** 把 messageArg 的 {@code a|b} 拆成最多两个格式化参数。 */
    static String messageText(String key, String arg) {
        if (key == null || key.isEmpty()) {
            return "";
        }
        String[] parts = arg == null || arg.isEmpty() ? new String[0] : arg.split("\\|", -1);
        return switch (parts.length) {
            case 0 -> FileExplorerText.t(key);
            case 1 -> FileExplorerText.t(key, parts[0]);
            default -> FileExplorerText.t(key, parts[0], parts[1]);
        };
    }

    private static void send(int kind, String requestId, int containerId, String drive,
                             long batches, boolean readAllDisks, boolean outputToDisk) {
        new WorkbenchRequestPacket(kind, List.of(requestId == null ? "" : requestId,
                String.valueOf(containerId), drive == null ? "" : drive,
                String.valueOf(batches), readAllDisks ? "1" : "0",
                outputToDisk ? "disk" : "inventory")).sendToServer();
    }
}
