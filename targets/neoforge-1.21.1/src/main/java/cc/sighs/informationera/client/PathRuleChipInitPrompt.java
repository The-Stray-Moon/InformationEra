package cc.sighs.informationera.client;

import cc.sighs.informationera.server.PathRuleSpecial;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

import java.util.UUID;

/**
 * 设备界面上的芯片初始化提示。
 *
 * <p>自动提示只由玩家主动打开资源管理器触发：打开动作先置位一次，下一次服务端空白芯片状态
 * 到达时按 {@code [prompts] chipInit} 策略弹窗/自动初始化/保持空白。状态包、tick、进世界、
 * 设备变动和打开其它窗口都不会自行弹窗。
 *
 * <p>置位在一次状态后被消费：弹窗打开期间重复状态不会重置选择；玩家取消后保持空白，并记住
 * 该芯片已取消，后续迟到状态包不会循环弹窗。只有下一次显式打开资源管理器才会重新评估。
 * 芯片被拔下/换成另一枚时清除旧取消记录；确认请求始终使用弹窗当前绑定的 chip id，服务端
 * 还会再次校验它与真实已装芯片一致，因此换芯片不会把初始化写到旧芯片上。
 */
public final class PathRuleChipInitPrompt {

    private static Document document;
    private static Element overlay;
    private static Element dialog;
    private static Element title;
    private static Element desc;
    private static Element confirm;
    private static Element cancel;
    private static Element note;
    private static Element autoFolder;
    private static Element autoFolderRow;

    private static boolean useAutoCategorizationFolder = true;
    private static boolean bound;
    private static boolean open;
    private static boolean saving;
    private static boolean pendingCheck;
    private static boolean pendingExplorerOpen;
    private static boolean manualRequest;
    private static long savingSince;

    private static final ChipInitPromptTrigger trigger = new ChipInitPromptTrigger();
    private static String currentChipId = "";
    private static String autoSubmittingChipId = "";
    private static long autoSubmittingSince;

    private PathRuleChipInitPrompt() {
    }

    /** 任务栏文档创建后调用一次。 */
    static void bind(Document doc) {
        if (bound || doc == null) {
            return;
        }
        document = doc;
        overlay = doc.getElementById("fe-chip-init-overlay");
        dialog = doc.getElementById("fe-chip-init-dialog");
        title = doc.getElementById("fe-chip-init-title");
        desc = doc.getElementById("fe-chip-init-desc");
        confirm = doc.getElementById("fe-chip-init-confirm");
        cancel = doc.getElementById("fe-chip-init-cancel");
        note = doc.getElementById("fe-chip-init-mode-note");
        autoFolder = doc.getElementById("fe-chip-init-auto-folder");
        autoFolderRow = doc.getElementById("fe-chip-init-auto-row");
        if (overlay != null) {
            overlay.setTopLayer(true);
            consumeNative(overlay);
        }
        if (dialog != null) {
            dialog.setTopLayer(true);
            consumeNative(dialog);
        }
        if (confirm != null) {
            consumeNative(confirm);
            confirm.addEventListener("click", e -> {
                e.stopPropagation();
                submit();
            });
        }
        if (cancel != null) {
            consumeNative(cancel);
            cancel.addEventListener("click", e -> {
                e.stopPropagation();
                dismiss();
            });
        }
        for (Element option : doc.querySelectorAll(".fe-chip-init-option")) {
            consumeNative(option);
            option.addEventListener("click", e -> {
                e.stopPropagation();
                selectMode(option.getAttribute("data-mode"));
            });
        }
        if (autoFolderRow != null) {
            consumeNative(autoFolderRow);
        }
        if (autoFolder != null) {
            consumeNative(autoFolder);
            // 整行是 <label>，点行会经默认行为再点一次内部 checkbox；只跟 change，
            // 避免同时处理行点击导致同一枚芯片的基准被切换两次。
            autoFolder.addEventListener("change", e -> {
                e.stopPropagation();
                useAutoCategorizationFolder = autoFolder.isChecked();
            });
        }
        localize();
        bound = true;
        if (pendingExplorerOpen) {
            pendingExplorerOpen = false;
            trigger.explorerOpened();
        }
        if (pendingCheck) {
            pendingCheck = false;
            refresh();
        }
    }

