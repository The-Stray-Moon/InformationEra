package cc.sighs.informationera.client;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.loader.ClientLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 使用手册窗口：静态 HTML 正文 + Java 驱动的目录/翻页/历史/搜索。
 *
 * <p>正文片段位于 AUI 资源根 {@code guide/<language>/NN-*.html}，语言由
 * {@link GuideCatalog} 按游戏语言选择（中文、英文，其他语言回退英文），这里只负责读取并塞进
 * {@code #gd-page}，不在 Java 中拼装玩法内容。搜索索引从同一份 HTML 提取，
 * 交互与键盘处理都留在这个控制器里，因此不依赖页面脚本、Rhino 或 KubeJS。
 */
public final class GuideWindowController {

    private static final String TEMPLATE = "screens/guide.html";
    private static final long SEARCH_DEBOUNCE_MS = 150L;
    private static final int SEARCH_RESULT_LIMIT = GuideSearch.DEFAULT_LIMIT;
    private static final double NARROW_WIDTH = 620.0;
    private static final Logger LOGGER = LoggerFactory.getLogger(GuideWindowController.class);

    private static Document document;
    private static Element window;
    private static Element toc;
    private static Element tocHeading;
    private static Element results;
    private static Element search;
    private static Element searchClear;
    private static Element content;
    private static Element pageContainer;
    private static Element pageIndicator;
    private static Element footerStatus;
    private static Element prevButton;
    private static Element nextButton;
    private static Element backButton;
    private static Element forwardButton;
    private static DesktopWindow windowSession;

    private static List<GuidePage> pages;
    private static final GuideHistory history = new GuideHistory();
    private static int currentPage = -1;
    private static String currentSection = "";
    private static int languageVersion = -1;
    private static String pendingQuery = "";
    private static long pendingSearchAt;
    private static String activeQuery = "";
    private static GuideTopic pendingTopic;
    private static String pendingSection = "";
    private static int pendingSectionAttempts;

    private GuideWindowController() {
    }

    public static void open() {
        if (!DesktopScreenGate.isVisible()) {
            return;
        }
        if (document != null) {
            if (windowSession != null) {
                DesktopWindowManager.restore(windowSession);
            }
            return;
        }
        openDocument(GuideTopic.HANDBOOK);
    }

    /**
     * 打开手册并定位到稳定主题。已打开或最小化时恢复并聚焦；原窗口保持打开。
     * 页面不存在的主题回首页，小节不存在时停在页顶，并记录 warning。
     */
    public static void openTopic(GuideTopic topic) {
        if (topic == null || !DesktopScreenGate.isVisible()) {
            return;
        }
        pendingTopic = null;
        if (document == null) {
            openDocument(topic);
            return;
        }
        if (windowSession != null) {
            DesktopWindowManager.restore(windowSession);
        }
        clearSearch();
        applyTopic(topic);
    }

    /**
     * 发生器面板专用：面板是独立 ApricityScreen，不能把桌面手册直接叠上去。
     * 先切到物品栏承载桌面，再打开手册；关闭手册后停留在物品栏，与原界面保持一致。
     */
    public static void openTopicFromPanel(GuideTopic topic) {
        Minecraft mc = Minecraft.getInstance();
        if (topic == null || mc.player == null || mc.level == null) {
            return;
        }
        pendingTopic = topic;
        if (!(mc.screen instanceof InventoryScreen)
                && !(mc.screen instanceof CreativeModeInventoryScreen)) {
            mc.setScreen(new InventoryScreen(mc.player));
        }
        if (DesktopScreenGate.isVisible()) {
            pendingTopic = null;
            openTopic(topic);
        }
    }

    private static void openDocument(GuideTopic initialTopic) {
        document = ApricityUI.createDocument(TEMPLATE);
        if (document == null) {
            return;
        }
        document.setReloadPersistent(true);
        ExplorerTheme.apply(document);
        window = document.getElementById("gd-window");
        toc = document.getElementById("gd-toc");
        tocHeading = document.getElementById("gd-toc-heading");
        results = document.getElementById("gd-results");
        search = document.getElementById("gd-search");
        searchClear = document.getElementById("gd-search-clear");
        content = document.getElementById("gd-content");
        pageContainer = document.getElementById("gd-page");
        pageIndicator = document.getElementById("gd-page-indicator");
        footerStatus = document.getElementById("gd-footer-status");
        prevButton = document.getElementById("gd-prev");
        nextButton = document.getElementById("gd-next");
        backButton = document.getElementById("gd-back");
        forwardButton = document.getElementById("gd-forward");
        if (window == null || toc == null || results == null || search == null
                || content == null || pageContainer == null) {
            document.remove();
            resetFields();
            return;
        }

        languageVersion = ExplorerKeywordIndex.languageVersion();
        loadPages();
        windowSession = new DesktopWindow(DesktopWindowKind.GUIDE, new DesktopWindow.Delegate() {
            @Override
            public String taskbarTitle() {
                return t("informationera.guide.title");
            }

            @Override
            public String taskbarSubtitle() {
                return currentTitle();
            }

            @Override
            public void onCloseRequested(DesktopWindow ignored) {
                close();
            }

            @Override
            public void onClosed(DesktopWindow ignored) {
                resetFields();
            }
        });
        windowSession.mount(document, window, document.getElementById("gd-titlebar"),
                document.getElementById("gd-min"), document.getElementById("gd-max"),
                document.getElementById("gd-close"));
        DesktopWindowManager.register(windowSession);

        bind();
        localizeStatic();
        renderDirectory();
        navigateTo(0, "", true);
        if (initialTopic != GuideTopic.HANDBOOK) {
            applyTopic(initialTopic);
        }
    }

    public static void close() {
        DesktopWindow session = windowSession;
        if (session != null) {
            session.closeNow();
        } else if (document != null) {
            document.remove();
            resetFields();
        }
    }

    public static boolean isOpen() {
        return document != null;
    }

    static void applyTheme() {
        if (document != null) {
            ExplorerTheme.apply(document);
        }
    }

    /** 每客户端 tick：处理搜索防抖，并在语言切换后刷新按钮与目录文案。 */
    public static void tick() {
        if (pendingTopic != null && DesktopScreenGate.isVisible()) {
            GuideTopic topic = pendingTopic;
            pendingTopic = null;
            openTopic(topic);
        }
        if (document == null || windowSession == null) {
            return;
        }
        applyNarrowLayout();
        int version = ExplorerKeywordIndex.languageVersion();
        if (version != languageVersion) {
            languageVersion = version;
            int preservedPage = currentPage;
            String preservedSection = currentSection;
            loadPages();
            localizeStatic();
            renderDirectory();
            if (preservedPage >= 0) {
                navigateTo(preservedPage, preservedSection, false);
            }
            if (!activeQuery.isEmpty()) {
                runSearch(activeQuery);
            }
            updateControls();
        }
        if (pendingSectionAttempts > 0 && !pendingSection.isEmpty()) {
            // 新窗口/首次 setInnerHTML 的页面高度会在后续帧继续增长，滚动上限也跟着变；
            // 在固定窗口内每 tick 重新对齐，最后几次会落在稳定布局上。
            if (!pageHasSection(currentPage, pendingSection)) {
                pendingSection = "";
                pendingSectionAttempts = 0;
            } else {
                scrollToSection(pendingSection, false);
                pendingSectionAttempts--;
                if (pendingSectionAttempts <= 0) {
                    pendingSection = "";
                }
            }
        }
        if (pendingSearchAt != 0L && System.currentTimeMillis() >= pendingSearchAt) {
            pendingSearchAt = 0L;
            runSearch(pendingQuery);
        }
    }

    private static void resetFields() {
        document = null;
        window = null;
        toc = null;
        tocHeading = null;
        results = null;
        search = null;
        searchClear = null;
        content = null;
        pageContainer = null;
        pageIndicator = null;
        footerStatus = null;
        prevButton = null;
        nextButton = null;
        backButton = null;
        forwardButton = null;
        windowSession = null;
        history.clear();
        currentPage = -1;
        currentSection = "";
        languageVersion = -1;
        pendingQuery = "";
        pendingSearchAt = 0L;
        activeQuery = "";
        pendingSection = "";
        pendingSectionAttempts = 0;
        pendingTopic = null;
    }

    private static void applyNarrowLayout() {
        if (window == null) {
            return;
        }
        boolean narrow = window.getClientWidth() > 0 && window.getClientWidth() < NARROW_WIDTH;
        boolean marked = window.getClassList().contains("gd-narrow");
        if (narrow == marked) {
            return;
        }
        if (narrow) {
            window.getClassList().add("gd-narrow");
        } else {
            window.getClassList().remove("gd-narrow");
        }
    }

    // ------------------------------------------------------------ 目录与翻页

    private static void renderDirectory() {
        if (toc == null || pages == null) {
            return;
        }
        StringBuilder html = new StringBuilder();
        for (int index = 0; index < pages.size(); index++) {
            GuidePage page = pages.get(index);
            html.append("<button class=\"gd-toc-item\" type=\"button\" data-guide-index=\"")
                    .append(index).append("\">")
                    .append(GuideSearch.escapeHtml(page.title()))
                    .append("</button>");
        }
        toc.setInnerHTML(html.toString());
        updateDirectorySelection();
    }

    private static void updateDirectorySelection() {
        if (toc == null) {
            return;
        }
        for (Element item : toc.querySelectorAll(".gd-toc-item")) {
            int index = parseIndex(item.getAttribute("data-guide-index"));
            if (index == currentPage) {
                item.getClassList().add("is-current");
            } else {
                item.getClassList().remove("is-current");
            }
        }
        scrollDirectoryToCurrent();
    }

    private static void scrollDirectoryToCurrent() {
        if (toc == null) {
            return;
        }
        Element current = toc.querySelector(".gd-toc-item.is-current");
        if (current == null) {
            return;
        }
        Element.DOMRect itemRect = current.getBoundingClientRect();
        Element.DOMRect tocRect = toc.getBoundingClientRect();
        if (itemRect.height <= 0 || tocRect.height <= 0) {
            return;
        }
        double viewTop = toc.getScrollTop();
        double itemTop = toc.getScrollTop() + itemRect.top - tocRect.top;
        if (itemTop < viewTop || itemTop + itemRect.height > viewTop + tocRect.height) {
            toc.setScrollTop(Math.max(0, itemTop - tocRect.height / 2 + itemRect.height / 2));
        }
    }

    private static void navigateTo(int index, String sectionId, boolean recordHistory) {
        if (pages == null || pages.isEmpty()) {
            return;
        }
        int target = Math.max(0, Math.min(pages.size() - 1, index));
        String section = sectionId == null ? "" : sectionId;
        if (recordHistory) {
            history.visit(target, section);
        }
        currentPage = target;
        currentSection = section;
        renderPage();
        updateDirectorySelection();
        updateControls();
        if (!section.isEmpty()) {
            scrollToSection(section, false);
            // AUI 在 setInnerHTML 后会继续补几何；由 tick 在后续若干 tick 内反复对齐。
            pendingSection = section;
            pendingSectionAttempts = 20;
        } else {
            pendingSection = "";
            pendingSectionAttempts = 0;
        }
    }

    private static void renderPage() {
        if (pageContainer == null || pages == null || currentPage < 0 || currentPage >= pages.size()) {
            return;
        }
        GuidePage page = pages.get(currentPage);
        pageContainer.setInnerHTML(page.html());
        if (content != null) {
            content.setScrollTop(0);
        }
        if (windowSession != null) {
            windowSession.setTaskbarSubtitle(page.title());
        }
    }

    /**
     * 用 AUI 的布局矩形和滚动 API 定位小节；不调用浏览器 scrollIntoView，也不依赖锚点。
     */
    private static boolean scrollToSection(String sectionId, boolean allowRetry) {
        if (content == null || pageContainer == null || sectionId == null || sectionId.isEmpty()) {
            if (content != null) {
                content.setScrollTop(0);
            }
            return true;
        }
        Element target = pageContainer.querySelector("[data-guide-section=\"" + sectionId + "\"]");
        if (target == null) {
            LOGGER.warn("Guide section is missing: page {}, section {}", currentPage, sectionId);
            content.setScrollTop(0);
            return true;
        }
        Element.DOMRect targetRect = target.getBoundingClientRect();
        Element.DOMRect contentRect = content.getBoundingClientRect();
        if (targetRect == null || contentRect == null || targetRect.height <= 0 || contentRect.height <= 0) {
            if (!allowRetry) {
                return false;
            }
            content.setScrollTop(0);
            return true;
        }
        double top = content.getScrollTop() + targetRect.top - contentRect.top - 8;
        content.setScrollTop(Math.max(0, top));
        return true;
    }

    private static void applyTopic(GuideTopic topic) {
        int index = pageIndexFor(topic.pageId());
        if (index < 0) {
            LOGGER.warn("Guide page is missing for topic {}: {}", topic, topic.pageId());
            navigateTo(0, "", true);
            return;
        }
        String section = topic.sectionId() == null ? "" : topic.sectionId();
        if (!section.isEmpty() && !pageHasSection(index, section)) {
            LOGGER.warn("Guide section is missing for topic {}: page {}, section {}",
                    topic, topic.pageId(), section);
            section = "";
        }
        GuideHistory.Entry current = history.current();
        if (current != null && current.pageIndex() == index
                && Objects.equals(current.sectionId(), section)) {
            scrollToSection(section, false);
            if (!section.isEmpty()) {
                pendingSection = section;
                pendingSectionAttempts = 20;
            }
            return;
        }
        navigateTo(index, section, true);
    }

    private static int pageIndexFor(String pageId) {
        if (pages == null || pageId == null) {
            return -1;
        }
        for (int index = 0; index < pages.size(); index++) {
            if (pageId.equals(pages.get(index).id())) {
                return index;
            }
        }
        return -1;
    }

    private static boolean pageHasSection(int index, String sectionId) {
        if (pages == null || index < 0 || index >= pages.size() || sectionId == null) {
            return false;
        }
        return pages.get(index).html().contains("data-guide-section=\"" + sectionId + "\"");
    }

    private static void goBack() {
        GuideHistory.Entry entry = history.back();
        if (entry != null) {
            navigateTo(entry.pageIndex(), entry.sectionId(), false);
        }
    }

    private static void goForward() {
        GuideHistory.Entry entry = history.forward();
        if (entry != null) {
            navigateTo(entry.pageIndex(), entry.sectionId(), false);
        }
    }

    private static void goPreviousPage() {
        if (currentPage > 0) {
            navigateTo(currentPage - 1, "", true);
        }
    }

    private static void goNextPage() {
        if (pages != null && currentPage < pages.size() - 1) {
            navigateTo(currentPage + 1, "", true);
        }
    }

    private static void updateControls() {
        if (pages == null || pages.isEmpty()) {
            return;
        }
        if (pageIndicator != null) {
            pageIndicator.setTextContent(t("informationera.guide.page_indicator",
                    currentPage + 1, pages.size()));
        }
        applyDisabled(backButton, history.canGoBack());
        applyDisabled(forwardButton, history.canGoForward());
        applyDisabled(prevButton, currentPage > 0);
        applyDisabled(nextButton, currentPage < pages.size() - 1);
    }

    private static void applyDisabled(Element button, boolean enabled) {
        if (button == null) {
            return;
        }
        button.setDisabled(!enabled);
        button.setAttribute("aria-disabled", enabled ? "false" : "true");
        if (enabled) {
            button.getClassList().remove("is-disabled");
        } else {
            button.getClassList().add("is-disabled");
        }
    }

    // ------------------------------------------------------------ 搜索

    private static void scheduleSearch(String value) {
        if (searchClear != null) {
            searchClear.setInlineStyleProperty("display", value == null || value.isEmpty() ? "none" : "flex");
        }
        String query = value == null ? "" : value.trim();
        if (query.isEmpty()) {
            pendingSearchAt = 0L;
            pendingQuery = "";
            runSearch("");
            return;
        }
        pendingQuery = query;
        pendingSearchAt = System.currentTimeMillis() + SEARCH_DEBOUNCE_MS;
    }

    private static void runSearch(String query) {
        activeQuery = query == null ? "" : query.trim();
        if (activeQuery.isEmpty()) {
            if (results != null) {
                results.setInlineStyleProperty("display", "none");
                results.setInnerHTML("");
            }
            if (toc != null) {
                toc.setInlineStyleProperty("display", "block");
            }
            return;
        }
        if (results == null || pages == null) {
            return;
        }
        List<GuideSearch.Result> matches = GuideSearch.search(pages, activeQuery, SEARCH_RESULT_LIMIT);
        StringBuilder html = new StringBuilder();
        html.append("<div class=\"gd-results-head\">")
                .append("<span class=\"gd-results-title\">")
                .append(GuideSearch.escapeHtml(t("informationera.guide.results", matches.size())))
                .append("</span><span class=\"gd-results-hint\">")
                .append(GuideSearch.escapeHtml(t("informationera.guide.results_hint")))
                .append("</span></div>");
        if (matches.isEmpty()) {
            html.append("<div class=\"gd-result-empty\">")
                    .append(GuideSearch.escapeHtml(t("informationera.guide.no_results")))
                    .append("</div>");
        } else {
            for (GuideSearch.Result result : matches) {
                html.append("<button class=\"gd-result\" type=\"button\" data-guide-index=\"")
                        .append(result.pageIndex()).append("\">")
                        .append("<span class=\"gd-result-title\">")
                        .append(GuideSearch.escapeHtml(result.title()))
                        .append("</span><span class=\"gd-result-snippet\">")
                        .append(GuideSearch.escapeHtml(result.snippet()))
                        .append("</span></button>");
            }
        }
        results.setInnerHTML(html.toString());
        results.setInlineStyleProperty("display", "block");
        if (toc != null) {
            toc.setInlineStyleProperty("display", "none");
        }
    }

    private static void clearSearch() {
        clearSearch(false);
    }

    private static void clearSearch(boolean focusSearch) {
        if (search != null) {
            search.setValue("");
        }
        pendingSearchAt = 0L;
        pendingQuery = "";
        activeQuery = "";
        if (searchClear != null) {
            searchClear.setInlineStyleProperty("display", "none");
        }
        if (results != null) {
            results.setInlineStyleProperty("display", "none");
            results.setInnerHTML("");
        }
        if (toc != null) {
            toc.setInlineStyleProperty("display", "block");
        }
        if (focusSearch && search != null) {
            search.focus();
        }
    }

    // ------------------------------------------------------------ 绑定

    private static void bind() {
        bindClick("gd-back", GuideWindowController::goBack);
        bindClick("gd-forward", GuideWindowController::goForward);
        bindClick("gd-prev", GuideWindowController::goPreviousPage);
        bindClick("gd-next", GuideWindowController::goNextPage);
        bindClick("gd-search-clear", () -> clearSearch(true));

        if (toc != null) {
            toc.addEventListener("click", event -> {
                int index = parseIndex(dataIndex(event.target));
                if (index >= 0) {
                    navigateTo(index, "", true);
                }
            });
        }
        if (results != null) {
            results.addEventListener("click", event -> {
                int index = parseIndex(dataIndex(event.target));
                if (index >= 0) {
                    navigateTo(index, "", true);
                }
            });
        }
        if (search != null) {
            search.addEventListener("input", event -> scheduleSearch(search.getValue()));
            search.addEventListener("keydown", event -> {
                if (!(event instanceof KeyEvent key)) {
                    return;
                }
                if ("Escape".equalsIgnoreCase(key.key)) {
                    event.preventDefault();
                    clearSearch(false);
                } else if ("Enter".equalsIgnoreCase(key.key)) {
                    event.preventDefault();
                    pendingSearchAt = 0L;
                    runSearch(search.getValue());
                }
            });
        }
        if (document != null) {
            document.addEventListener("keydown", event -> {
                if (event instanceof KeyEvent key) {
                    onKeyDown(key);
                }
            });
        }
    }

    private static void bindClick(String id, Runnable action) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        element.addEventListener("click", event -> {
            event.stopPropagation();
            action.run();
        });
    }

    /** 全局快捷键只在搜索框没有获得输入焦点时生效，避免抢走输入。 */
    private static void onKeyDown(KeyEvent event) {
        if (isTextInputActive()) {
            if ("Escape".equalsIgnoreCase(event.key)) {
                event.preventDefault();
                clearSearch(true);
            }
            return;
        }
        if (event.altKey && "ArrowLeft".equalsIgnoreCase(event.key)) {
            event.preventDefault();
            goBack();
            return;
        }
        if (event.altKey && "ArrowRight".equalsIgnoreCase(event.key)) {
            event.preventDefault();
            goForward();
            return;
        }
        if ("ArrowLeft".equalsIgnoreCase(event.key) || "PageUp".equalsIgnoreCase(event.key)) {
            event.preventDefault();
            goPreviousPage();
        } else if ("ArrowRight".equalsIgnoreCase(event.key) || "PageDown".equalsIgnoreCase(event.key)) {
            event.preventDefault();
            goNextPage();
        }
    }

    private static boolean isTextInputActive() {
        Element active = document == null ? null : document.getActiveElement();
        if (active == null) {
            return false;
        }
        String tag = active.tagName == null ? "" : active.tagName.toLowerCase(Locale.ROOT);
        if ("input".equals(tag) || "textarea".equals(tag) || "select".equals(tag)) {
            return true;
        }
        String editable = active.getAttribute("contenteditable");
        return editable != null && !"false".equalsIgnoreCase(editable);
    }

    private static String dataIndex(Object target) {
        if (!(target instanceof Element element)) {
            return null;
        }
        Element item = element.closest("[data-guide-index]");
        return item == null ? null : item.getAttribute("data-guide-index");
    }

    private static int parseIndex(String value) {
        if (value == null || value.isBlank()) {
            return -1;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    // ------------------------------------------------------------ 资源与文案

    private static void loadPages() {
        String language = GuideCatalog.resolveLanguage(ExplorerKeywordIndex.selectedLanguage());
        List<GuidePage> loaded = new ArrayList<>();
        for (GuideCatalog.Entry entry : GuideCatalog.entries(language)) {
            String html = readResource(entry.resource());
            if (html == null || html.isBlank()) {
                String title = t("informationera.guide.missing_page", entry.id());
                html = "<article class=\"gd-doc\" data-guide-title=\""
                        + GuideSearch.escapeHtml(title) + "\"><h1 class=\"gd-doc-title\">"
                        + GuideSearch.escapeHtml(title) + "</h1><p class=\"gd-p\">"
                        + GuideSearch.escapeHtml(t("informationera.guide.missing_content"))
                        + "</p></article>";
            }
            String title = GuideSearch.extractTitle(html);
            if (title.isBlank()) {
                title = entry.id();
            }
            String text = GuideSearch.htmlToText(GuideSearch.withoutFirstHeading(html));
            loaded.add(new GuidePage(entry.id(), title, html, text));
        }
        pages = List.copyOf(loaded);
    }

    private static String readResource(String path) {
        try (InputStream stream = ClientLoader.getResourceStream(path)) {
            if (stream == null) {
                LOGGER.warn("Guide page is missing from AUI resources: {}", path);
                return null;
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception failure) {
            LOGGER.warn("Could not read guide page {}", path, failure);
            return null;
        }
    }

    private static void localizeStatic() {
        setText("gd-title", t("informationera.guide.title"));
        setText("gd-toc-heading", t("informationera.guide.toc"));
        setText("gd-prev", t("informationera.guide.prev"));
        setText("gd-next", t("informationera.guide.next"));
        setAria("gd-min", t("informationera.fe.min"));
        setAria("gd-max", t("informationera.fe.max"));
        setAria("gd-close", t("informationera.fe.close"));
        setAria("gd-back", t("informationera.guide.back"));
        setAria("gd-forward", t("informationera.guide.forward"));
        setAria("gd-search-clear", t("informationera.guide.search_clear"));
        if (search != null) {
            String placeholder = t("informationera.guide.search_placeholder");
            search.setAttribute("placeholder", placeholder);
            search.setAttribute("aria-label", placeholder);
        }
        if (footerStatus != null) {
            footerStatus.setTextContent(t("informationera.guide.page_status",
                    pages == null
                            ? GuideCatalog.entries(ExplorerKeywordIndex.selectedLanguage()).size()
                            : pages.size()));
        }
        if (tocHeading != null) {
            tocHeading.setTextContent(t("informationera.guide.toc"));
        }
    }

    private static void setText(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setTextContent(text);
        }
    }

    private static void setAria(String id, String label) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setAttribute("aria-label", label);
            element.setAttribute("title", label);
        }
    }

    private static String currentTitle() {
        if (pages == null || currentPage < 0 || currentPage >= pages.size()) {
            return "";
        }
        return pages.get(currentPage).title();
    }

    private static String t(String key, Object... args) {
        return FileExplorerText.t(key, args);
    }
}
