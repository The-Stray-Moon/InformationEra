package cc.sighs.informationera.client;

import cc.sighs.informationera.config.InformationEraCommonConfig;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.element.Select;
import com.sighs.apricityui.event.Event;
import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import net.minecraft.client.Minecraft;

import java.util.List;
import java.util.Locale;

/**
 * 独立设置窗口：把客户端可调配置做成可视化编辑器。
 *
 * <p>窗口只改内存草稿（{@link SettingsDraft}），点保存才写回
 * {@code config/informationera-client.toml} 的白名单字段；取消/关闭直接丢弃草稿。
 * 快速访问、视图状态、筛选历史与模板等机器管理字段既不在界面出现，也不会被保存覆盖。
 *
 * <p>服务端 common 配置只读：联机时客户端不显示本机文件里的值，避免把本地值伪装成
 * 服务器实际状态；只有内置服务器（单人）才显示真实开关。
 */
public final class SettingsWindowController {

    private static final String TEMPLATE = "screens/settings.html";
    private static final double MAX_WIDTH = 680.0;
    private static final double MAX_HEIGHT = 600.0;
    private static final double MIN_MARGIN = 12.0;
    /** 低于该窗口宽度时把控件移到说明下方，避免固定宽度控件和换行文字互相挤压。 */
    private static final double NARROW_WIDTH = 560.0;

    private static final List<String> FILE_CONFLICT =
            List.of("ASK", "REPLACE", "SKIP", "REPLACE_ALL", "SKIP_ALL", "CANCEL");
    private static final List<String> ALIAS = List.of("ASK", "KEEP", "REMOVE", "CANCEL");
    private static final List<String> DECISION = List.of("ASK", "CONFIRM", "CANCEL");
    private static final List<String> QUANTITY =
            List.of("ASK", "ONE", "HALF", "MAX", "EXACT", "CANCEL");
    private static final List<String> CHIP_MODE = List.of("ASK", "TAG", "MOD", "TAB", "INITIAL");
    private static final List<String> TOGGLE = List.of("ASK", "ON", "OFF");

    private static Document document;
    private static Element window;
    private static Element content;
    private static Element status;
    private static SettingsDraft draft;
    private static int languageVersion = -1;
    private static double viewportWidth;
    private static double viewportHeight;
    private static double windowX;
    private static double windowY;
    private static double windowWidth;
    private static double windowHeight;
    private static boolean dragging;
    private static double dragStartX;
    private static double dragStartY;
    private static double dragWindowX;
    private static double dragWindowY;

    private SettingsWindowController() {
    }

    public static void open() {
        if (document != null) {
            return;
        }
        document = ApricityUI.createDocument(TEMPLATE);
        if (document == null) {
            return;
        }
        document.setReloadPersistent(true);
        ExplorerTheme.apply(document);
        window = document.getElementById("st-window");
        content = document.getElementById("st-content");
        status = document.getElementById("st-status");
        draft = SettingsDraft.from(ExplorerPreferences.clientSettings());
        languageVersion = ExplorerKeywordIndex.languageVersion();
        initGeometry();
        bind();
        renderStatic();
        renderContent();
    }

    public static void close() {
        if (document == null) {
            return;
        }
        document.remove();
        document = null;
        window = null;
        content = null;
        status = null;
        draft = null;
        dragging = false;
    }

    public static boolean isOpen() {
        return document != null;
    }

    /** 任务栏切换主题后同步窗口样式。 */
    static void applyTheme() {
        if (document != null) {
            ExplorerTheme.apply(document);
        }
    }

    /** 每客户端 tick：语言切换后重建文案，视口变化时重新贴合。 */
    public static void tick() {
        if (document == null) {
            return;
        }
        int version = ExplorerKeywordIndex.languageVersion();
        if (version != languageVersion) {
            languageVersion = version;
            renderStatic();
            renderContent();
        }
        var viewport = document.getViewportSize();
        if (viewport.width() != viewportWidth || viewport.height() != viewportHeight) {
            fitToViewport();
        }
    }