    /**
     * 用户主动打开资源管理器时调用；这是自动提示唯一的触发入口。
     *
     * <p>不直接读取缓存状态：打开动作会向服务端请求一次权威状态，等下一次状态包到达后再
     * 按芯片决定是否提示，避免迟到/旧芯片状态包把初始化写到错误芯片上。
     */
    static void onExplorerOpened() {
        if (!bound) {
            pendingExplorerOpen = true;
            return;
        }
        trigger.explorerOpened();
    }

    /**
     * 服务端状态到达：只更新芯片身份与取消记录，绝不因为状态包自行弹窗。
     *
     * <p>自动提示必须由 {@link #onExplorerOpened()} 先置位；置位在一次空白芯片状态后被消费，
     * 因此取消后的迟到状态包不会循环弹窗。手动入口仍通过 {@link #manualRequest} 优先处理。
     */
    public static void onServerState(String rawChipId, boolean initialized, boolean ok,
                                     String messageKey, String messageArg) {
        if (!bound) {
            pendingCheck = true;
            return;
        }
        String chipId = rawChipId == null ? "" : rawChipId.trim();
        if (chipId.isEmpty()) {
            reset();
            return;
        }
        boolean chipChanged = trigger.rememberChip(chipId);
        if (chipChanged) {
            // 换芯片/重新插入：上一枚芯片的取消记录不能串到新芯片。
            if (!chipId.equals(autoSubmittingChipId)) {
                autoSubmittingChipId = "";
            }
            if (open && !chipId.equals(currentChipId)) {
                hide();
            }
        }
        if (initialized) {
            autoSubmittingChipId = "";
            hide();
            trigger.clearDismissal();
            trigger.disarm();
            manualRequest = false;
            return;
        }
        if (chipId.equals(autoSubmittingChipId)) {
            if (!ok) {
                // 自动初始化被服务端拒绝：不再静默重试，回退到正常弹窗显示原因。
                autoSubmittingChipId = "";
                show(chipId);
                showMessage(messageKey, messageArg);
            }
            return;
        }
        if (saving && open && chipId.equals(currentChipId)) {
            if (!ok) {
                saving = false;
                setConfirmEnabled(true);
                showMessage(messageKey, messageArg);
            }
            return;
        }
        if (open && chipId.equals(currentChipId)) {
            // 同一枚空白芯片的连续状态包不重置选择、不重复弹。
            return;
        }
        if (manualRequest) {
            manualRequest = false;
            trigger.disarm();
            show(chipId);
            return;
        }
        if (!trigger.consumeAutoPrompt(chipId)) {
            // 没有主动打开资源管理器、已经取消、或状态已经迟到：保持安静。
            return;
        }
        PromptPolicy.Policies policies = ExplorerPreferences.prompts();
        PromptPolicy.ChipInitPlan plan = PromptPolicy.resolveChipInit(
                policies.chipInit(), policies.chipInitMode(),
                policies.chipInitAutoCategorization());
        if (plan.kind() == PromptPolicy.ChipPlanKind.CANCEL) {
            // 自动取消沿用“稍后”按钮的状态：保持空白，不写服务端。
            trigger.dismiss(chipId);
            hide();
            return;
        }
        if (plan.kind() == PromptPolicy.ChipPlanKind.CONFIRM) {
            autoSubmit(chipId, plan.mode(), plan.useAutoCategorizationFolder());
            return;
        }
        show(chipId);
    }

    /**
     * 配置指定的自动初始化：不打开弹窗，直接走正常确认按钮的请求路径。失败/超时会回退到
     * 正常弹窗，不静默重试。
     */
    private static void autoSubmit(String chipId, String mode, boolean useAutoFolder) {
        UUID id;
        try {
            id = UUID.fromString(chipId);
        } catch (IllegalArgumentException malformed) {
            show(chipId);
            return;
        }
        autoSubmittingChipId = chipId;
        autoSubmittingSince = System.currentTimeMillis();
        DiskClient.initializePathRuleChip(id, mode, useAutoFolder);
    }

