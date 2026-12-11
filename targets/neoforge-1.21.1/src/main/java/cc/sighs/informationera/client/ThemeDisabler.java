package cc.sighs.informationera.client;

import java.util.Set;

/**
 * 主题黑名单与默认主题回退。
 *
 * <p>NeoBrutalist / Vaporwave 在验收中反复暴露无法在允许范围内可靠修复的装饰和可读性问题，
 * 直接从主题注册表移除。这里只保留 ID 判断，主题枚举过滤由 {@code ThemeSwitcherMixin}
 * 执行，文档回退由 {@link ExplorerTheme} 执行。</p>
 */
public final class ThemeDisabler {

    public static final String DEFAULT_THEME_ID = "t01-ore";
    public static final String DEFAULT_THEME_SCOPE = DEFAULT_THEME_ID + "-theme";
    public static final String DEFAULT_THEME_HREF = "/apricityui/theme/" + DEFAULT_THEME_ID + "/"
            + DEFAULT_THEME_ID + ".css";

    public static final Set<String> DISABLED_IDS = Set.of(
            "t10-neobrutalist",
            "t13-vaporwave");

    private ThemeDisabler() {
    }

    public static boolean isDisabledId(String id) {
        return id != null && DISABLED_IDS.contains(id);
    }

    public static boolean isDisabledScope(String scope) {
        if (scope == null || !scope.endsWith("-theme")) {
            return false;
        }
        return isDisabledId(scope.substring(0, scope.length() - "-theme".length()));
    }

    public static boolean isDisabledHref(String href) {
        if (href == null) {
            return false;
        }
        for (String id : DISABLED_IDS) {
            if (href.contains("/" + id + "/")) {
                return true;
            }
        }
        return false;
    }

    /** Mixin 无法直接引用 AUI 包内 record 的 id()，由访问器/反射解析。 */
    public static boolean isDisabledTheme(Object theme) {
        if (theme == null) {
            return false;
        }
        try {
            var method = theme.getClass().getDeclaredMethod("id");
            method.setAccessible(true);
            return isDisabledId((String) method.invoke(theme));
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return false;
        }
    }
}
