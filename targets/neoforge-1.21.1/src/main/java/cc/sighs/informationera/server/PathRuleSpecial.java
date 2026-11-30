package cc.sighs.informationera.server;

import java.util.Locale;

/**
 * 芯片初始化时选择的动态分类方式。
 *
 * <p>特殊规则不是普通的筛选模板：它没有可编辑条件，而是按物品事实动态产生类别文件夹。
 * 四种方式对应标签、模组命名空间、创造标签页和名称首字母（CJK 名称按拼音首字母）。
 */
public record PathRuleSpecial(String mode) {

    public static final String TAG = "tag";
    public static final String MOD = "mod";
    public static final String TAB = "tab";
    public static final String INITIAL = "initial";

    public PathRuleSpecial {
        mode = normalize(mode);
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
        String value = normalize(raw);
        return value.isEmpty() ? null : new PathRuleSpecial(value);
    }

    public String encode() {
        return mode;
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