    /** 设备界面“初始化芯片”按钮：即使之前取消过，也允许重新进入。 */
    static void showForCurrentChip() {
        if (PathRulesController.lastChipId() == null) {
            manualRequest = true;
            pendingCheck = true;
            return;
        }
        if (PathRulesController.lastInitialized()) {
            return;
        }
        String chipId = PathRulesController.lastChipId().toString();
        trigger.clearDismissal();
        trigger.disarm();
        autoSubmittingChipId = "";
        manualRequest = false;
        if (open && chipId.equals(currentChipId)) {
            return;
        }
        show(chipId);
    }

    static boolean isOpenFor(String chipId) {
        return open && chipId != null && chipId.equals(currentChipId);
    }

    static boolean isOpen() {
        return open;
    }

    /** 每 tick：处理文档延迟绑定和初始化请求超时。 */
    static void tick() {
        if (!bound) {
            return;
        }
        if (pendingCheck) {
            pendingCheck = false;
            refresh();
        }
        if (saving && System.currentTimeMillis() - savingSince > 12_000L) {
            saving = false;
            setConfirmEnabled(true);
            setNote(FileExplorerText.t("informationera.rules.save_timeout"));
        }
        if (!autoSubmittingChipId.isEmpty()
                && System.currentTimeMillis() - autoSubmittingSince > 12_000L) {
            String chipId = autoSubmittingChipId;
            autoSubmittingChipId = "";
            if (!open) {
                show(chipId);
                setNote(FileExplorerText.t("informationera.rules.save_timeout"));
            }
        }
    }

    static void reset() {
        hide();
        trigger.reset();
        autoSubmittingChipId = "";
        manualRequest = false;
        pendingCheck = false;
        pendingExplorerOpen = false;
    }

    private static void refresh() {
        onServerState(PathRulesController.lastChipId() == null ? "" : PathRulesController.lastChipId().toString(),
                PathRulesController.lastInitialized(), true, "", "");
    }

    private static void show(String chipId) {
        if (!DesktopScreenGate.isVisible()) {
            // 桌面/容器隐藏时不允许把弹窗状态留在“已打开”，否则再进容器会突然出现。
            hide();
            return;
        }
        if (!bound || chipId == null || chipId.isEmpty()) {
            pendingCheck = true;
            return;
        }
        currentChipId = chipId;
        open = true;
        saving = false;
        StartMenuController.close();
        localize();
        selectMode(PathRuleSpecial.TAG);
        setUseAutoCategorizationFolder(true);
        setNote("");
        setConfirmEnabled(true);
        if (overlay != null) {
            overlay.setInlineStyleProperty("display", "flex");
        }
        if (dialog != null) {
            dialog.setInlineStyleProperty("display", "flex");
        }
    }

    private static void hide() {
        open = false;
        saving = false;
        currentChipId = "";
        if (overlay != null) {
            overlay.setInlineStyleProperty("display", "none");
        }
        if (dialog != null) {
            dialog.setInlineStyleProperty("display", "none");
        }
    }

    private static void dismiss() {
        if (open) {
            trigger.dismiss(currentChipId);
        }
        hide();
    }

    private static void submit() {
        if (!open || saving) {
            return;
        }
        String mode = selectedMode();
        if (mode.isEmpty()) {
            setNote(FileExplorerText.t("informationera.rules.init_choose"));
            return;
        }
        UUID chipId;
        try {
            chipId = UUID.fromString(currentChipId);
        } catch (IllegalArgumentException malformed) {
            setNote(FileExplorerText.t("informationera.rules.waiting_state"));
            return;
        }
        saving = true;
        savingSince = System.currentTimeMillis();
        setConfirmEnabled(false);
        setNote(FileExplorerText.t("informationera.rules.init_saving"));
        DiskClient.initializePathRuleChip(chipId, mode, useAutoCategorizationFolder);
    }

