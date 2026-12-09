package cc.sighs.informationera.client;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 窗口层叠顺序的纯逻辑：注册顺序 + 从后到前的 z 顺序。
 *
 * <p>不涉及 DOM，可直接独立验证。z 值由后到前的下标推导，而不是无限自增：
 * 每次聚焦重排后所有窗口得到稳定、可比的值，窗口很多时也不会把任务栏盖住。
 * 任务栏 Overlay 固定在 {@link #TASKBAR_Z}，窗口层最高只到它下面。
 */
final class WindowStack<T> {

    /** 窗口层的起始深度；低于任务栏 Overlay（1000）。 */
    static final int BASE_Z = 600;
    static final int Z_STEP = 4;
    static final int TASKBAR_Z = 1000;

    private final List<T> windows = new ArrayList<>();
    private final List<T> order = new ArrayList<>();

    /** 注册窗口，放到最上层。 */
    void add(T window) {
        if (window == null || windows.contains(window)) {
            return;
        }
        windows.add(window);
        order.add(window);
    }

    boolean remove(T window) {
        boolean known = windows.remove(window);
        order.remove(window);
        return known;
    }

    boolean contains(T window) {
        return windows.contains(window);
    }

    /** 把已有窗口移到最上层；未注册返回 false。 */
    boolean raise(T window) {
        if (!order.remove(window)) {
            return false;
        }
        order.add(window);
        return true;
    }

    /** 注册顺序（通常用作创建顺序）。 */
    List<T> all() {
        return Collections.unmodifiableList(new ArrayList<>(windows));
    }

    /** 从后到前（最后一项最上层）。 */
    List<T> zOrder() {
        return Collections.unmodifiableList(new ArrayList<>(order));
    }

    T top() {
        return order.isEmpty() ? null : order.get(order.size() - 1);
    }

    int zOf(T window) {
        int index = order.indexOf(window);
        if (index < 0) {
            return BASE_Z;
        }
        int value = BASE_Z + index * Z_STEP;
        return Math.min(value, TASKBAR_Z - Z_STEP);
    }

    boolean isEmpty() {
        return order.isEmpty();
    }

    int size() {
        return order.size();
    }
}