    // ------------------------------------------------------------ 内容

    private static void renderStatic() {
        setText("st-title", t("informationera.settings.title"));
        Element close = document.getElementById("st-close");
        if (close != null) {
            String label = t("informationera.fe.close");
            close.setAttribute("aria-label", label);
            close.setAttribute("title", label);
        }
        setText("st-reset", t("informationera.settings.restore_defaults"));
        setText("st-cancel", t("informationera.settings.cancel"));
        setText("st-save", t("informationera.settings.save"));
    }

    private static void renderContent() {
        if (content == null || draft == null) {
            return;
        }
        double scroll = content.getScrollTop();
        StringBuilder sb = new StringBuilder();

        sb.append("<section class=\"st-section\">");
        appendSectionHead(sb, "informationera.settings.section.explorer",
                "informationera.settings.section.explorer_desc");
        sb.append("<div class=\"st-rows\">");
        appendBoolean(sb, "doubleClickViewsRecipe", "informationera.settings.label.double_click_recipe",
                "informationera.settings.help.double_click_recipe");
        appendBoolean(sb, "hideExplorerOnRecipeViewer", "informationera.settings.label.hide_on_recipe",
                "informationera.settings.help.hide_on_recipe");
        appendBoolean(sb, "showDiskCountInTooltips", "informationera.settings.label.disk_count_tooltip",
                "informationera.settings.help.disk_count_tooltip");
        sb.append("</div></section>");

        sb.append("<section class=\"st-section\">");
        appendSectionHead(sb, "informationera.settings.section.cross_drive",
                "informationera.settings.section.cross_drive_desc");
        sb.append("<div class=\"st-rows\">");
        appendSelect(sb, "crossDriveQuantity", "informationera.settings.label.cross_quantity",
                "informationera.settings.help.cross_quantity", QUANTITY);
        appendExactQuantity(sb);
        appendSelect(sb, "crossDriveAlias", "informationera.settings.label.cross_alias",
                "informationera.settings.help.cross_alias", ALIAS);
        appendSelect(sb, "crossDriveBatchCopy", "informationera.settings.label.batch_copy",
                "informationera.settings.help.batch_copy", DECISION);
        appendSelect(sb, "crossDriveBatchTransfer", "informationera.settings.label.batch_transfer",
                "informationera.settings.help.batch_transfer", DECISION);
        sb.append("</div></section>");

        sb.append("<section class=\"st-section\">");
        appendSectionHead(sb, "informationera.settings.section.conflicts",
                "informationera.settings.section.conflicts_desc");
        sb.append("<div class=\"st-rows\">");
        appendSelect(sb, "fileConflict", "informationera.settings.label.file_conflict",
                "informationera.settings.help.file_conflict", FILE_CONFLICT);
        appendSelect(sb, "withdrawAlias", "informationera.settings.label.withdraw_alias",
                "informationera.settings.help.withdraw_alias", ALIAS);
        appendSelect(sb, "templateOverwrite", "informationera.settings.label.template_overwrite",
                "informationera.settings.help.template_overwrite", DECISION);
        sb.append("</div></section>");

        sb.append("<section class=\"st-section\">");
        appendSectionHead(sb, "informationera.settings.section.chip",
                "informationera.settings.section.chip_desc");
        sb.append("<div class=\"st-rows\">");
        appendSelect(sb, "chipInit", "informationera.settings.label.chip_init",
                "informationera.settings.help.chip_init", DECISION);
        appendSelect(sb, "chipInitMode", "informationera.settings.label.chip_mode",
                "informationera.settings.help.chip_mode", CHIP_MODE);
        appendSelect(sb, "chipInitAutoCategorization", "informationera.settings.label.chip_auto_folder",
                "informationera.settings.help.chip_auto_folder", TOGGLE);
        sb.append("</div></section>");

        appendServerSection(sb);

        content.setInnerHTML(sb.toString());
        content.setScrollTop(scroll);
        refreshControls(true);
        updateValidationStatus();
    }