    private static void selectMode(String mode) {
        String normalized = PathRuleSpecial.normalize(mode);
        for (Element option : document.querySelectorAll(".fe-chip-init-option")) {
            boolean on = normalized.equals(option.getAttribute("data-mode"));
            option.getClassList().remove("selected");
            option.setAttribute("aria-checked", on ? "true" : "false");
            Element radio = option.querySelector("input[type='radio']");
            if (radio != null) {
                radio.setChecked(on);
            }
            if (on) {
                option.getClassList().add("selected");
            }
        }
        // Each option already keeps its explanation inside its card; reserve the status alert for errors/save feedback.
        setNote("");
    }

    private static void setUseAutoCategorizationFolder(boolean enabled) {
        useAutoCategorizationFolder = enabled;
        if (autoFolder != null) {
            autoFolder.setChecked(enabled);
        }
    }

    private static String selectedMode() {
        for (Element option : document.querySelectorAll(".fe-chip-init-option")) {
            if ("true".equals(option.getAttribute("aria-checked"))) {
                return PathRuleSpecial.normalize(option.getAttribute("data-mode"));
            }
        }
        return "";
    }

    private static void localize() {
        setText(title, FileExplorerText.t("informationera.rules.init_title"));
        setText(desc, FileExplorerText.t("informationera.rules.init_desc"));
        setText(confirm, FileExplorerText.t("informationera.rules.init_confirm"));
        setText(cancel, FileExplorerText.t("informationera.rules.init_cancel"));
        setText(document.getElementById("fe-chip-init-option-tag"),
                FileExplorerText.t("informationera.rules.special.tag"));
        setText(document.getElementById("fe-chip-init-option-mod"),
                FileExplorerText.t("informationera.rules.special.mod"));
        setText(document.getElementById("fe-chip-init-option-tab"),
                FileExplorerText.t("informationera.rules.special.tab"));
        setText(document.getElementById("fe-chip-init-option-initial"),
                FileExplorerText.t("informationera.rules.special.initial"));
        setText(document.getElementById("fe-chip-init-help-tag"),
                FileExplorerText.t("informationera.rules.special.tag_help"));
        setText(document.getElementById("fe-chip-init-help-mod"),
                FileExplorerText.t("informationera.rules.special.mod_help"));
        setText(document.getElementById("fe-chip-init-help-tab"),
                FileExplorerText.t("informationera.rules.special.tab_help"));
        setText(document.getElementById("fe-chip-init-help-initial"),
                FileExplorerText.t("informationera.rules.special.initial_help"));
        setText(document.getElementById("fe-chip-init-auto-label"),
                FileExplorerText.t("informationera.rules.special.auto_folder_label"));
        setText(document.getElementById("fe-chip-init-auto-help"),
                FileExplorerText.t("informationera.rules.special.auto_folder_help"));
    }

    private static void setConfirmEnabled(boolean enabled) {
        if (confirm == null) {
            return;
        }
        confirm.setAttribute("aria-disabled", enabled ? "false" : "true");
        if (enabled) {
            confirm.getClassList().remove("disabled");
        } else {
            confirm.getClassList().add("disabled");
        }
    }

    private static void showMessage(String messageKey, String messageArg) {
        if (messageKey == null || messageKey.isBlank()) {
            setNote(FileExplorerText.t("informationera.msg.rules_rejected"));
            return;
        }
        setNote(messageArg == null || messageArg.isBlank()
                ? FileExplorerText.t(messageKey)
                : FileExplorerText.t(messageKey, messageArg));
    }

    private static void setNote(String text) {
        if (note != null) {
            String value = text == null ? "" : text;
            note.setTextContent(value);
            note.setInlineStyleProperty("display", value.isBlank() ? "none" : "block");
        }
    }

    private static void setText(Element element, String text) {
        if (element != null) {
            element.setTextContent(text == null ? "" : text);
        }
    }

    private static void consumeNative(Element element) {
        for (String type : new String[]{"mousedown", "mouseup", "click", "contextmenu"}) {
            element.addEventListener(type, event -> {
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
            });
        }
    }
}
