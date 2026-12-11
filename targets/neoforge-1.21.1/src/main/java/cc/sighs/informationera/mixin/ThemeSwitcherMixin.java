package cc.sighs.informationera.mixin;

import cc.sighs.informationera.client.ThemeDisabler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * 从 AUI 的主题注册表移除已禁用的主题。AUI 只扫描主题目录并返回 record 列表，
 * 这里在返回前过滤；切题面板和 currentThemeId 都走同一个入口，因此不会留下可切换的入口。
 */
@Mixin(targets = "com.sighs.apricityui.element.ThemeSwitcher", remap = false)
public final class ThemeSwitcherMixin {

    @Inject(method = "allThemes", at = @At("RETURN"), cancellable = true, remap = false)
    private static void informationera$filterDisabledThemes(
            CallbackInfoReturnable<List<?>> callback) {
        List<?> themes = callback.getReturnValue();
        if (themes == null || themes.isEmpty()) {
            return;
        }
        List<Object> kept = new ArrayList<>(themes.size());
        for (Object theme : themes) {
            if (!ThemeDisabler.isDisabledTheme(theme)) {
                kept.add(theme);
            }
        }
        callback.setReturnValue(kept);
    }
}
