package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DiskNameRules;
import cc.sighs.informationera.item.ItemColorVariants;
import cc.sighs.informationera.net.DiskSettingsStatePacket;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

/**
 * 独立磁盘设置窗口。
 *
 * <p>与全局设置窗口共用同一套 HTML 骨架（{@code st-*}）、主题、响应式行、独立滚动区与
 * 右下按钮布局；这里补磁盘名编辑、所有者、来源/联动信息与零库存开关。名称、所有者、
 * 来源和颜色都只来自服务端草稿；保存仍由 {@link DiskSettingsClient} 做真实身份与 revision
 * 校验，客户端不提供所有者或默认值。
 */
public final class DiskSettingsWindowController {

    private static final String TEMPLATE = "screens/disk-settings.html";
    /** 与全局设置一致：低于该宽度时控件移到说明下方。 */
    private static final double NARROW_WIDTH = 560.0;

    private static Document document;
    private static Element window;
    private static Element content;
    private static Element checkbox;
    private static Element nameInput;
    private static Element status;
    private static DiskSettingsStatePacket state;
    private static String draftName = "";
    private static boolean draftKeepZero;
    private static boolean loading;
    private static boolean saving;
    private static boolean confirmOpen;
    private static Runnable confirmAction;
    private static DesktopWindow windowSession;
    private static int languageVersion = -1;

    private DiskSettingsWindowController() {
    }

