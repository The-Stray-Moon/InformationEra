package cc.sighs.informationera.client;

import cc.sighs.informationera.net.DiskStateHandler;
import cc.sighs.informationera.util.DiskAccess;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * 任务栏：左下角的「开始菜单」按钮与「资源管理器」按钮。
 *
 * <p>开始菜单按钮要有量子坍缩反应炉才出现——反应炉是模组的核心，没它就没有这台设备；
 * 资源管理器按钮只要有盘就出现——储存卡或身上带着的精妙背包都算，条件现算不缓存。
 *
 * <p>原来的「打开资源管理器」入口已经并进这里：左键的开窗/聚焦/缩略图行为挪到了资源管理器
 * 按钮上，开始菜单按钮负责弹出设备面板（{@link StartMenuController}）。
 */
public final class FileExplorerTrigger {

    private static final String TEMPLATE = "overlays/file-explorer-trigger.html";

    private static Document document;
    private static Element taskbarGroup;
    private static Element startButton;
    private static Element explorerButton;
    private static Element rulesButton;
    private static Element settingsButton;
    private static Element badge;
    private static Element preview;
    private static Element capture;
    private static Element globalGhost;
    private static boolean created;
    private static boolean previewPinned;
    /** 任务栏组位置（UI 像素）；加载后按视口夹取，右键拖动后写回客户端配置。 */
    private static double taskbarLeft = 8;
    private static double taskbarBottom = 8;
    private static boolean taskbarPositionLoaded;
    /** 视口夹取后的显示位置；配置里的期望位置在视口恢复后重新生效。 */
    private static double displayTaskbarLeft = 8;
    private static double displayTaskbarBottom = 8;
    private static TaskbarDrag taskbarDrag;
    private static boolean suppressTaskbarContextMenu;
    /** 上一 tick 的界面，用来判断「刚打开了容器界面」。 */
    private static Screen lastScreen;

    /** 右键按住某个任务栏按钮后的候选拖动；超过阈值才移动整组。 */
    private static final class TaskbarDrag {
        final double pressX;
        final double pressY;
        final double startLeft;
        final double startBottom;
        final boolean onExplorer;
        boolean moved;

        TaskbarDrag(double pressX, double pressY, double startLeft, double startBottom, boolean onExplorer) {
            this.pressX = pressX;
            this.pressY = pressY;
            this.startLeft = startLeft;
            this.startBottom = startBottom;
            this.onExplorer = onExplorer;
        }
    }

    private FileExplorerTrigger() {
    }

    /** 每 tick 调用：创建一次按钮，并按其可见条件显示/隐藏。 */
    public static void tick() {
        if (!created) {
            document = ApricityUI.createDocument(TEMPLATE);
            if (document == null) {
                return;
            }
            document.setReloadPersistent(true);
            taskbarGroup = document.getElementById("fe-taskbar-group");
            startButton = document.getElementById("fe-start-btn");
            explorerButton = document.getElementById("fe-explorer-btn");
            rulesButton = document.getElementById("fe-rules-btn");
            settingsButton = document.getElementById("fe-settings-btn");
            badge = document.getElementById("fe-taskbar-badge");
            preview = document.getElementById("fe-taskbar-preview");
            capture = document.getElementById("fe-taskbar-capture");
            globalGhost = document.getElementById("fe-global-drag-ghost");
            PathRuleChipInitPrompt.bind(document);
            bind();
            created = true;
        }
        requestStatusOnScreenChange();
        updateTaskbar();
        PathRuleChipInitPrompt.tick();
        processPreviewHide();
    }

    /**
     * 进入世界、以及每次切换界面时问一次设备状态。
     *
     * <p>服务端只在被请求时回推，而两个按钮的显示都依赖设备状态，所以必须主动要一次；
     * 这个请求（STATUS）不带磁盘正文，也不会报错，随手调没有副作用。
     */
    private static boolean wasInWorld;

    private static void requestStatusOnScreenChange() {
        Minecraft mc = Minecraft.getInstance();
        boolean inWorld = mc.level != null && mc.player != null;
        Screen screen = mc.screen;
        // 刚进世界也要问一次：否则要等玩家开一次界面才会知道设备里有没有卡。
        if (inWorld && (!wasInWorld || screen != lastScreen)) {
            DiskClient.requestStatus();
        }
        if (lastScreen != null && (screen == null || !inWorld)) {
            StartMenuController.close();
            FileExplorerWindow.hideJumpList(document);
            hidePreview();
        }
        wasInWorld = inWorld;
        lastScreen = screen;
    }

