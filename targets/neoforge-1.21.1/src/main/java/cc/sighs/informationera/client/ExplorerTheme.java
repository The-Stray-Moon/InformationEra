package cc.sighs.informationera.client;

import com.sighs.apricityui.element.ThemeSwitcher;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

import java.util.List;

final class ExplorerTheme {
    private static final String MARK = "data-theme-css";
    /** 与另外四个任务栏按钮一致的组内尺寸；position:relative 让整组布局负责定位。 */
    private static final String GROUP_BUTTON_STYLE =
            "position:relative;width:44px;height:44px;min-width:44px;min-height:44px;"
                    + "box-sizing:border-box;display:flex;align-items:center;justify-content:center;"
                    + "padding:0;z-index:40;cursor:pointer;overflow:hidden;flex:0 0 44px;";
    private static Element switcher;
    private static List<String> sheets = List.of();
    private static List<String> scopes = List.of();
    private static int switcherLabelVersion = -1;

    private ExplorerTheme() {}

    static void updateSwitcher(Document taskbar, boolean visible) {
        if (!visible) {
            if (switcher != null) {
                switcher.remove();
                switcher = null;
            }
            return;
        }
        boolean forcedDefault = normalizeDisabledTheme(taskbar);
        if (forcedDefault || sheets.isEmpty() || scopes.isEmpty()) {
            captureTheme(taskbar);
            if (forcedDefault) {
                reapplyAllWindows();
            }
        }
        if (switcher != null) {
            keepInTaskbarGroup();
            syncSwitcherLabels();
            return;
        }
        Element tag = taskbar.createElement("theme-switcher");
        // 在 Element.init 之前写入样式：ThemeSwitcher 会把它作为基础样式保留，
        // 否则它会自带 right:18px/bottom:18px 的 fixed 定位，脱离任务栏组。
        tag.setAttribute("style", GROUP_BUTTON_STYLE);
        switcher = Element.init(tag);
        switcherLabelVersion = -1;
        syncSwitcherLabels();
        // AUI 的 ThemeSwitcher 在内部 click 监听里同步生成面板；外部监听随后执行，
        // 这时给每一行补上完整名称的 title/aria-label，截断时也能看到全名。
        switcher.addEventListener("click", event -> annotateThemeRows(taskbar));
        switcher.addEventListener(ThemeSwitcher.THEME_CHANGE_EVENT, event -> {
            if (normalizeDisabledTheme(taskbar)) {
                captureTheme(taskbar);
                reapplyAllWindows();
                return;
            }
            captureTheme(taskbar);
            reapplyAllWindows();
        });
        Element group = taskbar.getElementById("fe-taskbar-group");
        if (group != null) {
            group.appendChild(switcher);
        } else {
            taskbar.body.appendChild(switcher);
        }
    }

    /**
     * ThemeSwitcher 自带左键拖动：拖动后它会把自己改成 fixed 定位，脱离任务栏组。
     * 这里把位置样式拉回组内布局，保证五个按钮始终在同一行；左键点击/主题面板不受影响。
     */
    private static void keepInTaskbarGroup() {
        if (switcher == null) {
            return;
        }
        String style = switcher.getAttribute("style");
        if (style != null && style.contains("position:fixed")) {
            switcher.setAttribute("style", GROUP_BUTTON_STYLE);
        }
    }

    /** 皮肤按钮没有可见文字，补上随语言切换的无障碍名称与悬浮提示。 */
    private static void syncSwitcherLabels() {
        if (switcher == null) {
            return;
        }
        int version = ExplorerKeywordIndex.languageVersion();
        if (version == switcherLabelVersion) {
            return;
        }
        switcherLabelVersion = version;
        String label = FileExplorerText.t("informationera.fe.theme_switcher");
        String hint = FileExplorerText.t("informationera.fe.theme_switcher_hint");
        switcher.setAttribute("aria-label", label);
        switcher.setAttribute("title", hint);
    }

    /** 面板行由 AUI 动态生成，名称/ID 较长时会被省略号截断；用 title 补全。 */
    private static void annotateThemeRows(Document taskbar) {
        for (Element row : taskbar.querySelectorAll(".aui-theme-switcher-panel .aui-theme-switcher-row")) {
            String id = row.getAttribute("data-theme-id");
            String name = "";
            for (Element child : row.getChildren()) {
                if (!child.getClassList().contains("menu-shortcut")) {
                    name = child.getTextContent();
                    break;
                }
            }
            if (name == null || name.isBlank()) {
                continue;
            }
            String full = id == null || id.isBlank() ? name : name + " · " + id;
            row.setAttribute("title", full);
            row.setAttribute("aria-label", full);
        }
    }

