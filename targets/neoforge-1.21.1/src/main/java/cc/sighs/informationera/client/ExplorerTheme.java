package cc.sighs.informationera.client;

import com.sighs.apricityui.element.ThemeSwitcher;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

import java.util.List;

final class ExplorerTheme {
    private static final String MARK = "data-theme-css";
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
        if (switcher != null) return;
        Element tag = taskbar.createElement("theme-switcher");
        tag.setAttribute("style", "position:fixed;right:8px;bottom:8px;pointer-events:auto;");
        switcher = Element.init(tag);
        switcher.addEventListener(ThemeSwitcher.THEME_CHANGE_EVENT, event -> {
            sheets = taskbar.head.children.stream().filter(e -> e.hasAttribute(MARK))
                    .map(e -> e.getAttribute("href")).toList();
            scopes = taskbar.body.getClassNames().stream().filter(n -> n.endsWith("-theme")).toList();
            for (FileExplorerController window : FileExplorerWindow.getWindows()) apply(window.document());
            PathRulesController.applyTheme();
        });
        taskbar.body.appendChild(switcher);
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
