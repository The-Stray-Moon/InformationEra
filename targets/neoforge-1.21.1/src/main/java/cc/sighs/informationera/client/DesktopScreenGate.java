package cc.sighs.informationera.client;

import cc.sighs.informationera.InformationEraNeoForge121;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.screen.ApricityContainerScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 桌面（任务栏 + 全部受管窗口）的容器界面门控。
 *
 * <p>整套桌面只在 {@link Minecraft#screen} 是原版 {@link AbstractContainerScreen} 时显示并
 * 接受输入。内建工作台 {@link WorkbenchScreen} 也属于容器界面，任务栏与桌面窗口照常显示。
 * 没有界面、普通非容器 Screen、独立方块自己的 {@code ApricityScreen}（例如储存发生器面板）
 * 保持隐藏，避免常驻 Overlay 抢走这些界面的鼠标/键盘输入。
 *
 * <p>隐藏使用 AUI 自己的持久渲染/自动渲染开关，不删除窗口 Document：窗口几何、草稿、
 * 最小化、标签页和规则选择都原样保留；再次进入容器时只恢复开关。任务栏和窗口文档都是
 * 本模组的常驻文档，不碰其它模组的 AUI 文档。
 *
 * <p>{@link ApricityContainerScreen} 由 AUI 自己绘制，AUI 会跳过对它的常驻 Overlay 绘制；
 * 这类 Screen 也保持隐藏，避免出现“看不见但仍抢输入”的状态。
 */
@EventBusSubscriber(modid = InformationEraNeoForge121.MOD_ID, value = Dist.CLIENT)
public final class DesktopScreenGate {

    private static final Set<Document> keyboardGuarded =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static Boolean visible;

    private DesktopScreenGate() {
    }

    /** 当前是否允许显示/接受桌面输入。 */
    public static boolean isVisible() {
        return Boolean.TRUE.equals(visible);
    }

    /**
     * 屏幕坐标是否落在任一可见桌面窗口或任务栏上。
     *
     * <p>跨窗口拖拽松手、把文件拖到容器槽位时，必须先用它确认没有隔着窗口/任务栏/模态
     * 遮罩穿透到底下的原版槽位。桌面隐藏时恒为 false。
     */
    public static boolean isPointerOverDesktop(double screenX, double screenY) {
        if (!isVisible()) {
            return false;
        }
        com.sighs.apricityui.layout.Position pos =
                new com.sighs.apricityui.layout.Position(screenX, screenY);
        for (DesktopWindow window : DesktopWindowManager.windowsFrontToBack()) {
            if (window.containsScreenPoint(pos)) {
                return true;
            }
        }
        return FileExplorerTrigger.isPointerOverTaskbar(pos);
    }

    /** Screen 本身是否属于可承载桌面的容器界面。 */
    static boolean isDesktopScreen(Screen screen) {
        // 内建工作台也是真实 CraftingScreen，任务栏和桌面窗口在它上面照常显示；
        // 任务栏区域由命中测试排除，不会把点击穿透到下方合成槽。
        return screen instanceof AbstractContainerScreen<?>
                && !(screen instanceof ApricityContainerScreen);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (WorkbenchClient.isWorkbenchPending()
                && event.getNewScreen() instanceof net.minecraft.client.gui.screens.inventory.CraftingScreen) {
            // 服务端刚为工作台打开了一个 CraftingMenu：客户端马上会把它换成 WorkbenchScreen，
            // 这期间不能先亮出任务栏/桌面窗口。
            hideNow();
            return;
        }
        apply(event.getNewScreen());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        apply(event.getScreen());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onScreenClosing(ScreenEvent.Closing event) {
        hideNow();
    }

    /** 每 tick 的兜底：Screen 事件缺失或新窗口在隐藏期间创建时仍保持正确状态。 */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        apply(mc.screen);
    }

    /** 新窗口/任务栏文档创建时立即应用，避免在隐藏状态闪一帧。 */
    static void applyTo(Document document) {
        if (document == null || document.isDisposed()) {
            return;
        }
        if (isVisible()) {
            showDocument(document);
        } else {
            hideDocument(document);
            guardKeyboard(document);
        }
    }

    static void applyTo(DesktopWindow window) {
        applyTo(window == null ? null : window.document());
    }

    /** 在桌面隐藏时吞掉该文档的键盘事件，不让隐藏窗口继续抢容器/原版界面输入。 */
    static void guardKeyboard(Document document) {
        if (document == null || document.isDisposed() || !keyboardGuarded.add(document)) {
            return;
        }
        for (String type : new String[]{"keydown", "keyup"}) {
            document.addEventListener(type, event -> {
                if (!isVisible()) {
                    event.stopImmediatePropagation();
                }
            }, true);
        }
    }

    /** 是否为桌面自身的 Document（任务栏或受管窗口）。 */
    static boolean isDesktopDocument(Document document) {
        if (document == null) {
            return false;
        }
        if (document == FileExplorerTrigger.getDocument()) {
            return true;
        }
        for (DesktopWindow window : DesktopWindowManager.windows()) {
            if (window.document() == document) {
                return true;
            }
        }
        return false;
    }

    private static void apply(Screen screen) {
        Minecraft mc = Minecraft.getInstance();
        boolean next = mc.level != null && mc.player != null && isDesktopScreen(screen);
        if (visible != null && visible == next) {
            applyToAll();
            return;
        }
        visible = next;
        if (next) {
            showAll();
        } else {
            hideAll();
        }
    }

    private static void hideNow() {
        visible = false;
        hideAll();
    }

    private static void hideAll() {
        hideTransientUi();
        for (Document document : desktopDocuments()) {
            hideDocument(document);
            guardKeyboard(document);
        }
    }

    private static void showAll() {
        for (Document document : desktopDocuments()) {
            showDocument(document);
        }
    }

    private static void applyToAll() {
        for (Document document : desktopDocuments()) {
            applyTo(document);
        }
    }

    private static void hideDocument(Document document) {
        document.setReloadPersistent(false);
        document.setManuallyRendered(true);
        document.blur();
    }

    private static void showDocument(Document document) {
        boolean rebuildHitTest = needsHitTestRebuild(
                document.isManuallyRendered(), document.isReloadPersistent());
        document.setReloadPersistent(true);
        document.setManuallyRendered(false);
        if (rebuildHitTest) {
            // 隐藏期间 AUI 不更新命中条目；重新显示时若沿用旧缓存，任务栏按钮会全部点不到。
            document.markHitTestDirtyAll();
        }
    }

    /** 文档从隐藏转为显示时是否需要重建命中缓存。 */
    static boolean needsHitTestRebuild(boolean manuallyRendered, boolean reloadPersistent) {
        return manuallyRendered || !reloadPersistent;
    }

    private static Set<Document> desktopDocuments() {
        Set<Document> documents = new LinkedHashSet<>();
        Document taskbar = FileExplorerTrigger.getDocument();
        if (taskbar != null && !taskbar.isDisposed()) {
            documents.add(taskbar);
        }
        for (DesktopWindow window : DesktopWindowManager.windows()) {
            Document document = window.document();
            if (document != null && !document.isDisposed()) {
                documents.add(document);
            }
        }
        return documents;
    }

    private static void hideTransientUi() {
        FileExplorerTrigger.hidePreview();
        Document taskbar = FileExplorerTrigger.getDocument();
        if (taskbar != null) {
            FileExplorerWindow.hideJumpList(taskbar);
        }
        FileExplorerWindow.hideTransientUi();
        ExplorerItemTooltip.hide(null);
        StartMenuItemTooltip.hide(null);
    }
}
