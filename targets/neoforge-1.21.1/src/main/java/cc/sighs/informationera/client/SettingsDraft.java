package cc.sighs.informationera.client;

import java.util.Locale;

/**
 * 设置窗口的草稿模型。
 *
 * <p>窗口里的控件只改这份草稿；保存时才转成 {@link ExplorerPreferences.ClientSettings}
 * 写回真实配置，取消则直接丢弃。这里不接触 Minecraft，因此校验和恢复默认可以单测。
 */
final class SettingsDraft {

    private boolean doubleClickViewsRecipe;
    private boolean hideExplorerOnRecipeViewer;
    private boolean showDiskCountInTooltips;
    private PromptPolicy.ConflictDecision fileConflict;
    private PromptPolicy.AliasDecision withdrawAlias;
    private PromptPolicy.Decision templateOverwrite;
    private PromptPolicy.QuantityDecision crossDriveQuantity;
    private int crossDriveQuantityExact;
    private PromptPolicy.AliasDecision crossDriveAlias;
    private PromptPolicy.Decision crossDriveBatchCopy;
    private PromptPolicy.Decision crossDriveBatchTransfer;
    private PromptPolicy.Decision chipInit;
    private PromptPolicy.ChipModeDecision chipInitMode;
    private PromptPolicy.ToggleDecision chipInitAutoCategorization;
    /** 精确数量输入框里有无法解析的数字；保存前必须修正。 */
    private boolean exactInvalid;

    private SettingsDraft() {
    }

    static SettingsDraft from(ExplorerPreferences.ClientSettings settings) {
        SettingsDraft draft = new SettingsDraft();
        if (settings == null) {
            draft.resetToDefaults();
            return draft;
        }
        draft.doubleClickViewsRecipe = settings.doubleClickViewsRecipe();
        draft.hideExplorerOnRecipeViewer = settings.hideExplorerOnRecipeViewer();
        draft.showDiskCountInTooltips = settings.showDiskCountInTooltips();
        PromptPolicy.Policies prompts = settings.prompts() == null
                ? PromptPolicy.Policies.defaults() : settings.prompts();
        draft.fileConflict = prompts.fileConflict();
        draft.withdrawAlias = prompts.withdrawAlias();
        draft.templateOverwrite = prompts.templateOverwrite();
        draft.crossDriveQuantity = prompts.crossDriveQuantity();
        draft.crossDriveQuantityExact = Math.max(0, prompts.crossDriveQuantityExact());
        draft.crossDriveAlias = prompts.crossDriveAlias();
        draft.crossDriveBatchCopy = prompts.crossDriveBatchCopy();
        draft.crossDriveBatchTransfer = prompts.crossDriveBatchTransfer();
        draft.chipInit = prompts.chipInit();
        draft.chipInitMode = prompts.chipInitMode();
        draft.chipInitAutoCategorization = prompts.chipInitAutoCategorization();
        draft.normalize();
        return draft;
    }

    static SettingsDraft defaults() {
        SettingsDraft draft = new SettingsDraft();
        draft.resetToDefaults();
        return draft;
    }

    void resetToDefaults() {
        this.doubleClickViewsRecipe = true;
        this.hideExplorerOnRecipeViewer = true;
        this.showDiskCountInTooltips = false;
        PromptPolicy.Policies prompts = PromptPolicy.Policies.defaults();
        this.fileConflict = prompts.fileConflict();
        this.withdrawAlias = prompts.withdrawAlias();
        this.templateOverwrite = prompts.templateOverwrite();
        this.crossDriveQuantity = prompts.crossDriveQuantity();
        this.crossDriveQuantityExact = 0;
        this.crossDriveAlias = prompts.crossDriveAlias();
        this.crossDriveBatchCopy = prompts.crossDriveBatchCopy();
        this.crossDriveBatchTransfer = prompts.crossDriveBatchTransfer();
        this.chipInit = prompts.chipInit();
        this.chipInitMode = prompts.chipInitMode();
        this.chipInitAutoCategorization = prompts.chipInitAutoCategorization();
        this.exactInvalid = false;
    }

    private void normalize() {
        if (fileConflict == null) fileConflict = PromptPolicy.ConflictDecision.ASK;
        if (withdrawAlias == null) withdrawAlias = PromptPolicy.AliasDecision.ASK;
        if (templateOverwrite == null) templateOverwrite = PromptPolicy.Decision.ASK;
        if (crossDriveQuantity == null) crossDriveQuantity = PromptPolicy.QuantityDecision.ASK;
        if (crossDriveAlias == null) crossDriveAlias = PromptPolicy.AliasDecision.ASK;
        if (crossDriveBatchCopy == null) crossDriveBatchCopy = PromptPolicy.Decision.ASK;
        if (crossDriveBatchTransfer == null) crossDriveBatchTransfer = PromptPolicy.Decision.ASK;
        if (chipInit == null) chipInit = PromptPolicy.Decision.ASK;
        if (chipInitMode == null) chipInitMode = PromptPolicy.ChipModeDecision.ASK;
        if (chipInitAutoCategorization == null) chipInitAutoCategorization = PromptPolicy.ToggleDecision.ASK;
        this.crossDriveQuantityExact = Math.max(0, crossDriveQuantityExact);
    }

    /** 返回阻止保存的文案 key；null 表示可以保存。 */
    String validate() {
        if (exactInvalid) {
            return "informationera.settings.error.invalid_number";
        }
        if (crossDriveQuantity == PromptPolicy.QuantityDecision.EXACT && crossDriveQuantityExact <= 0) {
            return "informationera.settings.error.exact_required";
        }
        return null;
    }

