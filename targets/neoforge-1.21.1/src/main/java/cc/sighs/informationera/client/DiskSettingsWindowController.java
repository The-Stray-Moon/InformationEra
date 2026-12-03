package cc.sighs.informationera.client;

import cc.sighs.informationera.net.DiskSettingsStatePacket;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

/**
 * 独立磁盘设置窗口。
 *
 * <p>与全局设置窗口共用同一套 HTML 骨架（{@code st-*}）、主题、响应式行、独立滚动区与
 * 右下按钮布局；这里只补磁盘名/所有者与零库存开关。开关值只来自服务端草稿，保存仍由
 * {@link DiskSettingsClient} 做真实身份与 revision 校验，客户端不提供默认值。
 */
public final class DiskSettingsWindowController {

    private static final String TEMPLATE = "screens/disk-settings.html";
    private static final double MAX_WIDTH = 680.0;
    private static final double MAX_HEIGHT = 600.0;
    private static final double MIN_MARGIN = 12.0;
    /** 与全局设置一致：低于该宽度时控件移到说明下方。 */
    private static final double NARROW_WIDTH = 560.0;

    private static Document document;
    private static Element window;
    private static Element content;
    private static Element checkbox;
    private static Element status;
    private static DiskSettingsStatePacket state;
    private static boolean draftKeepZero;
    private static boolean loading;
    private static boolean saving;
    private static boolean confirmOpen;
    private static Runnable confirmAction;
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

    private DiskSettingsWindowController() {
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
        window = document.getElementById("ds-window");
        content = document.getElementById("ds-content");
        checkbox = document.getElementById("ds-keep-zero");
        status = document.getElementById("ds-status");
        languageVersion = ExplorerKeywordIndex.languageVersion();
        initGeometry();
        bind();
        localize();
        promoteModal();
        render();
    }

    public static void close() {
        if (document == null) {
            return;
        }
        document.remove();
        document = null;
        window = null;
        content = null;
        checkbox = null;
        status = null;
        state = null;
        draftKeepZero = false;
        loading = false;
        saving = false;
        confirmOpen = false;
        confirmAction = null;
        dragging = false;
    }

    public static boolean isOpen() {
        return document != null;
    }

    static void applyTheme() {
        if (document != null) {
            ExplorerTheme.apply(document);
        }
    }

    static void tick() {
        if (document == null) {
            return;
        }
        int version = ExplorerKeywordIndex.languageVersion();
        if (version != languageVersion) {
            languageVersion = version;
            localize();
            render();
        }
        var viewport = document.getViewportSize();
        if (viewport.width() != viewportWidth || viewport.height() != viewportHeight) {
            fitToViewport();
        }
    }

    static void onLoading() {
        if (document == null) {
            return;
        }
        loading = true;
        saving = false;
        state = null;
        draftKeepZero = false;
        setStatus(t("informationera.disk_settings.loading"), "");
        render();
    }

    static void onState(DiskSettingsStatePacket packet, boolean wasSaving) {
        if (document == null || packet == null) {
            return;
        }
        loading = false;
        saving = false;
        state = packet;
        draftKeepZero = packet.keepZeroStock();
        setStatus(wasSaving ? t("informationera.disk_settings.saved") : "", wasSaving ? "is-ok" : "");
        render();
    }

    static void onRejected(DiskSettingsStatePacket packet, String messageKey, String messageArg) {
        if (document == null || packet == null) {
            return;
        }
        loading = false;
        saving = false;
        state = packet;
        draftKeepZero = packet.keepZeroStock();
        String message = messageKey == null || messageKey.isBlank()
                ? t("informationera.disk_settings.denied")
                : (messageArg == null || messageArg.isBlank()
                ? t(messageKey) : t(messageKey, messageArg));
        setStatus(message, "is-error");
        render();
    }

