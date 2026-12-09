package cc.sighs.informationera.client;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 任务栏的应用分组模型：任务栏按钮与预览都只按应用的规范分组键
 * （{@link DesktopWindowKind#taskbarApp()}）取实例。
 *
 * <p>这里不读取 DOM，也不接受“全局窗口列表”让渲染层自己猜类型。入参按前到后排列，
 * {@link #groups(List)} 按应用枚举顺序输出每个非空分组；分组内部的窗口保持前到后顺序，
 * 因此第一个就是该应用最近的实例。共享窗口并入资源管理器分组，不再单独成组。
 */
final class DesktopTaskbarModel {

    /** 点击任务栏应用按钮时执行的动作；由 {@link FileExplorerTrigger} 落地。 */
    enum Activation {
        /** 该应用没有窗口：打开一个新的默认实例。 */
        OPEN_DEFAULT,
        /** 所有实例都已最小化：恢复最近的实例并聚焦。 */
        RESTORE,
        /** 有可见实例：显示该应用自己的预览，由玩家选择实例。 */
        SHOW_PREVIEW
    }

    private DesktopTaskbarModel() {
    }

    /** 一个应用的全部实例；不混入其它应用。 */
    record Group(DesktopWindowKind app, List<DesktopWindow> windows) {

        Group {
            windows = List.copyOf(windows);
        }

        boolean isEmpty() {
            return windows.isEmpty();
        }

        int count() {
            return windows.size();
        }

        /** 该应用自己的最近实例；没有窗口时为 null。 */
        DesktopWindow mostRecent() {
            return windows.isEmpty() ? null : windows.get(0);
        }

        boolean allMinimized() {
            if (windows.isEmpty()) {
                return false;
            }
            for (DesktopWindow window : windows) {
                if (!window.isMinimized()) {
                    return false;
                }
            }
            return true;
        }

        boolean anyVisible() {
            for (DesktopWindow window : windows) {
                if (!window.isMinimized()) {
                    return true;
                }
            }
            return false;
        }

        /** 该应用当前真正持有焦点的实例。 */
        DesktopWindow focused() {
            for (DesktopWindow window : windows) {
                if (window.isFocused() && !window.isMinimized()) {
                    return window;
                }
            }
            return null;
        }
    }

    static List<Group> groups(List<DesktopWindow> frontToBack) {
        if (frontToBack == null || frontToBack.isEmpty()) {
            return List.of();
        }
        Map<DesktopWindowKind, List<DesktopWindow>> byApp = new EnumMap<>(DesktopWindowKind.class);
        for (DesktopWindow window : frontToBack) {
            if (window == null || window.isClosed()) {
                continue;
            }
            byApp.computeIfAbsent(window.kind().taskbarApp(), key -> new ArrayList<>()).add(window);
        }
        List<Group> groups = new ArrayList<>(byApp.size());
        for (DesktopWindowKind app : DesktopWindowKind.values()) {
            // 每个应用只有一个规范分组；SHARE 等并入其它应用的种类不再单独出按钮。
            if (app.taskbarApp() != app) {
                continue;
            }
            List<DesktopWindow> windows = byApp.get(app);
            if (windows != null && !windows.isEmpty()) {
                groups.add(new Group(app, windows));
            }
        }
        return List.copyOf(groups);
    }

    /** 只取一个应用的规范分组；预览渲染走这里，绝不做跨应用过滤后再猜类型。 */
    static Group group(DesktopWindowKind app, List<DesktopWindow> frontToBack) {
        if (app == null) {
            return new Group(null, List.of());
        }
        DesktopWindowKind bucket = app.taskbarApp();
        List<DesktopWindow> windows = new ArrayList<>();
        if (frontToBack != null) {
            for (DesktopWindow window : frontToBack) {
                if (window != null && !window.isClosed() && window.kind().taskbarApp() == bucket) {
                    windows.add(window);
                }
            }
        }
        return new Group(bucket, windows);
    }

    static Activation activation(Group group) {
        if (group == null || group.isEmpty()) {
            return Activation.OPEN_DEFAULT;
        }
        if (group.allMinimized()) {
            return Activation.RESTORE;
        }
        return Activation.SHOW_PREVIEW;
    }
}
