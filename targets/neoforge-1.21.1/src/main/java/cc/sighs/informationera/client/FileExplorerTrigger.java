package cc.sighs.informationera.client;

import cc.sighs.informationera.net.DiskStateHandler;
import cc.sighs.informationera.util.DiskAccess;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Position;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.EnumMap;
import java.util.Map;

/**
 * 任务栏：按应用分组的 Windows 式入口。
 *
 * <p>任务栏按 {@link DesktopWindowKind#taskbarApp()} 的规范分组渲染：每个分组在任务栏上
 * 只有一个按钮和一个预览列表。共享窗口并入资源管理器分组（从资源管理器的“共享…”入口
 * 打开），因此不会出现独立的共享按钮，也不会在只有共享时丢掉入口。按钮和预览的状态
 * 完全来自 {@link DesktopWindowManager#taskbarGroups()}；预览只接收当前应用的分组，
 * 不会把一个资源管理器预览渲染成“所有窗口”。点击行为固定为：
 * <ul>
 *   <li>没有窗口：打开该应用的默认实例；</li>
 *   <li>全部最小化：恢复最近实例并聚焦；</li>
 *   <li>仍有可见窗口：展开该应用自己的预览，逐项聚焦/恢复/关闭。</li>
 * </ul>
 * 悬停任意按钮同样只展开该应用的预览。多实例应用在预览标题栏提供“新建窗口”。
 *
 * <p>任务栏组的位置、右键拖动整组和资源管理器的 Jump List 保持不变。
 */
public final class FileExplorerTrigger {

    private static final String TEMPLATE = "overlays/file-explorer-trigger.html";

