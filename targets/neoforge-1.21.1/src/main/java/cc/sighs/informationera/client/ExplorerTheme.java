package cc.sighs.informationera.client;

import com.sighs.apricityui.element.ThemeSwitcher;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.init.Window;
import com.sighs.apricityui.loader.ClientLoader;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

final class ExplorerTheme {
    private static final String MARK = "data-theme-css";
    /** AUI 主题示例使用的 localStorage 持久化位置；主题完整状态而不是只存一个 id。 */
    private static final String THEME_STORE_KEY = "informationera-theme";
    private static final String THEME_STORE_VERSION = "v1";
    private static final String THEME_RESOURCE_ROOT = "apricityui/theme/";
    private static final String THEME_HREF_ROOT = "/apricityui/theme/";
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
        // 世界重进/资源重载会换掉任务栏文档；旧按钮不能继续挂在旧文档上。
        if (switcher != null && switcher.getOwnerDocument() != taskbar) {
            switcher = null;
            switcherLabelVersion = -1;
        }
        boolean forcedDefault = normalizeDisabledTheme(taskbar);
        boolean restored = false;
        if (!forcedDefault && sheets.isEmpty() && scopes.isEmpty()) {
            restored = restoreSavedTheme(taskbar);
        }
        if (forcedDefault || (!restored && (sheets.isEmpty() || scopes.isEmpty()))) {
            captureTheme(taskbar);
            if (forcedDefault) {
                reapplyAllWindows();
            }
        }
        // 新任务栏/新世界先套用当前全局主题；正常首帧已经是该主题时这是无操作。
        if (switcher == null && !sheets.isEmpty() && !scopes.isEmpty()) {
            applyTheme(taskbar, sheets, scopes);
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
                persistTheme();
                return;
            }
            captureTheme(taskbar);
            reapplyAllWindows();
            persistTheme();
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
     * 恢复 AUI localStorage 中保存的最近全局主题。只接受本项目主题目录中真实存在、
     * 且未禁用的完整表/作用域组合；空白、损坏、禁用或不存在的值一律回退默认主题。
     */
    private static boolean restoreSavedTheme(Document taskbar) {
        String raw;
        try {
            raw = Window.window.getLocalStorage().getItem(THEME_STORE_KEY);
        } catch (RuntimeException ignored) {
            return false;
        }
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String[] parts = raw.split("\\|", -1);
        if (parts.length != 4 || !THEME_STORE_VERSION.equals(parts[0])) {
            return false;
        }
        List<String> savedScopes = splitThemeList(parts[2]);
        List<String> savedSheets = splitThemeList(parts[3]);
        if (!isValidThemeState(parts[1], savedScopes, savedSheets)) {
            return false;
        }
        scopes = savedScopes;
        sheets = savedSheets;
        applyTheme(taskbar, sheets, scopes);
        return true;
    }

    /** 仅在用户实际完成换肤时写入；初始化恢复和每 tick 都不写。 */
    private static void persistTheme() {
        String id = themeIdFromScopes(scopes);
        if (!isValidThemeState(id, scopes, sheets)) {
            return;
        }
        String encoded = THEME_STORE_VERSION + "|" + id + "|"
                + String.join(",", scopes) + "|" + String.join(",", sheets);
        try {
            var storage = Window.window.getLocalStorage();
            if (!encoded.equals(storage.getItem(THEME_STORE_KEY))) {
                storage.setItem(THEME_STORE_KEY, encoded);
            }
        } catch (RuntimeException ignored) {
            // 存储不可用时只保留本次会话的主题。
        }
    }

    private static List<String> splitThemeList(String raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        return List.of(raw.split(",", -1));
    }

    private static String themeIdFromScopes(List<String> themeScopes) {
        if (themeScopes == null || themeScopes.isEmpty()) {
            return "";
        }
        String scope = themeScopes.get(themeScopes.size() - 1);
        return scope.endsWith("-theme") ? scope.substring(0, scope.length() - "-theme".length()) : "";
    }

    private static boolean isValidThemeState(String id, List<String> themeScopes, List<String> themeSheets) {
        if (id == null || id.isBlank() || ThemeDisabler.isDisabledId(id)) {
            return false;
        }
        if (themeScopes == null || themeSheets == null
                || themeScopes.isEmpty() || themeScopes.size() != themeSheets.size()) {
            return false;
        }
        for (int i = 0; i < themeScopes.size(); i++) {
            String scope = themeScopes.get(i);
            String sheet = themeSheets.get(i);
            if (scope == null || !scope.endsWith("-theme")) {
                return false;
            }
            String scopeId = scope.substring(0, scope.length() - "-theme".length());
            if (scopeId.isBlank() || ThemeDisabler.isDisabledId(scopeId)) {
                return false;
            }
            String expectedHref = THEME_HREF_ROOT + scopeId + "/" + scopeId + ".css";
            if (!expectedHref.equals(sheet) || !themeResourceExists(scopeId)) {
                return false;
            }
        }
        return themeIdFromScopes(themeScopes).equals(id) && themeResourceExists(id);
    }

    private static boolean themeResourceExists(String id) {
        if (id == null || id.isBlank() || id.contains("/") || id.contains("\\")) {
            return false;
        }
        try (InputStream stream = ClientLoader.getResourceStream(
                THEME_RESOURCE_ROOT + id + "/" + id + ".css")) {
            return stream != null;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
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
