package cc.sighs.informationera.client;

import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.init.Window;
import com.sighs.apricityui.layout.Position;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 统一窗口服务：注册、焦点与 z 顺序、最小化/恢复、视口适配和任务栏查询。
 *
 * <p>窗口顺序由 {@link WindowStack} 维护；这里只负责把纯状态映射到每个窗口的文档层叠值、
 * 焦点回调和视口监听。任何窗口（资源管理器、开始菜单、路径规则、设置、磁盘设置、共享）
 * 都通过同一套入口打开与切换，任务栏不再需要知道具体控制器。
 */
public final class DesktopWindowManager {

    private static final WindowStack<DesktopWindow> stack = new WindowStack<>();
    private static DesktopWindow focused;
    private static boolean viewportHookInstalled;
    private static boolean adjustingFocus;
    private static Runnable changeListener;

    private DesktopWindowManager() {
    }

    // ------------------------------------------------------------ 生命周期

    static void register(DesktopWindow window) {
        if (window == null || window.isClosed()) {
            return;
        }
        installViewportHook();
        stack.add(window);
        DesktopScreenGate.applyTo(window);
        focus(window);
    }

    static void unregister(DesktopWindow window) {
        if (window == null) {
            return;
        }
        stack.remove(window);
        if (focused == window) {
            window.setFocused(false);
            focused = null;
        }
        applyZOrder();
        if (focused == null) {
            focusTopVisible();
        }
        notifyChanged();
    }

    static void focus(DesktopWindow window) {
        if (window == null || window.isClosed() || !stack.contains(window)) {
            return;
        }
        if (window.isMinimized()) {
            window.doRestore();
        }
        stack.raise(window);
        applyZOrder();
        DesktopWindow previous = focused;
        focused = window;
        if (previous != null && previous != window) {
            previous.setFocused(false);
        }
        window.setFocused(true);
        notifyChanged();
    }

    static void minimize(DesktopWindow window) {
        if (window == null || window.isClosed() || window.isMinimized()) {
            return;
        }
        window.doMinimize();
        if (focused == window) {
            window.setFocused(false);
            focused = null;
            focusTopVisible();
        }
        notifyChanged();
    }

    static void restore(DesktopWindow window) {
        if (window == null || window.isClosed()) {
            return;
        }
        window.doRestore();
        focus(window);
    }

    static void toggleMinimize(DesktopWindow window) {
        if (window == null || window.isClosed()) {
            return;
        }
        if (window.isMinimized()) {
            restore(window);
        } else {
            minimize(window);
        }
    }

    /** 离开世界等场景：无确认地关闭所有窗口。 */
    static void closeAllNow() {
        for (DesktopWindow window : new ArrayList<>(stack.all())) {
            window.closeNow();
        }
        focused = null;
        notifyChanged();
    }

    // ------------------------------------------------------------ 查询

    static List<DesktopWindow> windows() {
        return stack.all();
    }

    /** 最近聚焦在前，任务栏预览用。 */
    static List<DesktopWindow> windowsFrontToBack() {
        List<DesktopWindow> ordered = new ArrayList<>(stack.zOrder());
        Collections.reverse(ordered);
        return ordered;
    }

    static List<DesktopWindow> windows(DesktopWindowKind kind) {
        if (kind == null) {
            return List.of();
        }
        List<DesktopWindow> result = new ArrayList<>();
        for (DesktopWindow window : stack.all()) {
            if (window.kind() == kind) {
                result.add(window);
            }
        }
        return result;
    }

    /** 任务栏模型：每个应用一个分组，分组内部按前到后排列。 */
    static List<DesktopTaskbarModel.Group> taskbarGroups() {
        return DesktopTaskbarModel.groups(windowsFrontToBack());
    }

    static DesktopTaskbarModel.Group taskbarGroup(DesktopWindowKind app) {
        return DesktopTaskbarModel.group(app, windowsFrontToBack());
    }

    /** 按实例名找回真实窗口；预览点击不依赖渲染时的数组下标。 */
    static DesktopWindow byInstanceId(String instanceId) {
        if (instanceId == null || instanceId.isBlank()) {
            return null;
        }
        for (DesktopWindow window : stack.all()) {
            if (instanceId.equals(window.instanceId())) {
                return window;
            }
        }
        return null;
    }

    static int count(DesktopWindowKind kind) {
        return windows(kind).size();
    }

    static DesktopWindow focused() {
        return focused != null && focused.isOpen() ? focused : null;
    }

    static DesktopWindow focused(DesktopWindowKind kind) {
        if (focused != null && focused.isOpen() && focused.kind() == kind) {
            return focused;
        }
        for (DesktopWindow window : windowsFrontToBack()) {
            if (window.kind() == kind && !window.isMinimized()) {
                return window;
            }
        }
        return null;
    }

    static boolean isAnyShowing(DesktopWindowKind kind) {
        for (DesktopWindow window : windows(kind)) {
            if (!window.isMinimized()) {
                return true;
            }
        }
        return false;
    }

    static boolean hasWindows() {
        return !stack.isEmpty();
    }

    /**
     * 屏幕坐标命中的最上层窗口；任务栏拦截层把点击转交给窗口时使用。
     *
     * <p>与 AUI 的文档命中一致：窗口文档只有窗口自身（或顶层模态）接收指针，
     * 空白区域不属于任何窗口。
     */
    static DesktopWindow windowAt(Position screenPosition) {
        if (screenPosition == null) {
            return null;
        }
        for (DesktopWindow window : windowsFrontToBack()) {
            if (window.isMinimized() || !window.isOpen()) {
                continue;
            }
            Document doc = window.document();
            if (doc == null) {
                continue;
            }
            Element hit = doc.hitTest(doc.screenToDocumentPosition(screenPosition));
            if (hit != null) {
                return window;
            }
        }
        return null;
    }

    /** 当前鼠标下的窗口缩放/按钮光标类型；无匹配返回 null。 */
    static String resolveCursorKind(Position screenPosition) {
        if (screenPosition == null) {
            return null;
        }
        for (DesktopWindow window : windowsFrontToBack()) {
            if (window.isMinimized()) {
                continue;
            }
            String kind = window.cursorKindAt(screenPosition);
            if (kind != null) {
                return kind;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ 内部

    private static void focusTopVisible() {
        if (adjustingFocus) {
            return;
        }
        adjustingFocus = true;
        try {
            for (DesktopWindow window : windowsFrontToBack()) {
                if (!window.isClosed() && !window.isMinimized()) {
                    focus(window);
                    return;
                }
            }
        } finally {
            adjustingFocus = false;
        }
    }

    private static void applyZOrder() {
        for (DesktopWindow window : stack.zOrder()) {
            window.applyZ(stack.zOf(window));
        }
    }

    private static void installViewportHook() {
        if (viewportHookInstalled) {
            return;
        }
        viewportHookInstalled = true;
        Window.window.addEventListener("resize", event -> adaptAll());
    }

    private static void adaptAll() {
        for (DesktopWindow window : stack.all()) {
            window.adaptToViewport();
        }
    }

    static void setChangeListener(Runnable listener) {
        changeListener = listener;
    }

    static void notifyChanged() {
        Runnable listener = changeListener;
        if (listener != null) {
            listener.run();
        }
    }
}