    private static Document document;
    private static Element taskbarGroup;
    private static Element startButton;
    private static Element badge;
    private static Element preview;
    private static Element capture;
    private static Element globalGhost;
    private static final Map<DesktopWindowKind, Element> appButtons = new EnumMap<>(DesktopWindowKind.class);
    private static boolean created;
    private static boolean previewPinned;
    /** 当前预览所属的应用；null 表示预览未打开。 */
    private static DesktopWindowKind previewApp;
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
    /** 影响任务栏命中区域的显隐/几何签名；只在真正变化时标脏命中缓存。 */
    private static final TaskbarHitSignature hitSignature = new TaskbarHitSignature();
    /** 上一 tick 已经写进 DOM 的按钮/文案/徽标/位置；未变化时不再写。 */
    private static final TaskbarVisualState visualState = new TaskbarVisualState();
    /** 按钮组尺寸缓存：只有显隐/子元素数量/视口变化时才重新量一次。 */
    private static double taskbarWidth = -1;
    private static double taskbarHeight = -1;
    private static double measuredViewportWidth = -1;
    private static double measuredViewportHeight = -1;
    private static int measuredTaskbarChildren = -1;
    /** 预览面板内容或任务栏位置变化后需要重新贴边一次。 */
    private static boolean previewPositionDirty;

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
            badge = document.getElementById("fe-taskbar-badge");
            preview = document.getElementById("fe-taskbar-preview");
            capture = document.getElementById("fe-taskbar-capture");
            globalGhost = document.getElementById("fe-global-drag-ghost");
            collectAppButtons();
            PathRuleChipInitPrompt.bind(document);
            DesktopScreenGate.guardKeyboard(document);
            DesktopScreenGate.applyTo(document);
            bind();
            DesktopWindowManager.setChangeListener(FileExplorerTrigger::onWindowStackChanged);
            created = true;
        }
        requestStatusOnScreenChange();
        updateTaskbar();
        StartMenuController.tick();
        PathRuleChipInitPrompt.tick();
        processPreviewHide();
    }

    /** 任务栏按钮由 HTML 声明 `data-app`，新增应用只需加按钮，不在这里按 id 猜类型。 */
    private static void collectAppButtons() {
        appButtons.clear();
        for (Element button : document.querySelectorAll(".fe-taskbar-btn")) {
            DesktopWindowKind app = DesktopWindowKind.byId(button.getAttribute("data-app"));
            if (app != null) {
                appButtons.put(app, button);
            }
        }
    }

    /**
     * 进入世界、以及每次切换界面时问一次设备状态。
     *
     * <p>服务端只在被请求时回推，而按钮的显示都依赖设备状态，所以必须主动要一次；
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
        for (Map.Entry<DesktopWindowKind, Element> entry : appButtons.entrySet()) {
            DesktopWindowKind app = entry.getKey();
            Element button = entry.getValue();
            consumeNative(button);
            button.addEventListener("click", e -> {
                e.stopPropagation();
                onAppButtonClick(app);
            });
            button.addEventListener("mouseover", e -> schedulePreviewShow(app));
            button.addEventListener("mouseout", e -> {
                cancelPreviewShow();
                scheduleHidePreview();
            });
        }
        if (appButtons.containsKey(DesktopWindowKind.EXPLORER)) {
            Element explorerButton = appButtons.get(DesktopWindowKind.EXPLORER);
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
        }
        bindTaskbarDrag();
        if (preview != null) {
            preview.addEventListener("mouseover", e -> cancelHidePreview());
            preview.addEventListener("mouseout", e -> scheduleHidePreview());
        }
        if (capture != null) {
            // 拦截层：点面板以外的任何地方都收起来；同一次按下继续交给下面的窗口，
            // 因此“预览打开时点窗口内容”仍然会立即聚焦目标窗口，不需要点两次。
            capture.addEventListener("mousedown", e -> {
                hidePreview();
                FileExplorerWindow.hideJumpList(document);
                if (e instanceof MouseEvent me) {
                    forwardToWindow(me);
                }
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

    /**
     * 任务栏拦截层已吞下这次按下；把它重新派发给下面的真实窗口。
     *
     * <p>先按屏幕坐标找最上层窗口并聚焦，再把同一个 mousedown 派发给命中的元素，
     * 这样窗口内按钮不会因为预览/ Jump List 打开而丢掉第一次点击。
     */
    private static void forwardToWindow(MouseEvent source) {
        Position position = new Position(source.clientX, source.clientY);
        DesktopWindow window = DesktopWindowManager.windowAt(position);
        if (window == null) {
            return;
        }
        DesktopWindowManager.focus(window);
        Document targetDocument = window.document();
        if (targetDocument == null) {
            return;
        }
        Element hit = targetDocument.hitTest(targetDocument.screenToDocumentPosition(position));
        if (hit != null) {
            // 复制事件，避免改变任务栏文档仍在使用的同一次派发上下文。
            MouseEvent forwarded = source.clone();
            forwarded.setTrusted(true);
            MouseEvent.dispatchToTarget(forwarded, targetDocument, hit);
        }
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

    /**
     * 把整组按钮摆到视口内的显示位置。
     *
     * <p>组尺寸只在按钮显隐、组内子元素/视口变化时重新量；位置没变就不写样式。这样每 tick
     * 调用不会额外触发 {@code getBoundingClientRect} 的同步布局提交。
     *
     * @return 显示位置、视口或会影响按钮中心的布局是否发生了变化（预览面板据此重新贴边）
     */
    private static boolean applyTaskbarPosition() {
        if (taskbarGroup == null || document == null) {
            return false;
        }
        var viewport = document.getViewportSize();
        boolean viewportChanged = viewport.width() != measuredViewportWidth
                || viewport.height() != measuredViewportHeight;
        boolean layoutChanged = viewportChanged;
        if (viewportChanged) {
            measuredViewportWidth = viewport.width();
            measuredViewportHeight = viewport.height();
        }
        if (viewport.width() <= 0 || viewport.height() <= 0) {
            // 文档刚创建时视口可能还没提交；先按期望位置摆放，不修改它。
            displayTaskbarLeft = taskbarLeft;
            displayTaskbarBottom = taskbarBottom;
        } else {
            if (viewportChanged || taskbarWidth <= 0 || taskbarHeight <= 0
                    || measuredTaskbarChildren != taskbarGroup.getChildElementCount()) {
                measureTaskbarSize();
                // 按钮显隐或子元素变化会移动按钮中心，预览要重新贴一次。
                layoutChanged = true;
            }
            double width = taskbarWidth > 0 ? taskbarWidth : 44;
            double height = taskbarHeight > 0 ? taskbarHeight : 44;
            double maxLeft = Math.max(4, viewport.width() - width - 4);
            double maxBottom = Math.max(4, viewport.height() - height - 4);
            displayTaskbarLeft = clamp(taskbarLeft, 4, maxLeft);
            displayTaskbarBottom = clamp(taskbarBottom, 4, maxBottom);
        }
        boolean changed = visualState.updatePosition(displayTaskbarLeft, displayTaskbarBottom);
        if (changed) {
            taskbarGroup.setInlineStyleProperty("left", FileExplorerController.px(displayTaskbarLeft));
            taskbarGroup.setInlineStyleProperty("bottom", FileExplorerController.px(displayTaskbarBottom));
        }
        if (changed || layoutChanged) {
            previewPositionDirty = true;
        }
        return changed || layoutChanged;
    }

    /** 只在按钮显隐/子元素数量/视口变化后量一次整组尺寸。 */
    private static void measureTaskbarSize() {
        Element.DOMRect rect = taskbarGroup.getBoundingClientRect();
        if (rect != null && rect.width > 0 && rect.height > 0) {
            taskbarWidth = rect.width;
            taskbarHeight = rect.height;
        } else {
            // 布局还没就绪：保留未知，下一次 tick 再量。
            taskbarWidth = -1;
            taskbarHeight = -1;
        }
        measuredTaskbarChildren = taskbarGroup.getChildElementCount();
    }

    /**
     * 菜单/预览贴着按钮组上沿显示，水平中心对齐触发它的按钮，并保证整块仍在视口内。
     *
     * <p>按钮中心取自实际布局矩形，而不是任务栏左边缘：任务栏按钮会随显隐和拖动改变
     * 顺序，只有量按钮本身才能让任意应用的预览停在各自图标正上方。
     */
    private static void positionAboveTaskbar(DesktopWindowKind app, Element panel, double gap,
                                             double fallbackWidth, double fallbackHeight) {
        if (panel == null || document == null) {
            return;
        }
        var viewport = document.getViewportSize();
        double groupHeight = taskbarHeight > 0 ? taskbarHeight : 44;
        Element button = app == null ? null : appButtons.get(app);
        Element.DOMRect buttonRect = button == null ? null : button.getBoundingClientRect();
        Element.DOMRect panelRect = panel.getBoundingClientRect();
        double width = panelRect.width > 0 ? panelRect.width : fallbackWidth;
        double height = panelRect.height > 0 ? panelRect.height : fallbackHeight;
        double anchorCenter = buttonRect != null && buttonRect.width > 0
                ? buttonRect.left + buttonRect.width / 2.0
                : displayTaskbarLeft;
        double left = anchorCenter - width / 2.0;
        left = clamp(left, 4, Math.max(4, viewport.width() - width - 4));
        double bottom = displayTaskbarBottom + groupHeight + gap;
        bottom = Math.min(bottom, Math.max(4, viewport.height() - height - 4));
        panel.setInlineStyleProperty("left", FileExplorerController.px(left));
        panel.setInlineStyleProperty("bottom", FileExplorerController.px(bottom));
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    // ------------------------------------------------------------ 应用按钮

    /**
     * 点击某个应用的任务栏按钮。语义固定且只作用于该应用自己的窗口集合：
     * 无窗口 → 默认实例；全部最小化 → 恢复最近实例；仍有可见窗口 → 应用自己的预览。
     */
    private static void onAppButtonClick(DesktopWindowKind app) {
        hidePreview();
        FileExplorerWindow.hideJumpList(document);
        DesktopTaskbarModel.Group group = DesktopWindowManager.taskbarGroup(app);
        switch (DesktopTaskbarModel.activation(group)) {
            case OPEN_DEFAULT -> openDefault(app);
            case RESTORE -> {
                DesktopWindow recent = group.mostRecent();
                if (recent != null) {
                    DesktopWindowManager.restore(recent);
                }
            }
            case SHOW_PREVIEW -> {
                // 点击直接显示并固定预览，不因 hover 取消而消失。
                previewPinned = true;
                cancelPreviewShow();
                cancelHidePreview();
                showPreview(app);
            }
        }
    }

    /** 每个应用的默认实例入口；新增应用时在这里补一条即可。 */
    private static void openDefault(DesktopWindowKind app) {
        switch (app) {
            case EXPLORER -> FileExplorerWindow.open();
            case WORKBENCH -> {
                // 工作台是独立 Screen，已经打开时任务栏按钮只保持焦点，不再重复开菜单。
                if (!(Minecraft.getInstance().screen instanceof WorkbenchScreen)) {
                    WorkbenchClient.open();
                }
            }
            case START_MENU -> StartMenuController.open();
            case PATH_RULES -> PathRulesController.openNew();
            case SETTINGS -> SettingsWindowController.open();
            case GUIDE -> GuideWindowController.open();
            case SHARE -> ShareWindowController.open();
            case DISK_SETTINGS -> DiskSettingsWindowController.open();
        }
    }

    private static void onWindowStackChanged() {
        if (!created) {
            return;
        }
        updateTaskbar();
        if (preview == null || previewApp == null
                || !"block".equals(preview.getInlineStylePropertyValue("display"))) {
            return;
        }
        if (DesktopWindowManager.taskbarGroup(previewApp).isEmpty()) {
            hidePreview();
        } else {
            renderPreview(previewApp);
        }
    }

    private static void showJumpList(double x, double y) {
        FileExplorerWindow.showJumpList(document, x, y);
        setHitDisplay(capture, "block");
    }

    // ------------------------------------------------------------ 应用预览

    /** 只渲染该应用自己的实例；预览标题栏提供多实例应用的新建入口。 */
    private static void renderPreview(DesktopWindowKind app) {
        if (preview == null) {
            return;
        }
        DesktopTaskbarModel.Group group = DesktopWindowManager.taskbarGroup(app);
        if (group.isEmpty()) {
            hidePreview();
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"fe-taskbar-preview-header\">");
        sb.append("<span class=\"fe-taskbar-preview-app\" data-app=\"")
          .append(FileExplorerController.escape(app.id())).append("\">")
          .append(FileExplorerController.escape(app.title())).append("</span>");
        if (!app.singleton()) {
            sb.append("<button class=\"fe-taskbar-preview-new\" type=\"button\" data-app=\"")
              .append(FileExplorerController.escape(app.id())).append("\">+ ")
              .append(FileExplorerController.escape(
                      FileExplorerText.t("informationera.fe.taskbar_new_window")))
              .append("</button>");
        }
        sb.append("</div>");
        sb.append("<div class=\"fe-taskbar-preview-list\">");
        for (DesktopWindow window : group.windows()) {
            sb.append("<div class=\"fe-taskbar-preview-item list-group-item");
            if (window.isFocused() && !window.isMinimized()) {
                sb.append(" fe-taskbar-preview-focused");
            }
            if (window.isMinimized()) {
                sb.append(" fe-taskbar-preview-minimized");
            }
            sb.append("\" data-app=\"").append(FileExplorerController.escape(app.id()))
              .append("\" data-instance=\"").append(FileExplorerController.escape(window.instanceId()))
              .append("\">");
            sb.append("<div class=\"fe-taskbar-preview-kind\">")
              .append(FileExplorerController.escape(window.kind().title())).append("</div>");
            sb.append("<div class=\"fe-taskbar-preview-title\">")
              .append(FileExplorerController.escape(window.taskbarTitle())).append("</div>");
            String subtitle = window.taskbarSubtitle();
            if (subtitle != null && !subtitle.isBlank()) {
                sb.append("<div class=\"fe-taskbar-preview-path\">")
                  .append(FileExplorerController.escape(subtitle)).append("</div>");
            }
            sb.append("<span class=\"fe-taskbar-preview-close\" role=\"button\" title=\"")
              .append(FileExplorerController.escape(FileExplorerText.t("informationera.fe.close")))
              .append("\">×</span>");
            sb.append("</div>");
        }
        sb.append("</div>");
        preview.setInnerHTML(sb.toString());
        previewPositionDirty = true;

        Element newButton = preview.querySelector(".fe-taskbar-preview-new");
        if (newButton != null) {
            newButton.addEventListener("click", e -> {
                e.stopPropagation();
                hidePreview();
                openDefault(app);
            });
        }
        for (Element item : preview.querySelectorAll(".fe-taskbar-preview-item")) {
            String instanceId = item.getAttribute("data-instance");
            Element close = item.querySelector(".fe-taskbar-preview-close");
            if (close != null) {
                close.addEventListener("click", e -> {
                    e.stopPropagation();
                    // 关闭可能被脏草稿确认拦下；状态变化后由 onWindowStackChanged 刷新。
                    DesktopWindow window = DesktopWindowManager.byInstanceId(instanceId);
                    if (window != null) {
                        window.requestClose();
                    }
                    if (DesktopWindowManager.taskbarGroup(app).isEmpty()) {
                        hidePreview();
                    } else {
                        renderPreview(app);
                    }
                });
            }
            item.addEventListener("click", e -> {
                DesktopWindow window = DesktopWindowManager.byInstanceId(instanceId);
                if (window != null) {
                    if (window.isMinimized()) {
                        DesktopWindowManager.restore(window);
                    } else {
                        DesktopWindowManager.focus(window);
                    }
                    hidePreview();
                }
            });
        }
    }

    private static void showPreview(DesktopWindowKind app) {
        if (preview == null || app == null) {
            return;
        }
        if (DesktopWindowManager.taskbarGroup(app).isEmpty()) {
            hidePreview();
            return;
        }
        previewApp = app;
        renderPreview(app);
        setHitDisplay(preview, "block");
        positionAboveTaskbar(app, preview, 4, 200, 80);
        previewPositionDirty = false;
        setHitDisplay(capture, "block");
    }

    private static long hidePreviewAt = 0L;
    private static long showPreviewAt = 0L;
    private static DesktopWindowKind pendingPreviewApp;

    /** hover 后 0.5 秒显示该应用自己的预览。 */
    private static void schedulePreviewShow(DesktopWindowKind app) {
        if (previewPinned || app == null || DesktopWindowManager.taskbarGroup(app).isEmpty()) {
            return;
        }
        pendingPreviewApp = app;
        showPreviewAt = System.currentTimeMillis() + 500L;
    }

    private static void cancelPreviewShow() {
        showPreviewAt = 0L;
        pendingPreviewApp = null;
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
        setHitDisplay(preview, "none");
        hideCaptureIfIdle();
        hidePreviewAt = 0L;
        showPreviewAt = 0L;
        previewPinned = false;
        previewApp = null;
        pendingPreviewApp = null;
        previewPositionDirty = false;
    }

    /** 打开任意任务栏面板时铺上全屏拦截层，避免点击穿透到游戏里。 */
    static void showCapture() {
        setHitDisplay(capture, "block");
    }

    /** 预览与 Jump List 都收起后才撤掉全屏拦截层；开始菜单已是独立窗口，不再占用拦截层。 */
    static void hideCaptureIfIdle() {
        if (capture == null) {
            return;
        }
        boolean previewVisible = preview != null
                && "block".equals(preview.getInlineStylePropertyValue("display"));
        Element jumpList = document == null ? null : document.getElementById("fe-jump-list");
        boolean jumpVisible = jumpList != null
                && "block".equals(jumpList.getInlineStylePropertyValue("display"));
        if (!previewVisible && !jumpVisible) {
            setHitDisplay(capture, "none");
        }
    }

    /** 在 tick 里调用：处理延迟显示和延迟隐藏。 */
    private static void processPreviewHide() {
        if (showPreviewAt != 0L && System.currentTimeMillis() >= showPreviewAt) {
            showPreviewAt = 0L;
            DesktopWindowKind app = pendingPreviewApp;
            pendingPreviewApp = null;
            showPreview(app);
        }
        if (hidePreviewAt != 0L && System.currentTimeMillis() >= hidePreviewAt) {
            hidePreview();
        }
    }

    // ------------------------------------------------------------ 按钮状态

    private static void updateTaskbar() {
        if (startButton == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        // 任务栏是世界内的常驻桌面：不要求先打开容器界面，窗口本身仍可压在任意 Screen 上。
        boolean inWorld = mc.level != null && mc.player != null;
        if (!taskbarPositionLoaded) {
            taskbarLeft = ExplorerPreferences.taskbarX();
            taskbarBottom = ExplorerPreferences.taskbarBottom();
            taskbarPositionLoaded = true;
        }
        ExplorerTheme.updateSwitcher(document, inWorld);
        boolean hasReactor = inWorld && DiskAccess.canConvert(mc.player);
        boolean hasDrive = inWorld && DiskStateHandler.hasAnyDrive();
        boolean hasChip = inWorld && DiskStateHandler.pathRuleChipInserted();
        boolean hasRulesEntry = hasChip || hasDrive;

        // 芯片是规则编辑器的工作区：没有芯片（包括刚被拔掉）时窗口必须收起，磁盘仍在也不例外。
        // 入口按钮仍按“芯片或磁盘”显示，这样有磁盘但没有芯片时点击会得到既有的安装提示，
        // 而不是把入口藏起来、让玩家不知道缺什么。
        if (!hasChip) {
            PathRulesController.close();
            PathRuleChipInitPrompt.reset();
        }
        // 反应炉没了这台设备就不存在了，面板要收起来；卡在不在不影响面板本身——
        // 插卡区就在这个面板里，拿没插卡当关闭条件会把面板一开就关掉。
        if (!hasReactor && StartMenuController.isOpen()) {
            StartMenuController.close();
            hidePreview();
        }
        if (!inWorld) {
            SettingsWindowController.close();
            GuideWindowController.close();
        }

        for (Map.Entry<DesktopWindowKind, Element> entry : appButtons.entrySet()) {
            DesktopWindowKind app = entry.getKey();
            Element button = entry.getValue();
            DesktopTaskbarModel.Group group = DesktopWindowManager.taskbarGroup(app);
            boolean visible = switch (app) {
                case START_MENU -> hasReactor;
                // 共享窗口并入资源管理器分组：没有磁盘但共享还开着时入口也不能消失。
                case EXPLORER -> hasDrive || !group.isEmpty();
                case WORKBENCH -> hasDrive;
                case PATH_RULES -> hasRulesEntry;
                case SETTINGS, GUIDE -> inWorld;
                // 共享没有独立按钮，磁盘设置仍保持自己的分组。
                case SHARE -> false;
                case DISK_SETTINGS -> !group.isEmpty();
            };
            boolean focused = group.focused() != null;
            boolean minimized = !group.isEmpty() && group.allMinimized();
            TaskbarVisualState.Button state = new TaskbarVisualState.Button(
                    visible, focused, minimized, group.count());
            if (visualState.updateButton(app, state)) {
                applyWindowButtonState(button, app, state);
                // 显隐可能改变整组宽高和后续按钮的位置；下一 tick 量一次再贴边。
                taskbarWidth = -1;
                taskbarHeight = -1;
                previewPositionDirty = true;
            }
        }
        localizeButtons();

        // 视口变大/变小时只影响显示位置，配置里的期望位置保留，窗口恢复后按钮会回到原处。
        boolean geometryChanged = applyTaskbarPosition();
        if (preview != null && "block".equals(preview.getInlineStylePropertyValue("display"))
                && (previewPositionDirty || geometryChanged)) {
            positionAboveTaskbar(previewApp, preview, 4, 200, 80);
            previewPositionDirty = false;
        }

        if (badge != null) {
            int count = DesktopWindowManager.taskbarGroup(DesktopWindowKind.EXPLORER).count();
            boolean badgeShown = count > 1;
            if (visualState.updateBadge(count, badgeShown)) {
                if (badgeShown) {
                    badge.setTextContent(String.valueOf(count));
                    badge.setInlineStyleProperty("display", "block");
                } else {
                    badge.setInlineStyleProperty("display", "none");
                }
                taskbarWidth = -1;
                taskbarHeight = -1;
            }
        }
        refreshHitSignature();
    }

    /** 主题切换可能改变按钮/预览尺寸；下一次 tick 重新量一次组尺寸并贴边。 */
    static void invalidateTaskbarGeometry() {
        taskbarWidth = -1;
        taskbarHeight = -1;
        previewPositionDirty = true;
    }

    /**
     * 按钮显隐/组位置变化后重建一次命中缓存。
     *
     * <p>任务栏文档创建时按钮还是 {@code display:none}，AUI 的命中条目只建出根元素；
     * 之后显示按钮不会自动补条目，必须显式标脏，下一次 hitTest 才会按当前 DOM 重建。
     */
    private static void refreshHitSignature() {
        if (document == null || document.isDisposed()) {
            return;
        }
        StringBuilder signature = new StringBuilder();
        for (Map.Entry<DesktopWindowKind, Element> entry : appButtons.entrySet()) {
            signature.append(entry.getKey().id()).append('=')
                    .append(entry.getValue().getInlineStylePropertyValue("display")).append(';');
        }
        if (taskbarGroup != null) {
            signature.append("group=")
                    .append(taskbarGroup.getInlineStylePropertyValue("left")).append(',')
                    .append(taskbarGroup.getInlineStylePropertyValue("bottom")).append(',')
                    .append(taskbarGroup.getChildElementCount());
        }
        if (hitSignature.update(signature.toString())) {
            markHitTestDirty();
        }
    }

    /** 任务栏文档的命中区域变化后标脏；只影响下一次 hitTest，不触发重排或重绘。 */
    static void markHitTestDirty() {
        if (document != null && !document.isDisposed()) {
            document.markHitTestDirtyAll();
        }
    }

    /** 只在实际改变时写 display，并同步标脏命中缓存；返回是否发生了改变。 */
    private static boolean setHitDisplay(Element element, String display) {
        if (element == null || display.equals(element.getInlineStylePropertyValue("display"))) {
            return false;
        }
        element.setInlineStyleProperty("display", display);
        markHitTestDirty();
        return true;
    }

    private static void localizeButtons() {
        setButtonLabel(DesktopWindowKind.START_MENU, "informationera.start.title");
        setButtonLabel(DesktopWindowKind.EXPLORER, "informationera.fe.title");
        setButtonLabel(DesktopWindowKind.WORKBENCH, "informationera.workbench.title");
        setButtonLabel(DesktopWindowKind.PATH_RULES, "informationera.rules.window_title");
        setButtonLabel(DesktopWindowKind.SETTINGS, "informationera.settings.title");
        setButtonLabel(DesktopWindowKind.GUIDE, "informationera.guide.title");
        setButtonLabel(DesktopWindowKind.DISK_SETTINGS, "informationera.disk_settings.title");
    }

    private static void setButtonLabel(DesktopWindowKind app, String key) {
        Element button = appButtons.get(app);
        if (button == null) {
            return;
        }
        String label = FileExplorerText.t(key);
        if (!visualState.updateLabel(app, label)) {
            return;
        }
        button.setAttribute("aria-label", label);
        button.setAttribute("title", label);
    }

    /** 只写状态快照判定为变化过的按钮；调用方负责在变化时让组尺寸缓存失效。 */
    private static void applyWindowButtonState(Element button, DesktopWindowKind app,
                                               TaskbarVisualState.Button state) {
        if (button == null || state == null) {
            return;
        }
        button.setInlineStyleProperty("display", state.visible() ? "flex" : "none");
        if (state.minimized()) {
            button.getClassList().add("fe-taskbar-minimized");
        } else {
            button.getClassList().remove("fe-taskbar-minimized");
        }
        if (state.active()) {
            button.getClassList().add("fe-taskbar-active");
        } else {
            button.getClassList().remove("fe-taskbar-active");
        }
        button.setAttribute("aria-pressed", state.active() ? "true" : "false");
        button.setAttribute("data-count", String.valueOf(state.count()));
        button.setAttribute("data-app", app.id());
    }

    /** 服务端状态刷新后重新渲染任务标与开始菜单（窗口数、插卡状态都可能变化）。 */
    public static void refreshTaskbar() {
        updateTaskbar();
        StartMenuController.refresh();
    }

    public static Document getDocument() {
        return document;
    }

    /**
     * 屏幕坐标是否命中任务栏自己的界面（按钮组、预览、开始菜单、Jump List、初始化弹窗）。
     *
     * <p>任务栏文档铺满屏幕但只有这些节点可命中；body/html 不算命中。跨窗口拖拽和槽位
     * 取出的落点判定用它阻止“拖到任务栏却穿透到下面容器”。
     */
    static boolean isPointerOverTaskbar(Position screenPos) {
        if (document == null || !document.isActive() || screenPos == null) {
            return false;
        }
        Element hit = document.hitTest(document.screenToDocumentPosition(screenPos));
        return hit != null && hit != document.body && hit != document.documentElement;
    }

    public static Element getGlobalGhost() {
        return globalGhost;
    }
}
