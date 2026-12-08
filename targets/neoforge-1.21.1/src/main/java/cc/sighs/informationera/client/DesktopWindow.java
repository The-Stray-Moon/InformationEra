package cc.sighs.informationera.client;

import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Position;
import com.sighs.apricityui.layout.Size;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 一个受 {@link DesktopWindowManager} 管理的桌面窗口实例。
 *
 * <p>窗口服务统一负责：几何初始化/恢复/持久化、标题栏拖动、窗口控制、八向缩放、
 * 最大化/最小化/还原、z 顺序和任务栏状态。各窗口控制器只保留自己的内容与业务回调，
 * 不再各自维护一套拖拽/缩放状态机。
 *
 * <p>本类不创建 Document；调用方按自己的模板创建后 {@link #mount} 进来。这样窗口内容
 * 可以继续使用原有 HTML/CSS，同时获得同一套窗口行为。纯状态部分（最小化/最大化/几何）
 * 不依赖 DOM，可在没有界面的测试里直接验证。
 */
final class DesktopWindow {

    /** 单次拖动/缩放需要超过的位移，和资源管理器原有阈值一致。 */
    private static final double DRAG_SLOP_SQUARED = 9.0;
    private static final double TITLEBAR_HEIGHT = 40.0;
    private static final AtomicLong INSTANCE_SEQUENCE = new AtomicLong();

    /** 窗口控制器实现的内容回调；所有方法都有默认实现。 */
    interface Delegate {

        /** 任务栏标题；空串时回退到窗口种类标题。 */
        default String taskbarTitle() {
            return "";
        }

        /** 任务栏副标题（当前目录、磁盘名等）。 */
        default String taskbarSubtitle() {
            return "";
        }

        /** 窗口显示/隐藏（最小化）变化；顶层弹窗需要跟着收起/恢复。 */
        default void onVisibilityChanged(boolean visible) {
        }

        default void onFocusChanged(boolean focused) {
        }

        /** 矩形变化后调用；用于窄布局、画布重排等。 */
        default void onGeometryChanged() {
        }

        /** 玩家亲手完成一次拖动/缩放/最大化后调用；资源管理器据此登记几何所有者。 */
        default void onGeometryCommitted() {
        }

        /** 标题栏或任务栏关闭按钮；有脏草稿的窗口在这里先弹确认。 */
        default void onCloseRequested(DesktopWindow window) {
            window.closeNow();
        }

        default void onClosed(DesktopWindow window) {
        }
    }

    private final DesktopWindowKind kind;
    private final String instanceId;
    private final Delegate delegate;
    private final ExplorerWindowMode mode;

    private Document document;
    private Element window;
    private Element capture;
    private Element maximizeButton;
    private boolean closed;
    private boolean minimized;
    private boolean focused;

    private double x;
    private double y;
    private double width;
    private double height;

    private String interaction = "none";
    private String resizeHandle = "";
    private boolean interactionMoved;
    private double startMouseX;
    private double startMouseY;
    private double startWinX;
    private double startWinY;
    private double startWinW;
    private double startWinH;

    private String taskbarTitleOverride = "";
    private String taskbarSubtitle = "";

    DesktopWindow(DesktopWindowKind kind, Delegate delegate) {
        this.kind = kind;
        this.instanceId = kind.appId() + "#" + INSTANCE_SEQUENCE.incrementAndGet();
        this.delegate = delegate;
        this.mode = new ExplorerWindowMode(kind.minWidth(), kind.minHeight());
    }

    // ------------------------------------------------------------ 生命周期

    /**
     * 挂到模板文档上并初始化几何、标题栏/控制按钮和缩放边。
     *
     * @param document     窗口自己的 AUI 文档
     * @param window       窗口根元素（模板里的 {@code .fe} 容器）
     * @param titlebar     拖动/双击最大化区域
     * @param minButton    最小化按钮，可为 null
     * @param maxButton    最大化按钮，可为 null
     * @param closeButton  关闭按钮，可为 null
     */
    void mount(Document document, Element window, Element titlebar, Element minButton,
               Element maxButton, Element closeButton) {
        this.document = document;
        this.window = window;
        this.maximizeButton = maxButton;
        Size viewport = viewport();
        int cascadeIndex = kind.singleton() ? 0 : DesktopWindowManager.count(kind);
        ExplorerWindowGeometry.Frame saved = ExplorerWindowState.frame(kind.geometrySlot());
        ExplorerWindowGeometry.Frame normal = saved == null
                ? ExplorerWindowGeometry.initialFrame(viewport, cascadeIndex,
                        kind.preferredWidth(), kind.preferredHeight())
                : ExplorerWindowGeometry.cascade(
                        ExplorerWindowGeometry.fit(saved, viewport, kind.minWidth(), kind.minHeight()),
                        viewport, cascadeIndex);
        if (ExplorerWindowState.maximized(kind.geometrySlot())) {
            mode.startMaximized(normal);
            setFrame(ExplorerWindowGeometry.maximizedFrame(viewport));
        } else {
            setFrame(normal);
        }
        if (window != null) {
            window.setInlineStyleProperty("display", "flex");
        }
        applyGeometry();
        bindChrome(titlebar, minButton, maxButton, closeButton);
        bindFocusCapture();
        bindCapture();
        updateMaximizeControl();
        delegate.onVisibilityChanged(true);
    }

    String kindId() {
        return kind.id();
    }

    /** 应用内唯一实例名；任务栏预览与点击回读都按它定位真实窗口，不按数组下标。 */
    String instanceId() {
        return instanceId;
    }

    DesktopWindowKind kind() {
        return kind;
    }

    Document document() {
        return document;
    }

    Element windowElement() {
        return window;
    }

    boolean isOpen() {
        return !closed && document != null && document.isActive();
    }

    boolean isMinimized() {
        return minimized;
    }

    boolean isMaximized() {
        return mode.isMaximized();
    }

    boolean isFocused() {
        return focused;
    }

    boolean isClosed() {
        return closed;
    }

    /**
     * 屏幕坐标是否落在本窗口的可见内容上。
     *
     * <p>用于跨窗口拖拽/槽位落点判定：只要鼠标还在任何一个桌面窗口上，就不能把它当成
     * 透过窗口落到下面容器槽位的操作。透明背景、最小化窗口和已关闭窗口都不算命中。
     */
    boolean containsScreenPoint(Position screenPos) {
        if (closed || minimized || document == null || !document.isActive()
                || window == null || screenPos == null) {
            return false;
        }
        Position local = document.screenToDocumentPosition(screenPos);
        Element hit = document.hitTest(local);
        return hit != null && (hit == window || window.contains(hit));
    }

    String taskbarTitle() {
        String custom = taskbarTitleOverride == null ? "" : taskbarTitleOverride.trim();
        if (!custom.isEmpty()) {
            return custom;
        }
        String provided = delegate.taskbarTitle();
        if (provided != null && !provided.isBlank()) {
            return provided;
        }
        return kind.title();
    }

    String taskbarSubtitle() {
        String provided = taskbarSubtitle == null ? "" : taskbarSubtitle.trim();
        if (!provided.isEmpty()) {
            return provided;
        }
        String fromDelegate = delegate.taskbarSubtitle();
        return fromDelegate == null ? "" : fromDelegate;
    }

    void setTaskbarTitle(String title) {
        String next = title == null ? "" : title;
        if (next.equals(taskbarTitleOverride)) {
            return;
        }
        this.taskbarTitleOverride = next;
        DesktopWindowManager.notifyChanged();
    }

    void setTaskbarSubtitle(String subtitle) {
        String next = subtitle == null ? "" : subtitle;
        if (next.equals(taskbarSubtitle)) {
            return;
        }
        this.taskbarSubtitle = next;
        DesktopWindowManager.notifyChanged();
    }

    // ------------------------------------------------------------ 几何

    ExplorerWindowGeometry.Frame frame() {
        return new ExplorerWindowGeometry.Frame(x, y, width, height);
    }

    ExplorerWindowGeometry.Frame normalFrame() {
        return mode.normalFrame(frame());
    }

    private Size viewport() {
        return document == null ? null : document.getViewportSize();
    }

    private void setFrame(ExplorerWindowGeometry.Frame frame) {
        x = frame.x();
        y = frame.y();
        width = frame.width();
        height = frame.height();
    }

    private void applyGeometry() {
        if (window == null) {
            return;
        }
        window.setInlineStyleProperty("left", px(x));
        window.setInlineStyleProperty("top", px(y));
        window.setInlineStyleProperty("width", px(width));
        window.setInlineStyleProperty("height", px(height));
        delegate.onGeometryChanged();
    }

    /** 视口变化：最大化铺满，普通窗口只缩不放并夹回视口。 */
    void adaptToViewport() {
        if (!isOpen() || window == null || minimized) {
            return;
        }
        ExplorerWindowGeometry.Frame target = mode.adapt(frame(), viewport());
        if (sameFrame(target, frame())) {
            return;
        }
        setFrame(target);
        applyGeometry();
    }

    private static boolean sameFrame(ExplorerWindowGeometry.Frame a, ExplorerWindowGeometry.Frame b) {
        return Math.abs(a.x() - b.x()) < 0.01 && Math.abs(a.y() - b.y()) < 0.01
                && Math.abs(a.width() - b.width()) < 0.01
                && Math.abs(a.height() - b.height()) < 0.01;
    }

    /** 供资源管理器等需要自己决定落盘时机的窗口使用。 */
    void rememberFrame() {
        if (!kind.persistsGeometry() || document == null) {
            return;
        }
        ExplorerWindowState.remember(kind.geometrySlot(),
                ExplorerWindowGeometry.fit(mode.normalFrame(frame()), viewport(),
                        kind.minWidth(), kind.minHeight()),
                mode.isMaximized());
    }

    /** 只更新几何状态、不落盘（供控制器恢复/测试使用）。 */
    void restoreNormalFrame(ExplorerWindowGeometry.Frame normal, boolean maximized) {
        if (normal == null) {
            return;
        }
        if (maximized) {
            mode.startMaximized(normal);
            setFrame(ExplorerWindowGeometry.maximizedFrame(viewport()));
        } else {
            setFrame(ExplorerWindowGeometry.fit(normal, viewport(), kind.minWidth(), kind.minHeight()));
        }
        applyGeometry();
        updateMaximizeControl();
    }

    // ------------------------------------------------------------ 窗口状态

    void doMinimize() {
        if (closed || minimized) {
            return;
        }
        mode.minimize();
        minimized = true;
        interaction = "none";
        if (window != null) {
            window.setInlineStyleProperty("display", "none");
        }
        if (capture != null) {
            capture.setInlineStyleProperty("pointer-events", "none");
        }
        delegate.onVisibilityChanged(false);
    }

    void doRestore() {
        if (closed || !minimized) {
            return;
        }
        minimized = false;
        if (window != null) {
            window.setInlineStyleProperty("display", "flex");
        }
        setFrame(mode.restoreFromMinimize(frame(), viewport()));
        applyGeometry();
        updateMaximizeControl();
        delegate.onVisibilityChanged(true);
    }

    void toggleMaximize() {
        if (closed || minimized) {
            return;
        }
        Size viewport = viewport();
        if (mode.isMaximized()) {
            setFrame(mode.unmaximize(frame(), viewport));
        } else {
            setFrame(mode.maximize(frame(), viewport));
        }
        applyGeometry();
        updateMaximizeControl();
        commitGeometry();
    }

    void setFocused(boolean value) {
        focused = value;
        delegate.onFocusChanged(value);
    }

    /** 由管理器写入窗口文档的层叠值；任务栏 Overlay 始终保持在窗口层之上。 */
    void applyZ(int z) {
        if (document == null || document.body == null) {
            return;
        }
        document.body.setInlineStyleProperty("transform", "translateZ(" + z + "px)");
    }

    void requestClose() {
        if (closed) {
            return;
        }
        delegate.onCloseRequested(this);
    }

    /** 真正关闭：保存几何、摘除文档、从管理器移除；不弹确认。 */
    void closeNow() {
        if (closed) {
            return;
        }
        closed = true;
        rememberFrame();
        Document owned = document;
        document = null;
        window = null;
        capture = null;
        DesktopWindowManager.unregister(this);
        if (owned != null) {
            owned.remove();
        }
        delegate.onClosed(this);
    }

    // ------------------------------------------------------------ 标题栏与缩放

    private void bindChrome(Element titlebar, Element minButton, Element maxButton, Element closeButton) {
        if (titlebar != null) {
            titlebar.addEventListener("mousedown", e -> {
                if (!(e instanceof MouseEvent me) || me.button != 0) {
                    return;
                }
                Element target = me.target instanceof Element element ? element : null;
                if (target != null && target.closest(".fe-window-btn") != null) {
                    return;
                }
                if (me.clickCount >= 2) {
                    toggleMaximize();
                } else {
                    beginDrag(me.clientX, me.clientY);
                }
            });
        }
        bindControl(minButton, false);
        bindControl(maxButton, true);
        if (closeButton != null) {
            closeButton.addEventListener("mousedown", e -> e.stopPropagation());
            closeButton.addEventListener("click", e -> {
                e.stopPropagation();
                requestClose();
            });
        }
        for (Element handle : document.querySelectorAll(".fe-resize")) {
            String direction = handle.getAttribute("data-resize");
            if (!isWindowResizeHandle(direction)) {
                continue;
            }
            handle.addEventListener("mousedown", e -> {
                if (e instanceof MouseEvent me && me.button == 0) {
                    beginResize(direction, me.clientX, me.clientY);
                }
            });
        }
    }

    private void bindControl(Element button, boolean maximize) {
        if (button == null) {
            return;
        }
        button.addEventListener("mousedown", e -> e.stopPropagation());
        button.addEventListener("click", e -> {
            e.stopPropagation();
            if (maximize) {
                toggleMaximize();
            } else {
                DesktopWindowManager.minimize(this);
            }
        });
    }

    private static boolean isWindowResizeHandle(String direction) {
        return direction != null && switch (direction) {
            case "n", "s", "e", "w", "ne", "nw", "se", "sw" -> true;
            default -> false;
        };
    }

    /**
     * 文档级捕获监听：窗口内任意按下（标题栏、按钮、内容、边框、缩放边、模态遮罩）都先
     * 把本窗口置顶。使用捕获阶段，因此即使目标按钮吞掉冒泡也不会漏掉焦点。
     *
     * <p>监听挂在 Document 上而不是窗口根元素，是为了覆盖 {@code .fe} 之外的顶层弹窗；
     * 同时任何已命中的按下都会被视为已处理，AUI 不会再把它继续发给下层窗口。
     */
    private void bindFocusCapture() {
        if (document == null) {
            return;
        }
        DesktopScreenGate.guardKeyboard(document);
        document.addEventListener("mousedown", e -> {
            if (!DesktopScreenGate.isVisible()) {
                return;
            }
            if (e instanceof MouseEvent me && me.button == 0 && isOpen() && !closed) {
                DesktopWindowManager.focus(this);
            }
        }, true);
    }

    private void bindCapture() {
        if (document == null || document.body == null) {
            return;
        }
        capture = document.getElementById("aui-window-capture");
        if (capture == null) {
            capture = Element.init(document.createElement("div"));
            capture.setAttribute("id", "aui-window-capture");
            capture.setAttribute("style",
                    "position:fixed;left:0;top:0;width:100vw;height:100vh;z-index:9999;pointer-events:none;");
            document.body.appendChild(capture);
        }
        capture.addEventListener("mousemove", e -> {
            if (e instanceof MouseEvent me && !"none".equals(interaction)) {
                onInteractionMove(me);
            }
        });
        capture.addEventListener("mouseup", e -> {
            if (!"none".equals(interaction)) {
                endInteraction();
            }
        });
    }

    private void beginDrag(double mouseX, double mouseY) {
        interaction = "drag";
        interactionMoved = false;
        startMouseX = mouseX;
        startMouseY = mouseY;
        startWinX = x;
        startWinY = y;
        capturePointer(true);
        DesktopWindowManager.focus(this);
    }

    private void beginResize(String handle, double mouseX, double mouseY) {
        interaction = "resize";
        interactionMoved = false;
        resizeHandle = handle;
        startMouseX = mouseX;
        startMouseY = mouseY;
        startWinX = x;
        startWinY = y;
        startWinW = width;
        startWinH = height;
        capturePointer(true);
        DesktopWindowManager.focus(this);
    }

    private void capturePointer(boolean active) {
        if (capture != null) {
            capture.setInlineStyleProperty("pointer-events", active ? "auto" : "none");
        }
    }

    private void onInteractionMove(MouseEvent me) {
        if ("drag".equals(interaction)) {
            if (mode.isMaximized()) {
                double movedX = me.clientX - startMouseX;
                double movedY = me.clientY - startMouseY;
                if (movedX * movedX + movedY * movedY <= DRAG_SLOP_SQUARED) {
                    return;
                }
                Size viewport = viewport();
                ExplorerWindowGeometry.Frame normal = mode.unmaximize(frame(), viewport);
                double viewportWidth = Math.max(1, viewport.width());
                double anchorX = me.clientX - (me.clientX / viewportWidth) * normal.width();
                double anchorY = Math.max(0, me.clientY - TITLEBAR_HEIGHT / 2);
                setFrame(ExplorerWindowGeometry.move(new ExplorerWindowGeometry.Frame(
                        anchorX, anchorY, normal.width(), normal.height()), viewport,
                        kind.minWidth(), kind.minHeight()));
                applyGeometry();
                updateMaximizeControl();
                interactionMoved = true;
                startMouseX = me.clientX;
                startMouseY = me.clientY;
                startWinX = x;
                startWinY = y;
                return;
            }
            setFrame(ExplorerWindowGeometry.move(new ExplorerWindowGeometry.Frame(
                    startWinX + (me.clientX - startMouseX),
                    startWinY + (me.clientY - startMouseY), width, height), viewport(),
                    kind.minWidth(), kind.minHeight()));
            applyGeometry();
            interactionMoved = true;
        } else if ("resize".equals(interaction)) {
            applyResize(me.clientX, me.clientY);
        }
    }

    private void applyResize(double mouseX, double mouseY) {
        double dx = mouseX - startMouseX;
        double dy = mouseY - startMouseY;
        double newX = startWinX;
        double newY = startWinY;
        double newWidth = startWinW;
        double newHeight = startWinH;
        switch (resizeHandle) {
            case "e" -> newWidth = startWinW + dx;
            case "s" -> newHeight = startWinH + dy;
            case "w" -> newWidth = startWinW - dx;
            case "n" -> newHeight = startWinH - dy;
            case "ne" -> {
                newHeight = startWinH - dy;
                newWidth = startWinW + dx;
            }
            case "nw" -> {
                newWidth = startWinW - dx;
                newHeight = startWinH - dy;
            }
            case "se" -> {
                newWidth = startWinW + dx;
                newHeight = startWinH + dy;
            }
            case "sw" -> {
                newWidth = startWinW - dx;
                newHeight = startWinH + dy;
            }
            default -> {
            }
        }
        Size viewport = viewport();
        boolean west = hasWest(resizeHandle);
        boolean north = hasNorth(resizeHandle);
        double rightEdge = startWinX + startWinW;
        double bottomEdge = startWinY + startWinH;
        double maxWidth = west ? rightEdge : viewport.width() - startWinX;
        double maxHeight = north ? bottomEdge : viewport.height() - startWinY;
        double minWidth = Math.min(ExplorerWindowGeometry.minWidth(viewport, kind.minWidth()),
                Math.max(1, maxWidth));
        double minHeight = Math.min(ExplorerWindowGeometry.minHeight(viewport, kind.minHeight()),
                Math.max(1, maxHeight));
        newWidth = Math.max(minWidth, Math.min(newWidth, Math.max(minWidth, maxWidth)));
        newHeight = Math.max(minHeight, Math.min(newHeight, Math.max(minHeight, maxHeight)));
        newX = west ? rightEdge - newWidth : startWinX;
        newY = north ? bottomEdge - newHeight : startWinY;
        setFrame(ExplorerWindowGeometry.fit(new ExplorerWindowGeometry.Frame(
                newX, newY, newWidth, newHeight), viewport, kind.minWidth(), kind.minHeight()));
        applyGeometry();
        interactionMoved = true;
    }

    private void endInteraction() {
        boolean finishedDragOrResize = "drag".equals(interaction) || "resize".equals(interaction);
        if (interactionMoved && finishedDragOrResize) {
            commitGeometry();
        }
        interaction = "none";
        resizeHandle = "";
        interactionMoved = false;
        capturePointer(false);
    }

    private void commitGeometry() {
        delegate.onGeometryCommitted();
        rememberFrame();
    }

    private static boolean hasWest(String handle) {
        return "w".equals(handle) || "nw".equals(handle) || "sw".equals(handle);
    }

    private static boolean hasNorth(String handle) {
        return "n".equals(handle) || "ne".equals(handle) || "nw".equals(handle);
    }

    private void updateMaximizeControl() {
        if (maximizeButton == null) {
            return;
        }
        String label = FileExplorerText.t(isMaximized()
                ? "informationera.fe.restore" : "informationera.fe.max");
        maximizeButton.setAttribute("aria-label", label);
        maximizeButton.setAttribute("title", label);
        maximizeButton.setInnerHTML(isMaximized()
                ? "<svg viewBox=\"0 0 24 24\"><rect x=\"5\" y=\"8\" width=\"11\" height=\"11\" fill=\"none\""
                + " stroke=\"currentColor\" stroke-width=\"2\"/><polyline points=\"9,8 9,5 19,5 19,15 16,15\""
                + " fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\"/></svg>"
                : "<svg viewBox=\"0 0 24 24\"><rect x=\"5\" y=\"5\" width=\"14\" height=\"14\" fill=\"none\""
                + " stroke=\"currentColor\" stroke-width=\"2\"/></svg>");
    }

    /** 命中缩放边/窗口按钮时的光标类型；供 FileExplorerCursor 统一应用系统光标。 */
    String cursorKindAt(Position screenPosition) {
        if (!isOpen() || minimized || screenPosition == null) {
            return null;
        }
        Position p = document.screenToDocumentPosition(screenPosition);
        Element hit = document.hitTest(p);
        if (hit == null) {
            return null;
        }
        if (hit.closest(".fe-resize-n") != null || hit.closest(".fe-resize-s") != null) {
            return "ns";
        }
        if (hit.closest(".fe-resize-e") != null || hit.closest(".fe-resize-w") != null) {
            return "ew";
        }
        if (hit.closest(".fe-resize-ne") != null || hit.closest(".fe-resize-nw") != null
                || hit.closest(".fe-resize-se") != null || hit.closest(".fe-resize-sw") != null) {
            return "nwse";
        }
        if (hit.closest(".fe-window-btn") != null) {
            return "pointer";
        }
        return null;
    }

    private static String px(double value) {
        return FileExplorerController.px(value);
    }
}