    private static void appendSectionHead(StringBuilder sb, String titleKey, String descKey) {
        sb.append("<div class=\"st-section-head\"><span class=\"st-section-title\">")
                .append(escape(t(titleKey))).append("</span></div>")
                .append("<p class=\"st-section-desc\">").append(escape(t(descKey))).append("</p>");
    }

    private static void appendBoolean(StringBuilder sb, String field, String labelKey, String helpKey) {
        boolean on = draft.booleanValue(field);
        sb.append("<div class=\"st-row\">")
                .append("<div class=\"st-row-text\"><span class=\"st-label\">")
                .append(escape(t(labelKey))).append("</span><span class=\"st-help\">")
                .append(escape(t(helpKey))).append("</span></div>")
                .append("<div class=\"st-control\"><span class=\"checkbox st-check")
                .append(on ? " on" : "").append("\" data-field=\"").append(field)
                .append("\" role=\"checkbox\" tabindex=\"0\" aria-checked=\"")
                .append(on ? "true" : "false").append("\"></span></div></div>");
    }

    private static void appendSelect(StringBuilder sb, String field, String labelKey, String helpKey,
                                     List<String> values) {
        String current = draft.enumValue(field);
        sb.append("<div class=\"st-row\">")
                .append("<div class=\"st-row-text\"><span class=\"st-label\">")
                .append(escape(t(labelKey))).append("</span><span class=\"st-help\">")
                .append(escape(t(helpKey))).append("</span></div>")
                .append("<div class=\"st-control\"><select class=\"form-select-2 st-select\" data-field=\"")
                .append(field).append("\">");
        for (String value : values) {
            sb.append("<option value=\"").append(value).append("\"")
                    .append(value.equals(current) ? " selected" : "").append(">")
                    .append(escape(choiceLabel(value))).append("</option>");
        }
        sb.append("</select></div></div>");
    }

    private static void appendExactQuantity(StringBuilder sb) {
        sb.append("<div class=\"st-row st-exact-row\" id=\"st-exact-row\">")
                .append("<div class=\"st-row-text\"><span class=\"st-label\">")
                .append(escape(t("informationera.settings.label.cross_exact")))
                .append("</span><span class=\"st-help\">")
                .append(escape(t("informationera.settings.help.cross_exact"))).append("</span></div>")
                .append("<div class=\"st-control\"><input class=\"form-input-2 st-number\"")
                .append(" id=\"st-exact-input\" data-field=\"crossDriveQuantityExact\"")
                .append(" type=\"number\" min=\"1\" step=\"1\" value=\"")
                .append(escape(draft.exactText())).append("\"></div></div>");
    }

    private static void appendServerSection(StringBuilder sb) {
        boolean integrated = Minecraft.getInstance().hasSingleplayerServer();
        boolean enabled = integrated && InformationEraCommonConfig.backpackIntegrationEnabled();
        String value = integrated
                ? t(enabled ? "informationera.settings.server.value.enabled"
                : "informationera.settings.server.value.disabled")
                : t("informationera.settings.server.remote_value");
        String note = t(integrated ? "informationera.settings.server.integrated_note"
                : "informationera.settings.server.remote_note");
        sb.append("<section class=\"st-section st-readonly\">")
                .append("<div class=\"st-section-head\"><span class=\"st-section-title\">")
                .append(escape(t("informationera.settings.section.server")))
                .append("</span><span class=\"st-badge\">")
                .append(escape(t("informationera.settings.server.badge"))).append("</span></div>")
                .append("<p class=\"st-section-desc\">")
                .append(escape(t("informationera.settings.section.server_desc"))).append("</p>")
                .append("<div class=\"st-row\"><div class=\"st-row-text\"><span class=\"st-label\">")
                .append(escape(t("informationera.settings.server.backpack_label")))
                .append("</span><span class=\"st-help\">").append(escape(note)).append("</span></div>")
                .append("<div class=\"st-control\"><span class=\"st-info-value\">")
                .append(escape(value)).append("</span></div></div>")
                .append("</section>");
    }

