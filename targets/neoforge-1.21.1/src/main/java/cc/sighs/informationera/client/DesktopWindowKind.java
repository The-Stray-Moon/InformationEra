package cc.sighs.informationera.client;

/**
 * 本模组所有桌面窗口的应用种类、默认几何与实例策略。
 *
 * <p>这里的 {@link #id()} 就是任务栏的应用分组键：同一应用的所有窗口共享一个任务栏按钮，
 * 预览只列该应用的实例。{@link #singleton()} 为真时同一时刻至多一个实例，再次打开应
 * 聚焦/恢复已有窗口；资源管理器与路径规则允许多开，每次明确打开创建独立实例。
 *
 * <p>默认尺寸用于第一次打开；之后从 {@code config/informationera-window.json} 恢复。
 * 最小尺寸只约束手动拖动缩放，视口比它还小时仍以视口为准。
 *
 * <p>{@link #WORKBENCH} 是任务栏上的真实 Screen 应用，不创建 {@link DesktopWindow}：
 * 它的应用分组永远为空，因此任务栏点击固定走「打开默认实例」（原生工作台 Screen），
 * 也不会出现在窗口预览里。其余种类仍是受 {@link DesktopWindowManager} 管理的窗口。
 */
enum DesktopWindowKind {

    EXPLORER("explorer", "informationera.fe.title", 980, 600, 480, 320, false),
    WORKBENCH("workbench", "informationera.workbench.title", 720, 520, 420, 320, true),
    START_MENU("start-menu", "informationera.start.title", 760, 560, 420, 340, true),
    PATH_RULES("rules", "informationera.rules.window_title", 1120, 700, 520, 360, false),
    SETTINGS("settings", "informationera.settings.title", 680, 600, 420, 360, true),
    GUIDE("guide", "informationera.guide.title", 960, 640, 560, 380, true),
    DISK_SETTINGS("disk-settings", "informationera.disk_settings.title", 680, 600, 420, 360, true),
    SHARE("share", "informationera.share.title", 900, 620, 640, 420, true);

    private final String id;
    private final String titleKey;
    private final double preferredWidth;
    private final double preferredHeight;
    private final double minWidth;
    private final double minHeight;
    private final boolean singleton;

    DesktopWindowKind(String id, String titleKey, double preferredWidth, double preferredHeight,
                      double minWidth, double minHeight, boolean singleton) {
        this.id = id;
        this.titleKey = titleKey;
        this.preferredWidth = preferredWidth;
        this.preferredHeight = preferredHeight;
        this.minWidth = minWidth;
        this.minHeight = minHeight;
        this.singleton = singleton;
    }

    String id() {
        return id;
    }

    /**
     * 任务栏应用分组键；一个应用只有一个按钮和一个预览列表。
     *
     * <p>共享窗口没有独立的任务栏按钮：它并入资源管理器分组，从资源管理器的
     * “共享…”入口打开，最小化/恢复/预览都由资源管理器按钮统一驱动。
     */
    DesktopWindowKind taskbarApp() {
        return this == SHARE ? EXPLORER : this;
    }

    String appId() {
        return taskbarApp().id;
    }

    String titleKey() {
        return titleKey;
    }

    String title() {
        return FileExplorerText.t(titleKey);
    }

    double preferredWidth() {
        return preferredWidth;
    }

    double preferredHeight() {
        return preferredHeight;
    }

    double minWidth() {
        return minWidth;
    }

    double minHeight() {
        return minHeight;
    }

    boolean singleton() {
        return singleton;
    }

    /** 持久化槽位：每种窗口一条记录，扩展窗口只需新增一个枚举值。 */
    String geometrySlot() {
        return id;
    }

    /**
     * 几何是否由窗口服务落盘。
     *
     * <p>资源管理器允许多开，几何写入由它自己的「最近调整过几何的窗口」规则决定，
     * 避免关闭旧窗口覆盖玩家刚调好的位置；其余种类都由窗口服务直接保存。
     */
    boolean persistsGeometry() {
        return this != EXPLORER;
    }

    static DesktopWindowKind byId(String id) {
        if (id == null) {
            return null;
        }
        for (DesktopWindowKind kind : values()) {
            if (kind.id.equals(id)) {
                return kind;
            }
        }
        return null;
    }
}