    public static void open() {
        if (!DesktopScreenGate.isVisible()) {
            return;
        }
        if (document != null) {
            DesktopWindowManager.restore(windowSession);
            return;
        }
        document = ApricityUI.createDocument(TEMPLATE);
        if (document == null) {
            return;
        }
        document.setReloadPersistent(true);
        ExplorerTheme.apply(document);
        GuideHelp.install(document);
        window = document.getElementById("ds-window");
        content = document.getElementById("ds-content");
        checkbox = document.getElementById("ds-keep-zero");
        nameInput = document.getElementById("ds-name-input");
        status = document.getElementById("ds-status");
        languageVersion = ExplorerKeywordIndex.languageVersion();
        windowSession = new DesktopWindow(DesktopWindowKind.DISK_SETTINGS, new DesktopWindow.Delegate() {
            @Override
            public String taskbarTitle() {
                return t("informationera.disk_settings.title");
            }

            @Override
            public String taskbarSubtitle() {
                return state == null ? "" : state.displayName();
            }

            @Override
            public void onGeometryChanged() {
                applyNarrowLayout();
            }

            @Override
            public void onVisibilityChanged(boolean visible) {
                if (!visible) {
                    closeConfirm();
                }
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
        windowSession.mount(document, window, document.getElementById("ds-titlebar"),
                document.getElementById("ds-min"), document.getElementById("ds-max"),
                document.getElementById("ds-close"));
        DesktopWindowManager.register(windowSession);
        bind();
        localize();
        promoteModal();
        render();
    }

    public static void close() {
        DesktopWindow session = windowSession;
        if (session != null) {
            session.closeNow();
            return;
        }
        if (document != null) {
            document.remove();
        }
        resetFields();
    }

    private static void resetFields() {
        document = null;
        window = null;
        content = null;
        checkbox = null;
        nameInput = null;
        status = null;
        state = null;
        draftName = "";
        draftKeepZero = false;
        loading = false;
        saving = false;
        confirmOpen = false;
        confirmAction = null;
        windowSession = null;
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
    }

    static void onLoading() {
        if (document == null) {
            return;
        }
        loading = true;
        saving = false;
        state = null;
        draftName = "";
        draftKeepZero = false;
        setNameDraft("");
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
        draftName = packet.displayName();
        draftKeepZero = packet.keepZeroStock();
        setNameDraft(draftName);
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
        draftName = packet.displayName();
        draftKeepZero = packet.keepZeroStock();
        setNameDraft(draftName);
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
        draftName = "";
        draftKeepZero = false;
        setNameDraft("");
        String message = messageKey == null || messageKey.isBlank()
                ? t("informationera.disk_settings.denied")
                : (messageArg == null || messageArg.isBlank()
                ? t(messageKey) : t(messageKey, messageArg));
        setStatus(message, "is-error");
        render();
    }

    // ------------------------------------------------------------ 几何

    private static void applyNarrowLayout() {
        if (window == null || windowSession == null) {
            return;
        }
        if (windowSession.frame().width() < NARROW_WIDTH) {
            window.getClassList().add("st-narrow");
        } else {
            window.getClassList().remove("st-narrow");
        }
    }

    // ------------------------------------------------------------ 交互

    private static void bind() {
        bindClick("ds-cancel", DiskSettingsWindowController::close);
        bindClick("ds-save", DiskSettingsWindowController::requestSave);
        bindClick("ds-reset", DiskSettingsWindowController::restoreDefaults);
        bindClick("ds-confirm-cancel", DiskSettingsWindowController::closeConfirm);
        bindClick("ds-confirm-ok", DiskSettingsWindowController::runConfirm);
        Element overlay = document.getElementById("ds-confirm-overlay");
        if (overlay != null) {
            overlay.addEventListener("click", e -> closeConfirm());
        }
        if (nameInput != null) {
            nameInput.addEventListener("input", e -> {
                String value = nameInput.getValue() == null ? "" : nameInput.getValue();
                draftName = value;
                setStatus("", "");
                renderControls();
            });
            nameInput.addEventListener("keydown", e -> {
                e.stopPropagation();
                if (e instanceof KeyEvent ke) {
                    if ("Enter".equals(ke.key)) {
                        requestSave();
                    } else if ("Escape".equals(ke.key)) {
                        close();
                    }
                }
            });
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
        setText("ds-name-label", t("informationera.disk_settings.name_label"));
        setText("ds-owner-label", t("informationera.disk_settings.owner_label"));
        setText("ds-source-label", t("informationera.disk_settings.source_label"));
        setText("ds-detail-label", t("informationera.disk_settings.identifier_label"));
        setText("ds-color-label", t("informationera.disk_settings.color_label"));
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
        GuideHelp.localize(document);
    }

    // ------------------------------------------------------------ 渲染

    private static void render() {
        if (document == null) {
            return;
        }
        boolean hasState = state != null && !loading;
        if (hasState) {
            setText("ds-owner", ownerText());
            String kind = state.sourceKind().isBlank()
                    ? t("informationera.disk_settings.source.unknown")
                    : t(state.sourceKind());
            String sourceName = state.sourceName();
            setText("ds-source", sourceName == null || sourceName.isBlank()
                    ? kind : kind + " · " + sourceName);
            setText("ds-source-detail", state.sourceDetail());
            renderColor();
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
            setText("ds-owner", "");
            setText("ds-source", loading ? t("informationera.disk_settings.loading") : "");
            setText("ds-source-detail", "");
            setInlineDisplay("ds-color-row", "none");
            setText("ds-state-badge", "");
            setText("ds-zero-warning", "");
            setInlineDisplay("ds-zero-warning", "none");
            setInlineDisplay("ds-state-badge", "none");
        }
        renderCheckbox();
        renderName();
        renderControls();
    }

    private static String ownerText() {
        String owner = state.ownerName();
        if (owner == null || owner.isBlank()) {
            return t("informationera.disk_settings.owner_local");
        }
        return t("informationera.disk_settings.owner_remote", owner);
    }

    private static void renderColor() {
        int variant = state.colorVariant();
        if (variant < 0) {
            setInlineDisplay("ds-color-row", "none");
            return;
        }
        setInlineDisplay("ds-color-row", "block");
        ItemColorVariants.CardColor color = ItemColorVariants.storageCardColor(variant);
        setText("ds-color-name", t(color.nameKey()));
        int rgb = color.rgb();
        Element chip = document.getElementById("ds-color-chip");
        if (chip != null) {
            chip.setInlineStyleProperty("background-color",
                    "rgb(" + ((rgb >> 16) & 0xFF) + ", " + ((rgb >> 8) & 0xFF) + ", "
                            + (rgb & 0xFF) + ")");
        }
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

    private static void renderName() {
        if (nameInput == null) {
            return;
        }
        boolean editable = canEdit();
        nameInput.setDisabled(!editable);
        if (!editable) {
            nameInput.getClassList().add("disabled");
        } else {
            nameInput.getClassList().remove("disabled");
        }
    }

    private static void renderControls() {
        boolean editable = canEdit();
        setDisabled("ds-save", !editable || saving || !isDirty()
                || !draftNameError().isEmpty());
        setDisabled("ds-reset", !editable || saving);
        setDisabled("ds-cancel", false);
    }

    private static boolean canEdit() {
        return state != null && !loading && !saving && state.editable();
    }

    private static boolean isDirty() {
        return state != null && (draftKeepZero != state.keepZeroStock()
                || !DiskNameRules.normalize(draftName).equals(state.displayName()));
    }

    /** 与服务端同一份规则；未改名的旧名称不因历史字符被阻止保存。 */
    private static String draftNameError() {
        if (state == null) {
            return DiskNameRules.ERROR_EMPTY;
        }
        String clean = DiskNameRules.normalize(draftName);
        if (clean.isEmpty()) {
            return DiskNameRules.ERROR_EMPTY;
        }
        if (clean.equals(state.displayName())) {
            return "";
        }
        return DiskNameRules.validateNormalized(clean);
    }

    private static void requestSave() {
        if (!canEdit()) {
            return;
        }
        if (!isDirty()) {
            return;
        }
        String nameError = draftNameError();
        if (!nameError.isEmpty()) {
            setStatus(t(nameError), "is-error");
            renderControls();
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
        DiskSettingsClient.save(value, DiskNameRules.normalize(draftName));
    }

    private static void restoreDefaults() {
        if (!canEdit()) {
            return;
        }
        draftKeepZero = true;
        draftName = state.displayName();
        setNameDraft(draftName);
        setStatus(t("informationera.settings.defaults_loaded"), "");
        renderCheckbox();
        renderName();
        renderControls();
    }

    private static void setNameDraft(String value) {
        draftName = value == null ? "" : value;
        if (nameInput != null) {
            nameInput.setValue(draftName);
        }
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
}