    // ------------------------------------------------------------ 交互

    private static void bind() {
        Element titlebar = document.getElementById("st-titlebar");
        if (titlebar != null) {
            titlebar.addEventListener("mousedown", e -> {
                if (!(e instanceof MouseEvent me) || me.button != 0) {
                    return;
                }
                Element target = me.target instanceof Element element ? element : null;
                if (target != null && target.closest(".fe-window-btn") != null) {
                    return;
                }
                dragging = true;
                dragStartX = me.clientX;
                dragStartY = me.clientY;
                dragWindowX = windowX;
                dragWindowY = windowY;
            });
        }
        document.addEventListener("mousemove", e -> {
            if (!(e instanceof MouseEvent me) || !dragging) {
                return;
            }
            windowX = clamp(dragWindowX + me.clientX - dragStartX, 0,
                    Math.max(0, viewportWidth - windowWidth));
            windowY = clamp(dragWindowY + me.clientY - dragStartY, 0,
                    Math.max(0, viewportHeight - windowHeight));
            applyGeometry();
        });
        document.addEventListener("mouseup", e -> {
            if (e instanceof MouseEvent) {
                dragging = false;
            }
        });
        bindClick("st-close", SettingsWindowController::close);
        bindClick("st-cancel", SettingsWindowController::close);
        bindClick("st-save", SettingsWindowController::save);
        bindClick("st-reset", SettingsWindowController::restoreDefaults);

        if (content != null) {
            content.addEventListener("click", e -> {
                Element target = e.target instanceof Element element ? element : null;
                Element check = target == null ? null : target.closest(".st-check");
                if (check == null) {
                    return;
                }
                String field = check.getAttribute("data-field");
                boolean next = !"true".equals(check.getAttribute("aria-checked"));
                draft.setBooleanValue(field, next);
                renderCheck(check, next);
                afterEdit(false);
            });
            content.addEventListener("change", SettingsWindowController::onControlChanged);
            content.addEventListener("input", SettingsWindowController::onControlChanged);
        }
        document.addEventListener("keydown", e -> {
            if (!(e instanceof KeyEvent ke) || !"Escape".equalsIgnoreCase(ke.key)) {
                return;
            }
            Element active = document.getActiveElement();
            if (active instanceof Select select && select.isPopupOpen()) {
                return;
            }
            close();
        });
    }

    private static void bindClick(String id, Runnable action) {
        Element element = document.getElementById(id);
        if (element == null) {
            return;
        }
        element.addEventListener("click", e -> {
            e.stopPropagation();
            action.run();
        });
    }

    private static void onControlChanged(Event event) {
        if (!(event.target instanceof Element target)) {
            return;
        }
        String field = target.getAttribute("data-field");
        if (field == null || field.isBlank()) {
            return;
        }
        String tag = target.tagName == null ? "" : target.tagName.toLowerCase(Locale.ROOT);
        if ("select".equals(tag)) {
            draft.setEnumValue(field, target.getValue());
            afterEdit(false);
        } else if ("input".equals(tag)) {
            boolean parsed = draft.setExactText(target.getValue());
            afterEdit(!parsed);
        }
    }

    private static void save() {
        String error = draft.validate();
        if (error != null) {
            setStatus(t(error), "is-error");
            return;
        }
        ExplorerPreferences.saveClientSettings(draft.toSettings());
        setStatus(t("informationera.settings.saved"), "is-ok");
    }

    private static void restoreDefaults() {
        draft.resetToDefaults();
        renderContent();
        setStatus(t("informationera.settings.defaults_loaded"), "");
    }

    private static void afterEdit(boolean keepExactText) {
        refreshControls(!keepExactText);
        updateValidationStatus();
    }