    private static void bind() {
        if (startButton != null) {
            consumeNative(startButton);
            startButton.addEventListener("click", e -> {
                StartMenuController.toggle();
                // 面板打开时铺一层全屏拦截层，点空白就能收起。
                if (StartMenuController.isOpen()) {
                    positionStartPanel();
                    if (capture != null) {
                        capture.setInlineStyleProperty("display", "block");
                    }
                }
            });
        }
        if (rulesButton != null) {
            consumeNative(rulesButton);
            rulesButton.addEventListener("click", e -> {
                StartMenuController.close();
                PathRulesController.toggle();
            });
        }
        if (explorerButton != null) {
            consumeNative(explorerButton);
            // 左键：无窗口开新窗；单窗口聚焦/最小化；多窗口展开预览。
            explorerButton.addEventListener("click", e -> onExplorerClick());
            // 右键：Jump List。任务栏拖动进行中或刚结束时由整组拖动逻辑接管，不弹菜单。
            explorerButton.addEventListener("contextmenu", e -> {
                if (e instanceof MouseEvent me) {
                    me.consumeNative();
                    if (taskbarDrag != null || suppressTaskbarContextMenu) {
                        suppressTaskbarContextMenu = false;
                        return;
                    }
                    showJumpList(me.clientX, me.clientY);
                }
            });
            // 悬停 0.5 秒后才显示缩略图。
            explorerButton.addEventListener("mouseover", e -> schedulePreviewShow());
            explorerButton.addEventListener("mouseout", e -> {
                cancelPreviewShow();
                scheduleHidePreview();
            });
        }
        if (settingsButton != null) {
            consumeNative(settingsButton);
            settingsButton.addEventListener("click", e -> {
                StartMenuController.close();
                hidePreview();
                SettingsWindowController.open();
            });
        }
        bindTaskbarDrag();
        if (preview != null) {
            preview.addEventListener("mouseover", e -> cancelHidePreview());
            preview.addEventListener("mouseout", e -> scheduleHidePreview());
        }
        if (capture != null) {
            // 拦截层：点面板以外的任何地方都收起来。
            capture.addEventListener("mousedown", e -> {
                hidePreview();
                FileExplorerWindow.hideJumpList(document);
                StartMenuController.close();
            });
        }
        // 全局 mousedown：点击非菜单/按钮/预览区域时关闭 Jump List。
        document.addEventListener("mousedown", e -> {
            Element target = e.target instanceof Element ? (Element) e.target : null;
            Element jumpList = document.getElementById("fe-jump-list");
            if (jumpList == null) {
                return;
            }
            if (target != null && (target.closest(".fe-jump-list") != null
                    || target.closest(".fe-taskbar-btn") != null
                    || target.closest(".fe-taskbar-preview") != null)) {
                return;
            }
            FileExplorerWindow.hideJumpList(document);
            hidePreview();
        });
    }

    /** 按钮上的点击不该穿透到游戏界面（只在这一小块区域生效）。 */
    private static void consumeNative(Element button) {
        for (String type : new String[]{"mousedown", "mouseup", "click", "contextmenu"}) {
            button.addEventListener(type, e -> {
                if (e instanceof MouseEvent me) {
                    me.consumeNative();
                }
            });
        }
    }

    /**
     * 任意任务栏按钮（含皮肤按钮）按住右键超过阈值后拖动整组。
     *
     * <p>右键不拖动时保持原行为：在资源管理器按钮上弹出 Jump List。因此菜单要等
     * mouseup 确认没有拖动后再显示；期间产生的 contextmenu 一律吞掉。
     */
    private static void bindTaskbarDrag() {
        if (taskbarGroup == null) {
            return;
        }
        taskbarGroup.addEventListener("mousedown", e -> {
            if (!(e instanceof MouseEvent me) || me.button != 1) {
                return;
            }
            Element target = me.target instanceof Element element ? element : null;
            boolean onExplorer = target != null && target.closest(".fe-explorer-btn") != null;
            taskbarDrag = new TaskbarDrag(me.clientX, me.clientY, displayTaskbarLeft,
                    displayTaskbarBottom, onExplorer);
            me.consumeNative();
        });
        document.addEventListener("mousemove", e -> {
            if (!(e instanceof MouseEvent me) || taskbarDrag == null) {
                return;
            }
            double dx = me.clientX - taskbarDrag.pressX;
            double dy = me.clientY - taskbarDrag.pressY;
            if (!taskbarDrag.moved && Math.hypot(dx, dy) < 4.0) {
                return;
            }
            taskbarDrag.moved = true;
            me.consumeNative();
            taskbarLeft = taskbarDrag.startLeft + dx;
            taskbarBottom = taskbarDrag.startBottom - dy;
            clampTaskbarToViewport();
        });
        document.addEventListener("mouseup", e -> {
            if (!(e instanceof MouseEvent me) || taskbarDrag == null) {
                return;
            }
            TaskbarDrag finished = taskbarDrag;
            taskbarDrag = null;
            me.consumeNative();
            suppressTaskbarContextMenu = true;
            if (finished.moved) {
                // 拖动结束才落盘；视口夹取过的位置也保存，重开后仍能找回。
                ExplorerPreferences.saveTaskbarPosition((int) Math.round(taskbarLeft),
                        (int) Math.round(taskbarBottom));
            } else if (finished.onExplorer) {
                showJumpList(me.clientX, me.clientY);
            }
        });
    }