    /** 不会阻止保存、但运行时会回退 ASK 的配置组合。 */
    String warning() {
        if (chipInit == PromptPolicy.Decision.CONFIRM
                && (chipInitMode == PromptPolicy.ChipModeDecision.ASK
                || chipInitAutoCategorization == PromptPolicy.ToggleDecision.ASK)) {
            return "informationera.settings.warning.chip_partial";
        }
        return null;
    }

    boolean exactEnabled() {
        return crossDriveQuantity == PromptPolicy.QuantityDecision.EXACT;
    }

    String exactText() {
        return exactInvalid ? "" : String.valueOf(crossDriveQuantityExact);
    }

    /** 解析数量输入；非法数字返回 false，并保留输入错误标记供 {@link #validate()} 使用。 */
    boolean setExactText(String text) {
        String raw = text == null ? "" : text.trim();
        if (raw.isEmpty()) {
            crossDriveQuantityExact = 0;
            exactInvalid = false;
            return true;
        }
        try {
            long parsed = Long.parseLong(raw);
            if (parsed < 0L || parsed > Integer.MAX_VALUE) {
                exactInvalid = true;
                return false;
            }
            crossDriveQuantityExact = (int) parsed;
            exactInvalid = false;
            return true;
        } catch (NumberFormatException malformed) {
            exactInvalid = true;
            return false;
        }
    }

    ExplorerPreferences.ClientSettings toSettings() {
        int exact = exactInvalid ? 0 : Math.max(0, crossDriveQuantityExact);
        return new ExplorerPreferences.ClientSettings(doubleClickViewsRecipe, hideExplorerOnRecipeViewer,
                showDiskCountInTooltips,
                new PromptPolicy.Policies(fileConflict, withdrawAlias, templateOverwrite,
                        crossDriveQuantity, exact, crossDriveAlias, crossDriveBatchCopy,
                        crossDriveBatchTransfer, chipInit, chipInitMode, chipInitAutoCategorization));
    }

    boolean matches(ExplorerPreferences.ClientSettings settings) {
        return settings != null && toSettings().equals(settings);
    }

    boolean booleanValue(String field) {
        return switch (field) {
            case "doubleClickViewsRecipe" -> doubleClickViewsRecipe;
            case "hideExplorerOnRecipeViewer" -> hideExplorerOnRecipeViewer;
            case "showDiskCountInTooltips" -> showDiskCountInTooltips;
            default -> false;
        };
    }

    void setBooleanValue(String field, boolean value) {
        switch (field) {
            case "doubleClickViewsRecipe" -> doubleClickViewsRecipe = value;
            case "hideExplorerOnRecipeViewer" -> hideExplorerOnRecipeViewer = value;
            case "showDiskCountInTooltips" -> showDiskCountInTooltips = value;
            default -> {
            }
        }
    }

    /** 枚举字段当前的配置名；未知字段返回空串。 */
    String enumValue(String field) {
        Enum<?> value = enumField(field);
        return value == null ? "" : value.name();
    }

    /** 应用下拉框选择；值不在该字段的枚举里时忽略，保持原值。 */
    void setEnumValue(String field, String value) {
        if (field == null || value == null) {
            return;
        }
        switch (field) {
            case "fileConflict" -> fileConflict = parse(PromptPolicy.ConflictDecision.class, value, fileConflict);
            case "withdrawAlias" -> withdrawAlias = parse(PromptPolicy.AliasDecision.class, value, withdrawAlias);
            case "templateOverwrite" -> templateOverwrite = parse(PromptPolicy.Decision.class, value, templateOverwrite);
            case "crossDriveQuantity" -> crossDriveQuantity = parse(PromptPolicy.QuantityDecision.class, value, crossDriveQuantity);
            case "crossDriveAlias" -> crossDriveAlias = parse(PromptPolicy.AliasDecision.class, value, crossDriveAlias);
            case "crossDriveBatchCopy" -> crossDriveBatchCopy = parse(PromptPolicy.Decision.class, value, crossDriveBatchCopy);
            case "crossDriveBatchTransfer" -> crossDriveBatchTransfer = parse(PromptPolicy.Decision.class, value, crossDriveBatchTransfer);
            case "chipInit" -> chipInit = parse(PromptPolicy.Decision.class, value, chipInit);
            case "chipInitMode" -> chipInitMode = parse(PromptPolicy.ChipModeDecision.class, value, chipInitMode);
            case "chipInitAutoCategorization" -> chipInitAutoCategorization =
                    parse(PromptPolicy.ToggleDecision.class, value, chipInitAutoCategorization);
            default -> {
            }
        }
    }

    private Enum<?> enumField(String field) {
        return switch (field) {
            case "fileConflict" -> fileConflict;
            case "withdrawAlias" -> withdrawAlias;
            case "templateOverwrite" -> templateOverwrite;
            case "crossDriveQuantity" -> crossDriveQuantity;
            case "crossDriveAlias" -> crossDriveAlias;
            case "crossDriveBatchCopy" -> crossDriveBatchCopy;
            case "crossDriveBatchTransfer" -> crossDriveBatchTransfer;
            case "chipInit" -> chipInit;
            case "chipInitMode" -> chipInitMode;
            case "chipInitAutoCategorization" -> chipInitAutoCategorization;
            default -> null;
        };
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, E fallback) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            return fallback;
        }
    }
}