    private static void refreshControls(boolean updateExactValue) {
        if (content == null || draft == null) {
            return;
        }
        for (Element check : content.querySelectorAll(".st-check")) {
            String field = check.getAttribute("data-field");
            renderCheck(check, draft.booleanValue(field));
        }
        for (Element select : content.querySelectorAll(".st-select")) {
            String field = select.getAttribute("data-field");
            String value = draft.enumValue(field);
            if (!value.isEmpty()) {
                select.setValue(value);
            }
        }
        Element exactRow = document.getElementById("st-exact-row");
        Element exactInput = document.getElementById("st-exact-input");
        boolean exactEnabled = draft.exactEnabled();
        if (exactRow != null) {
            if (exactEnabled) {
                exactRow.getClassList().remove("is-disabled");
            } else {
                exactRow.getClassList().add("is-disabled");
            }
        }
        if (exactInput != null) {
            exactInput.setDisabled(!exactEnabled);
            if (updateExactValue) {
                exactInput.setValue(draft.exactText());
            }
        }
    }

    private static void renderCheck(Element check, boolean on) {
        check.setAttribute("aria-checked", on ? "true" : "false");
        if (on) {
            check.getClassList().add("on");
        } else {
            check.getClassList().remove("on");
        }
    }

    private static void updateValidationStatus() {
        String error = draft.validate();
        if (error != null) {
            setStatus(t(error), "is-error");
            return;
        }
        String warning = draft.warning();
        if (warning != null) {
            setStatus(t(warning), "is-warning");
            return;
        }
        setStatus("", "");
    }

    private static void setStatus(String text, String kind) {
        if (status == null) {
            return;
        }
        status.setTextContent(text);
        status.getClassList().remove("is-error", "is-warning", "is-ok");
        if (kind != null && !kind.isEmpty()) {
            status.getClassList().add(kind);
        }
    }

    // ------------------------------------------------------------ 几何

    private static void initGeometry() {
        var viewport = document.getViewportSize();
        viewportWidth = viewport.width();
        viewportHeight = viewport.height();
        windowWidth = fitWindowWidth(viewportWidth);
        windowHeight = fitWindowHeight(viewportHeight);
        windowX = Math.max(0, (viewportWidth - windowWidth) / 2);
        windowY = Math.max(0, (viewportHeight - windowHeight) / 2);
        applyGeometry();
    }

    private static void fitToViewport() {
        var viewport = document.getViewportSize();
        viewportWidth = viewport.width();
        viewportHeight = viewport.height();
        windowWidth = fitWindowWidth(viewportWidth);
        windowHeight = fitWindowHeight(viewportHeight);
        windowX = clamp(windowX, 0, Math.max(0, viewportWidth - windowWidth));
        windowY = clamp(windowY, 0, Math.max(0, viewportHeight - windowHeight));
        applyGeometry();
    }

    private static double fitWindowWidth(double viewportWidth) {
        return Math.max(1, Math.min(MAX_WIDTH, viewportWidth - MIN_MARGIN * 2));
    }

    private static double fitWindowHeight(double viewportHeight) {
        return Math.max(1, Math.min(MAX_HEIGHT, viewportHeight - MIN_MARGIN * 2));
    }

    private static void applyGeometry() {
        if (window == null) {
            return;
        }
        window.setInlineStyleProperty("left", FileExplorerController.px(windowX));
        window.setInlineStyleProperty("top", FileExplorerController.px(windowY));
        window.setInlineStyleProperty("width", FileExplorerController.px(windowWidth));
        window.setInlineStyleProperty("height", FileExplorerController.px(windowHeight));
        if (windowWidth < NARROW_WIDTH) {
            window.getClassList().add("st-narrow");
        } else {
            window.getClassList().remove("st-narrow");
        }
    }

    // ------------------------------------------------------------ 文案

    private static String choiceLabel(String value) {
        String key = "informationera.settings.choice." + value.toLowerCase(Locale.ROOT);
        String label = t(key);
        return label.equals(key) ? value : label;
    }

    private static String t(String key) {
        return FileExplorerText.t(key);
    }

    private static void setText(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setTextContent(text);
        }
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