    private static void clampTaskbarToViewport() {
        applyTaskbarPosition();
        // 拖动时把期望位置也收进视口，保证落盘的是用户实际能看到的位置。
        taskbarLeft = displayTaskbarLeft;
        taskbarBottom = displayTaskbarBottom;
    }

    private static void applyTaskbarPosition() {
        if (taskbarGroup == null || document == null) {
            return;
        }
        var viewport = document.getViewportSize();
        if (viewport.width() <= 0 || viewport.height() <= 0) {
            // 文档刚创建时视口可能还没提交；先按期望位置摆放，不修改它。
            displayTaskbarLeft = taskbarLeft;
            displayTaskbarBottom = taskbarBottom;
        } else {
            Element.DOMRect rect = taskbarGroup.getBoundingClientRect();
            double width = rect.width > 0 ? rect.width : 44;
            double height = rect.height > 0 ? rect.height : 44;
            double maxLeft = Math.max(4, viewport.width() - width - 4);
            double maxBottom = Math.max(4, viewport.height() - height - 4);
            displayTaskbarLeft = clamp(taskbarLeft, 4, maxLeft);
            displayTaskbarBottom = clamp(taskbarBottom, 4, maxBottom);
        }
        taskbarGroup.setInlineStyleProperty("left", FileExplorerController.px(displayTaskbarLeft));
        taskbarGroup.setInlineStyleProperty("bottom", FileExplorerController.px(displayTaskbarBottom));
    }

    /** 菜单/缩略图贴着按钮组上沿显示，并保证整块仍在视口内。 */
    private static void positionAboveTaskbar(Element panel, double gap, double fallbackWidth,
                                             double fallbackHeight) {
        if (panel == null || document == null) {
            return;
        }
        var viewport = document.getViewportSize();
        Element.DOMRect groupRect = taskbarGroup == null ? null : taskbarGroup.getBoundingClientRect();
        double groupHeight = groupRect != null && groupRect.height > 0 ? groupRect.height : 44;
        Element.DOMRect panelRect = panel.getBoundingClientRect();
        double width = panelRect.width > 0 ? panelRect.width : fallbackWidth;
        double height = panelRect.height > 0 ? panelRect.height : fallbackHeight;
        double left = clamp(displayTaskbarLeft, 4, Math.max(4, viewport.width() - width - 4));
        double bottom = displayTaskbarBottom + groupHeight + gap;
        bottom = Math.min(bottom, Math.max(4, viewport.height() - height - 4));
        panel.setInlineStyleProperty("left", FileExplorerController.px(left));
        panel.setInlineStyleProperty("bottom", FileExplorerController.px(bottom));
    }

