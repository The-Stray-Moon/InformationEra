package cc.sighs.informationera.client;

import java.util.EnumMap;
import java.util.Map;

/**
 * 任务栏每 tick 重算的可视状态快照。
 *
 * <p>任务栏的按钮显隐、焦点/最小化、窗口数、文案和整组位置都来自当前环境，但绝大多数
 * tick 里它们没有变化。快照把“上一次写进 DOM 的值”记下来，调用方只在返回 true 时写；
 * 语言切换会得到新的文案字符串、窗口数量变化会得到新的 count，因此不会被吞掉。
 */
final class TaskbarVisualState {

    record Button(boolean visible, boolean active, boolean minimized, int count) {
    }

    private final Map<DesktopWindowKind, Button> buttons = new EnumMap<>(DesktopWindowKind.class);
    private final Map<DesktopWindowKind, String> labels = new EnumMap<>(DesktopWindowKind.class);
    private int badgeCount = Integer.MIN_VALUE;
    private boolean badgeVisible;
    private double left = Double.NaN;
    private double bottom = Double.NaN;

    /** @return 按钮状态与上次不同时为 true；首次调用返回 true。 */
    boolean updateButton(DesktopWindowKind app, Button state) {
        if (app == null || state == null) {
            return false;
        }
        return !state.equals(buttons.put(app, state));
    }

    /** @return 文案与上次不同时为 true；首次调用返回 true。 */
    boolean updateLabel(DesktopWindowKind app, String label) {
        if (app == null || label == null) {
            return false;
        }
        return !label.equals(labels.put(app, label));
    }

    /** @return 徽标数量或显隐与上次不同时为 true。 */
    boolean updateBadge(int count, boolean visible) {
        if (count == badgeCount && visible == badgeVisible) {
            return false;
        }
        badgeCount = count;
        badgeVisible = visible;
        return true;
    }

    /** @return 整组位置与上次不同时为 true；首次调用返回 true。 */
    boolean updatePosition(double left, double bottom) {
        if (Double.compare(left, this.left) == 0 && Double.compare(bottom, this.bottom) == 0) {
            return false;
        }
        this.left = left;
        this.bottom = bottom;
        return true;
    }
}