    static void apply(Document window) {
        hideUnopenedDialogs(window);
        normalizeDisabledTheme(window);
        if (sheets.stream().anyMatch(ThemeDisabler::isDisabledHref)
                || scopes.stream().anyMatch(ThemeDisabler::isDisabledScope)) {
            sheets = List.of(ThemeDisabler.DEFAULT_THEME_HREF);
            scopes = List.of(ThemeDisabler.DEFAULT_THEME_SCOPE);
        }
        if (sheets.isEmpty() || scopes.isEmpty()) return;
        applyTheme(window, sheets, scopes);
    }

    /**
     * 固定使用默认皮肤（工作台）：只写工作台自己的文档，不读取也不修改全局主题状态。
     * 全局主题切换时 {@link #reapplyAllWindows()} 不会调用这里，因此文档只在创建时写一次。
     */
    static void applyDefault(Document window) {
        hideUnopenedDialogs(window);
        applyTheme(window, List.of(ThemeDisabler.DEFAULT_THEME_HREF),
                List.of(ThemeDisabler.DEFAULT_THEME_SCOPE));
    }

    private static void applyTheme(Document window, List<String> themeSheets, List<String> themeScopes) {
        List<Element> previous = window.head.children.stream().filter(e -> e.hasAttribute(MARK)).toList();
        if (!previous.stream().map(e -> e.getAttribute("href")).toList().equals(themeSheets)) {
            for (String href : themeSheets) {
                Element link = Element.init(window.createElement("link"));
                link.setAttribute("rel", "stylesheet");
                link.setAttribute(MARK, "1");
                link.setAttribute("href", href);
                if (previous.isEmpty()) window.head.appendChild(link);
                else window.head.insertBefore(link, previous.get(0));
            }
            previous.forEach(Element::remove);
        }
        String[] old = window.body.getClassNames().stream().filter(n -> n.endsWith("-theme")).toArray(String[]::new);
        window.body.getClassList().remove(old);
        for (String scope : themeScopes) window.body.getClassList().add(scope);
    }

    private static void captureTheme(Document taskbar) {
        sheets = taskbar.head.children.stream().filter(e -> e.hasAttribute(MARK))
                .map(e -> e.getAttribute("href")).toList();
        scopes = taskbar.body.getClassNames().stream().filter(n -> n.endsWith("-theme")).toList();
    }

    /**
     * 已禁用主题可能来自旧配置/存档或手工写入的页面类名。把文档的主题表和主题作用域
     * 一起回退到默认主题；只改类名会留下旧 CSS，只改表会留下旧装饰类。
     */
    private static boolean normalizeDisabledTheme(Document document) {
        if (document == null || document.body == null || document.head == null) {
            return false;
        }
        boolean disabledScope = document.body.getClassNames().stream()
                .anyMatch(ThemeDisabler::isDisabledScope);
        boolean disabledHref = document.head.children.stream()
                .filter(e -> e.hasAttribute(MARK))
                .map(e -> e.getAttribute("href"))
                .anyMatch(ThemeDisabler::isDisabledHref);
        if (!disabledScope && !disabledHref) {
            return false;
        }
        String[] oldScopes = document.body.getClassNames().stream()
                .filter(n -> n.endsWith("-theme")).toArray(String[]::new);
        document.body.getClassList().remove(oldScopes);
        document.body.getClassList().add(ThemeDisabler.DEFAULT_THEME_SCOPE);
        for (Element link : document.head.children) {
            if (link.hasAttribute(MARK)) {
                link.setAttribute("href", ThemeDisabler.DEFAULT_THEME_HREF);
            }
        }
        return true;
    }

    private static void reapplyAllWindows() {
        for (FileExplorerController window : FileExplorerWindow.getWindows()) apply(window.document());
        StartMenuController.applyTheme();
        PathRulesController.applyTheme();
        SettingsWindowController.applyTheme();
        GuideWindowController.applyTheme();
        DiskSettingsWindowController.applyTheme();
        ShareWindowController.applyTheme();
        GeneratorPanelWindowController.applyTheme();
        FileExplorerTrigger.invalidateTaskbarGeometry();
    }

    /**
     * 主题的 {@code .modal} 常带 {@code display:flex}，会盖过项目 CSS 给未打开弹窗的
     * {@code display:none}，让它们以默认尺寸浮在页面左上角。应用内的弹窗打开时都由
     * Java 写内联 {@code display:flex}，内联样式优先于任何主题规则，所以在文档创建/
     * 换肤时把这类弹窗的初始显示内联为 none 即可，既通用又不需要逐主题打补丁。
     *
     * <p>由 {@code .modal-backdrop} 背板控制显隐的弹窗（分享窗口）不在这里处理：
     * 它们的 {@code .modal} 自身没有内联 display，必须继续跟随背板的 {@code .open}。
     */
    private static void hideUnopenedDialogs(Document window) {
        for (Element element : window.querySelectorAll(".modal")) {
            if (element.closest(".modal-backdrop") != null) {
                continue;
            }
            String display = element.getInlineStylePropertyValue("display");
            if (display == null || display.isBlank()) {
                element.setInlineStyleProperty("display", "none");
            }
        }
    }
}