    /** 开始菜单面板跟随按钮组位置（打开时和每 tick 都会调用）。 */
    static void positionStartPanel() {
        Element panel = document == null ? null : document.getElementById("fe-start-panel");
        positionAboveTaskbar(panel, 4, 360, 200);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static void onExplorerClick() {
        int count = FileExplorerWindow.windowCount();
        if (count == 0) {
            FileExplorerWindow.open();
        } else if (count == 1) {
            FileExplorerController controller = FileExplorerWindow.focused();
            if (controller == null) {
                return;
            }
            if (controller.isMinimized()) {
                controller.toggleMinimizeForTaskbar();
                FileExplorerWindow.focus(controller);
            } else {
                controller.toggleMinimizeForTaskbar();
            }
        } else {
            // 点击直接显示并固定预览，不因 hover 取消而消失。
            previewPinned = true;
            // 清掉 hover 遗留的 show/hide 定时器，避免点击唤起后被延迟隐藏。
            cancelPreviewShow();
            cancelHidePreview();
            showPreview();
        }
    }

    private static void showJumpList(double x, double y) {
        FileExplorerWindow.showJumpList(document, x, y);
        if (capture != null) {
            capture.setInlineStyleProperty("display", "block");
        }
    }

    private static void showPreview() {
        if (preview == null) {
            return;
        }
        FileExplorerWindow.renderTaskbarPreview(preview, document);
        preview.setInlineStyleProperty("display", "block");
        positionAboveTaskbar(preview, 4, 200, 80);
        if (capture != null) {
            capture.setInlineStyleProperty("display", "block");
        }
    }

    private static long hidePreviewAt = 0L;
    private static long showPreviewAt = 0L;

    /** hover 后 0.5 秒显示。 */
    private static void schedulePreviewShow() {
        if (previewPinned || FileExplorerWindow.windowCount() == 0) {
            return;
        }
        showPreviewAt = System.currentTimeMillis() + 500L;
    }

    private static void cancelPreviewShow() {
        showPreviewAt = 0L;
    }

    private static void scheduleHidePreview() {
        if (previewPinned) {
            return;
        }
        hidePreviewAt = System.currentTimeMillis() + 200L;
    }

    private static void cancelHidePreview() {
        hidePreviewAt = 0L;
    }

    public static void hidePreview() {
        if (preview != null) {
            preview.setInlineStyleProperty("display", "none");
        }
        hideCaptureIfIdle();
        hidePreviewAt = 0L;
        showPreviewAt = 0L;
        previewPinned = false;
    }

    /** 打开任意任务栏面板时铺上全屏拦截层，避免点击穿透到游戏里。 */
    static void showCapture() {
        if (capture != null) {
            capture.setInlineStyleProperty("display", "block");
        }
    }

    /** 只剩下没有面板需要拦截层时才收起它；开始菜单与规则面板可能先后打开。 */
    static void hideCaptureIfIdle() {
        if (capture != null && !StartMenuController.isOpen()) {
            capture.setInlineStyleProperty("display", "none");
        }
    }

    /** 在 tick 里调用：处理延迟显示和延迟隐藏。 */
    private static void processPreviewHide() {
        if (showPreviewAt != 0L && System.currentTimeMillis() >= showPreviewAt) {
            showPreviewAt = 0L;
            showPreview();
        }
        if (hidePreviewAt != 0L && System.currentTimeMillis() >= hidePreviewAt) {
            hidePreview();
        }
    }

    private static void updateTaskbar() {
        if (startButton == null || explorerButton == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean inGameScreen = mc.screen != null && mc.level != null && mc.player != null;
        if (!taskbarPositionLoaded) {
            taskbarLeft = ExplorerPreferences.taskbarX();
            taskbarBottom = ExplorerPreferences.taskbarBottom();
            taskbarPositionLoaded = true;
        }
        ExplorerTheme.updateSwitcher(document, inGameScreen);
        boolean hasReactor = inGameScreen && DiskAccess.canConvert(mc.player);
        boolean hasDrive = inGameScreen && DiskStateHandler.hasAnyDrive();
        boolean hasChip = inGameScreen && DiskStateHandler.pathRuleChipInserted();
        boolean hasRuleContainer = hasChip || hasDrive;
        startButton.setInlineStyleProperty("display", hasReactor ? "flex" : "none");
        explorerButton.setInlineStyleProperty("display", hasDrive ? "flex" : "none");
        if (rulesButton != null) {
            rulesButton.setInlineStyleProperty("display", hasRuleContainer ? "flex" : "none");
            String rulesLabel = FileExplorerText.t("informationera.rules.window_title");
            rulesButton.setAttribute("aria-label", rulesLabel);
            rulesButton.setAttribute("title", rulesLabel);
        }
        if (settingsButton != null) {
            settingsButton.setInlineStyleProperty("display", inGameScreen ? "flex" : "none");
            String settingsLabel = FileExplorerText.t("informationera.settings.title");
            settingsButton.setAttribute("aria-label", settingsLabel);
            settingsButton.setAttribute("title", settingsLabel);
        }
        if (!inGameScreen) {
            SettingsWindowController.close();
        }
        if (!hasRuleContainer && PathRulesController.isOpen()) PathRulesController.close();
        if (!hasChip || !inGameScreen) {
            PathRuleChipInitPrompt.reset();
        }
        // 反应炉没了这台设备就不存在了，面板要收起来；卡在不在不影响面板本身——
        // 插卡区就在这个面板里，拿没插卡当关闭条件会把面板一开就关掉。
        if (!hasReactor && StartMenuController.isOpen()) {
            StartMenuController.close();
            hidePreview();
        }

        // 视口变大/变小时只影响显示位置，配置里的期望位置保留，窗口恢复后按钮会回到原处。
        applyTaskbarPosition();
        if (StartMenuController.isOpen()) {
            positionStartPanel();
        }
        if (preview != null && "block".equals(preview.getInlineStylePropertyValue("display"))) {
            positionAboveTaskbar(preview, 4, 200, 80);
        }

        if (badge != null) {
            int count = FileExplorerWindow.windowCount();
            if (count > 1) {
                badge.setTextContent(String.valueOf(count));
                badge.setInlineStyleProperty("display", "block");
            } else {
                badge.setInlineStyleProperty("display", "none");
            }
        }
    }

    /** 服务端状态刷新后重新渲染任务标与开始菜单（窗口数、插卡状态都可能变化）。 */
    public static void refreshTaskbar() {
        updateTaskbar();
        StartMenuController.refresh();
    }

    public static Document getDocument() {
        return document;
    }

    public static Element getGlobalGhost() {
        return globalGhost;
    }
}
