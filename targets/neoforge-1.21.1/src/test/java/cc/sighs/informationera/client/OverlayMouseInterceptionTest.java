package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全屏 Overlay 页面必须开启 AUI 原生鼠标拦截，并让页面根退出命中，
 * 否则窗口外的容器槽位会被整页吞掉。根规则必须留在各自页面，不能写进共享样式表；
 * 非全屏 Overlay（工作台、任务栏触发层）不应误加拦截。
 */
public class OverlayMouseInterceptionTest {

    private static final String SCREENS = "assets/apricityui/apricity/screens/";
    private static final String OVERLAYS = "assets/apricityui/apricity/overlays/";

    private static final List<String> INTERCEPTING_OVERLAY_PAGES = List.of(
            SCREENS + "file-explorer.html",
            SCREENS + "path-rules.html",
            SCREENS + "settings.html",
            SCREENS + "disk-settings.html",
            SCREENS + "share.html",
            SCREENS + "guide.html",
            SCREENS + "start-menu.html");

    private static final List<String> NON_INTERCEPTING_PAGES = List.of(
            SCREENS + "workbench.html",
            OVERLAYS + "file-explorer-trigger.html");

    private static final String SHARED_CSS = "assets/apricityui/apricity/styles/file-explorer.css";

    private static final Pattern META_TAG = Pattern.compile("<meta\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern META_NAME = Pattern.compile(
            "\\bname\\s*=\\s*[\"']aui-mouse-events[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern META_INTERCEPT = Pattern.compile(
            "\\bcontent\\s*=\\s*[\"']intercept[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern STYLE_BLOCK = Pattern.compile(
            "<style\\b[^>]*>(.*?)</style>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern CSS_RULE = Pattern.compile("([^{}]+)\\{([^{}]*)\\}");
    private static final Pattern POINTER_EVENTS_NONE = Pattern.compile(
            "\\bpointer-events\\s*:\\s*none\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML_INLINE_POINTER_EVENTS_NONE = Pattern.compile(
            "<html\\b[^>]*\\bstyle\\s*=\\s*[\"'][^\"']*\\bpointer-events\\s*:\\s*none\\b[^\"']*[\"'][^>]*>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern CSS_COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);

    @Test
    public void overlayPagesDeclareNativeInterceptionAndScopedRootPenetration() throws Exception {
        for (String page : INTERCEPTING_OVERLAY_PAGES) {
            String html = readResource(page);
            assertNotNull(html, "missing resource " + page);

            assertTrue(hasInterceptMeta(html),
                    page + " must declare <meta name=\"aui-mouse-events\" content=\"intercept\">");
            assertTrue(disablesPointerEventsOnHtmlRoot(html),
                    page + " must make its own html root ignore pointer events");
        }
    }

    @Test
    public void nonOverlayPagesDoNotSwallowNativeInput() throws Exception {
        for (String page : NON_INTERCEPTING_PAGES) {
            String html = readResource(page);
            assertNotNull(html, "missing resource " + page);

            assertFalse(hasInterceptMeta(html),
                    page + " must not declare a page-wide aui-mouse-events intercept");
        }
    }

    @Test
    public void rootPointerEventsRuleStaysPageScoped() throws Exception {
        String css = readResource(SHARED_CSS);
        assertNotNull(css, "missing resource " + SHARED_CSS);

        assertFalse(hasHtmlPointerEventsNoneRule(stripComments(css)),
                "html { pointer-events: none } must stay in each overlay page, not the shared stylesheet");
    }

    private static boolean hasInterceptMeta(String html) {
        Matcher tags = META_TAG.matcher(html);
        while (tags.find()) {
            String tag = tags.group();
            if (META_NAME.matcher(tag).find() && META_INTERCEPT.matcher(tag).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean disablesPointerEventsOnHtmlRoot(String html) {
        if (HTML_INLINE_POINTER_EVENTS_NONE.matcher(html).find()) {
            return true;
        }
        Matcher styles = STYLE_BLOCK.matcher(html);
        while (styles.find()) {
            if (hasHtmlPointerEventsNoneRule(stripComments(styles.group(1)))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasHtmlPointerEventsNoneRule(String css) {
        Matcher rules = CSS_RULE.matcher(css);
        while (rules.find()) {
            if (!targetsHtml(rules.group(1))) {
                continue;
            }
            if (POINTER_EVENTS_NONE.matcher(rules.group(2)).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean targetsHtml(String selectors) {
        for (String selector : selectors.split(",")) {
            if (selector.trim().toLowerCase(Locale.ROOT).equals("html")) {
                return true;
            }
        }
        return false;
    }

    private static String stripComments(String css) {
        return CSS_COMMENT.matcher(css).replaceAll("");
    }

    private static String readResource(String classpath) throws Exception {
        try (InputStream stream = OverlayMouseInterceptionTest.class.getClassLoader()
                .getResourceAsStream(classpath)) {
            return stream == null ? null : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
