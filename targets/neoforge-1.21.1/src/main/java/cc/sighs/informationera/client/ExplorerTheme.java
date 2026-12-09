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

    private ExplorerTheme() {}

    static void updateSwitcher(Document taskbar, boolean visible) {
        if (!visible) {
            if (switcher != null) {
                switcher.remove();
                switcher = null;
            }
            return;
        }
        if (switcher != null) {
            keepInTaskbarGroup();
            return;
        }
        Element tag = taskbar.createElement("theme-switcher");
        // 在 Element.init 之前写入样式：ThemeSwitcher 会把它作为基础样式保留，
        // 否则它会自带 right:18px/bottom:18px 的 fixed 定位，脱离任务栏组。
        tag.setAttribute("style", GROUP_BUTTON_STYLE);
        switcher = Element.init(tag);
        switcher.addEventListener(ThemeSwitcher.THEME_CHANGE_EVENT, event -> {
            sheets = taskbar.head.children.stream().filter(e -> e.hasAttribute(MARK))
                    .map(e -> e.getAttribute("href")).toList();
            scopes = taskbar.body.getClassNames().stream().filter(n -> n.endsWith("-theme")).toList();
            for (FileExplorerController window : FileExplorerWindow.getWindows()) apply(window.document());
            PathRulesController.applyTheme();
            SettingsWindowController.applyTheme();
            GuideWindowController.applyTheme();
            DiskSettingsWindowController.applyTheme();
            ShareWindowController.applyTheme();
            GeneratorPanelWindowController.applyTheme();
            FileExplorerTrigger.invalidateTaskbarGeometry();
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

    static void apply(Document window) {
        if (sheets.isEmpty() || scopes.isEmpty()) return;
        List<Element> previous = window.head.children.stream().filter(e -> e.hasAttribute(MARK)).toList();
        if (!previous.stream().map(e -> e.getAttribute("href")).toList().equals(sheets)) {
            for (String href : sheets) {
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
        for (String scope : scopes) window.body.getClassList().add(scope);
    }
}
