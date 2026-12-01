package cc.sighs.informationera.server;

import java.util.Locale;

/**
 * 芯片特殊规则的动态分类配置：分类方式 + 分类树基准。
 *
 * <p>特殊规则不是普通的筛选模板：它没有可编辑条件，而是按物品事实动态产生类别文件夹。
 * 四种方式对应标签、模组命名空间、创造标签页和名称首字母（CJK 名称按拼音首字母）。
 *
 * <p>{@code useAutoCategorizationFolder} 为 true 时，分类树生成在磁盘根目录下的
 * {@value PathRuleRouter#AUTO_CATEGORIZATION_FOLDER} 文件夹中；为 false 时直接生成在
 * 磁盘根目录。它只影响特殊规则，与根兜底规则的 {@code rootDestination} 和全局自动建目录
 * 开关都无关：前者是独立兜底目标，后者只决定是否允许创建缺失目录。
 *
 * <p>旧存档只编码分类方式（例如 {@code tag}），解码时自动视为 {@code false}，保持老芯片
 * 原有的“分类树直接在磁盘根”行为不变。
 */
public record PathRuleSpecial(String mode, boolean useAutoCategorizationFolder) {

    public static final String TAG = "tag";
    public static final String MOD = "mod";
    public static final String TAB = "tab";
    public static final String INITIAL = "initial";
    private static final String AUTO_SUFFIX = ":auto";

    public PathRuleSpecial {
        mode = normalize(mode);
    }

    /** 兼容旧调用：分类树直接位于磁盘根。 */
    public PathRuleSpecial(String mode) {
        this(mode, false);
    }

    public static PathRuleSpecial tag() {
        return new PathRuleSpecial(TAG);
    }

    public static PathRuleSpecial mod() {
        return new PathRuleSpecial(MOD);
    }

    public static PathRuleSpecial tab() {
        return new PathRuleSpecial(TAB);
    }

    public static PathRuleSpecial initial() {
        return new PathRuleSpecial(INITIAL);
    }

    public static String normalize(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case TAG, MOD, TAB, INITIAL -> value;
            default -> "";
        };
    }

    public static boolean isValid(String raw) {
        return !normalize(raw).isEmpty();
    }

    public static PathRuleSpecial decode(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        boolean autoFolder = value.endsWith(AUTO_SUFFIX);
        if (autoFolder) {
            value = value.substring(0, value.length() - AUTO_SUFFIX.length());
        }
        String normalized = normalize(value);
        return normalized.isEmpty() ? null : new PathRuleSpecial(normalized, autoFolder);
    }

    public PathRuleSpecial withMode(String newMode) {
        return new PathRuleSpecial(newMode, useAutoCategorizationFolder);
    }

    public PathRuleSpecial withUseAutoCategorizationFolder(boolean useAutoFolder) {
        return new PathRuleSpecial(mode, useAutoFolder);
    }

    public String encode() {
        return useAutoCategorizationFolder ? mode + AUTO_SUFFIX : mode;
    }

    /** 客户端界面展示用的稳定本地化键；未知模式返回通用键。 */
    public String labelKey() {
        return switch (mode) {
            case TAG -> "informationera.rules.special.tag";
            case MOD -> "informationera.rules.special.mod";
            case TAB -> "informationera.rules.special.tab";
            case INITIAL -> "informationera.rules.special.initial";
            default -> "informationera.rules.special.unknown";
        };
    }

    public String helpKey() {
        return switch (mode) {
            case TAG -> "informationera.rules.special.tag_help";
            case MOD -> "informationera.rules.special.mod_help";
            case TAB -> "informationera.rules.special.tab_help";
            case INITIAL -> "informationera.rules.special.initial_help";
            default -> "informationera.rules.special.unknown_help";
        };
    }
}