    static void onError(String messageKey, String messageArg) {
        if (document == null) {
            return;
        }
        loading = false;
        saving = false;
        state = null;
        draftKeepZero = false;
        String message = messageKey == null || messageKey.isBlank()
                ? t("informationera.disk_settings.denied")
                : (messageArg == null || messageArg.isBlank()
                ? t(messageKey) : t(messageKey, messageArg));
        setStatus(message, "is-error");
        render();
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
        if (window != null) {
            window.setInlineStyleProperty("display", "flex");
        }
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
        if (window == null || document == null) {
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

    // ------------------------------------------------------------ 交互

    private static void bind() {
        Element titlebar = document.getElementById("ds-titlebar");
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
        bindClick("ds-close", DiskSettingsWindowController::close);
        bindClick("ds-cancel", DiskSettingsWindowController::close);
        bindClick("ds-save", DiskSettingsWindowController::requestSave);
        bindClick("ds-reset", DiskSettingsWindowController::restoreDefaults);
        bindClick("ds-confirm-cancel", DiskSettingsWindowController::closeConfirm);
        bindClick("ds-confirm-ok", DiskSettingsWindowController::runConfirm);
        Element overlay = document.getElementById("ds-confirm-overlay");
        if (overlay != null) {
            overlay.addEventListener("click", e -> closeConfirm());
        }
        if (content != null) {
            content.addEventListener("click", e -> {
                Element target = e.target instanceof Element element ? element : null;
                Element check = target == null ? null : target.closest(".st-check");
                if (check == null || check != checkbox) {
                    return;
                }
                if (!canEdit()) {
                    return;
                }
                draftKeepZero = !draftKeepZero;
                renderCheckbox();
                renderControls();
            });
        }
        document.addEventListener("keydown", e -> {
            if (e instanceof KeyEvent ke && "Escape".equalsIgnoreCase(ke.key)) {
                if (confirmOpen) {
                    closeConfirm();
                } else {
                    close();
                }
            }
        });
    }

    private static void bindClick(String id, Runnable action) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        element.addEventListener("click", e -> {
            e.stopPropagation();
            action.run();
        });
    }

    private static void localize() {
        setText("ds-title", t("informationera.disk_settings.title"));
        setText("ds-disk-section-title", t("informationera.disk_settings.section.disk"));
        setText("ds-disk-section-desc", t("informationera.disk_settings.section.disk_desc"));
        setText("ds-disk-label", t("informationera.disk_settings.selected_disk"));
        setText("ds-owner-label", t("informationera.disk_settings.owner_label"));
        setText("ds-option-title", t("informationera.disk_settings.section.option"));
        setText("ds-option-desc", t("informationera.disk_settings.section.option_desc"));
        setText("ds-keep-zero-label", t("informationera.disk_settings.keep_zero"));
        setText("ds-keep-zero-help", t("informationera.disk_settings.keep_zero_help"));
        setText("ds-reset", t("informationera.settings.restore_defaults"));
        setText("ds-cancel", t("informationera.settings.cancel"));
        setText("ds-save", t("informationera.settings.save"));
        setText("ds-confirm-title", t("informationera.disk_settings.zero_disable_title"));
        setText("ds-confirm-cancel", t("informationera.settings.cancel"));
        setText("ds-confirm-ok", t("informationera.disk_settings.confirm"));
        Element close = document.getElementById("ds-close");
        if (close != null) {
            close.setAttribute("aria-label", t("informationera.fe.close"));
            close.setAttribute("title", t("informationera.fe.close"));
        }
    }

    // ------------------------------------------------------------ 渲染

    private static void render() {
        if (document == null) {
            return;
        }
        boolean hasState = state != null && !loading;
        if (hasState) {
            setText("ds-disk-name", state.displayName());
            String owner = state.ownerName();
            setText("ds-owner", owner == null || owner.isBlank()
                    ? t("informationera.disk_settings.owner_local")
                    : t("informationera.disk_settings.owner_remote", owner));
            setText("ds-state-badge", state.editable()
                    ? t("informationera.disk_settings.editable")
                    : t("informationera.disk_settings.read_only"));
            int zeroFiles = state.zeroFileCount();
            String warning = zeroFiles <= 0 ? ""
                    : t("informationera.disk_settings.zero_files", String.valueOf(zeroFiles));
            setText("ds-zero-warning", warning);
            setInlineDisplay("ds-zero-warning", warning.isBlank() ? "none" : "block");
            setInlineDisplay("ds-state-badge", "block");
        } else {
            setText("ds-disk-name", loading ? t("informationera.disk_settings.loading") : "");
            setText("ds-owner", "");
            setText("ds-state-badge", "");
            setText("ds-zero-warning", "");
            setInlineDisplay("ds-zero-warning", "none");
            setInlineDisplay("ds-state-badge", "none");
        }
        renderCheckbox();
        renderControls();
    }

    private static void renderCheckbox() {
        if (checkbox == null) {
            return;
        }
        checkbox.setAttribute("aria-checked", draftKeepZero ? "true" : "false");
        if (draftKeepZero) {
            checkbox.getClassList().add("on");
        } else {
            checkbox.getClassList().remove("on");
        }
        if (canEdit() && !saving) {
            checkbox.getClassList().remove("disabled");
            checkbox.setAttribute("aria-disabled", "false");
        } else {
            checkbox.getClassList().add("disabled");
            checkbox.setAttribute("aria-disabled", "true");
        }
    }

    private static void renderControls() {
        boolean editable = canEdit();
        setDisabled("ds-save", !editable || saving || !isDirty());
        setDisabled("ds-reset", !editable || saving);
        setDisabled("ds-cancel", false);
    }

    private static boolean canEdit() {
        return state != null && !loading && !saving && state.editable();
    }

    private static boolean isDirty() {
        return state != null && draftKeepZero != state.keepZeroStock();
    }

    private static void requestSave() {
        if (!canEdit()) {
            return;
        }
        if (!isDirty()) {
            return;
        }
        if (!draftKeepZero && state.keepZeroStock() && state.zeroFileCount() > 0) {
            askConfirm(t("informationera.disk_settings.zero_disable_title"),
                    t("informationera.disk_settings.zero_disable_message",
                            String.valueOf(state.zeroFileCount())),
                    () -> sendSave(false));
            return;
        }
        sendSave(draftKeepZero);
    }

    private static void sendSave(boolean value) {
        saving = true;
        setStatus(t("informationera.disk_settings.saving"), "");
        render();
        DiskSettingsClient.save(value);
    }

    private static void restoreDefaults() {
        if (!canEdit()) {
            return;
        }
        draftKeepZero = true;
        setStatus(t("informationera.settings.defaults_loaded"), "");
        renderCheckbox();
        renderControls();
    }

    private static void askConfirm(String title, String message, Runnable action) {
        confirmAction = action;
        confirmOpen = true;
        setText("ds-confirm-title", title);
        setText("ds-confirm-message", message);
        setDisplay("ds-confirm-overlay", true);
        setDisplay("ds-confirm-dialog", true);
    }

    private static void closeConfirm() {
        confirmOpen = false;
        confirmAction = null;
        setDisplay("ds-confirm-overlay", false);
        setDisplay("ds-confirm-dialog", false);
    }

    private static void runConfirm() {
        Runnable action = confirmAction;
        closeConfirm();
        if (action != null) {
            action.run();
        }
    }

    private static void promoteModal() {
        Element overlay = document == null ? null : document.getElementById("ds-confirm-overlay");
        Element dialog = document == null ? null : document.getElementById("ds-confirm-dialog");
        if (overlay != null) {
            overlay.setTopLayer(true);
        }
        if (dialog != null) {
            dialog.setTopLayer(true);
        }
    }

    private static void setDisplay(String id, boolean visible) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setInlineStyleProperty("display", visible ? "flex" : "none");
        }
    }

    private static void setInlineDisplay(String id, String display) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setInlineStyleProperty("display", display);
        }
    }

    private static void setDisabled(String id, boolean disabled) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setAttribute("aria-disabled", disabled ? "true" : "false");
            if (disabled) {
                element.getClassList().add("disabled");
            } else {
                element.getClassList().remove("disabled");
            }
        }
    }

    private static void setStatus(String text, String kind) {
        if (status == null) {
            return;
        }
        status.setTextContent(text == null ? "" : text);
        status.getClassList().remove("is-error", "is-warning", "is-ok");
        if (kind != null && !kind.isEmpty()) {
            status.getClassList().add(kind);
        }
    }

    private static void setText(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setTextContent(text == null ? "" : text);
        }
    }

    private static String t(String key) {
        return FileExplorerText.t(key);
    }

    private static String t(String key, String arg) {
        return FileExplorerText.t(key, arg);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
