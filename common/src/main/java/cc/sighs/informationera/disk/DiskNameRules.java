package cc.sighs.informationera.disk;

/**
 * 磁盘显示名的规范化与校验。
 *
 * <p>规则放在 common：服务端保存设置和客户端预检使用同一份实现，避免客户端放行、
 * 服务端静默改写。名称只是显示元数据，不参与磁盘/库存身份。
 */
public final class DiskNameRules {

    /** 按 Unicode 码点计算的最大长度；与界面输入上限一致。 */
    public static final int MAX_LENGTH = 64;

    /** 文件系统/路径语义里有特殊含义的字符，显示名中一律拒绝。 */
    public static final String INVALID_CHARACTERS = "/\\:*?\"<>|";

    public static final String ERROR_EMPTY = "informationera.msg.disk_settings_name_empty";
    public static final String ERROR_TOO_LONG = "informationera.msg.disk_settings_name_too_long";
    public static final String ERROR_INVALID = "informationera.msg.disk_settings_name_invalid";
    public static final String ERROR_REJECTED = "informationera.msg.disk_settings_name_rejected";

    private DiskNameRules() {
    }

    /** 去掉首尾空白；null 视为空串。 */
    public static String normalize(String raw) {
        return raw == null ? "" : raw.trim();
    }

    /**
     * 校验一个已经 {@link #normalize(String) 规范化} 的名称。
     *
     * @return 空串表示有效；否则是可直接翻译的错误键
     */
    public static String validateNormalized(String name) {
        if (name == null || name.isEmpty()) {
            return ERROR_EMPTY;
        }
        if (name.codePointCount(0, name.length()) > MAX_LENGTH) {
            return ERROR_TOO_LONG;
        }
        for (int index = 0; index < name.length(); ) {
            int codePoint = name.codePointAt(index);
            if (Character.isISOControl(codePoint)
                    || INVALID_CHARACTERS.indexOf(codePoint) >= 0) {
                return ERROR_INVALID;
            }
            index += Character.charCount(codePoint);
        }
        return "";
    }

    /** 规范化后校验；返回空串表示有效。 */
    public static String validate(String raw) {
        return validateNormalized(normalize(raw));
    }

    public static boolean isValid(String raw) {
        return validate(raw).isEmpty();
    }
}
