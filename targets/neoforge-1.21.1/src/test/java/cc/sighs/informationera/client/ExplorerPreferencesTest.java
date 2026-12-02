package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 配方浏览器集成开关的默认值。
 *
 * <p>测试环境没有注册客户端配置，读取值会回退到声明的默认值——正好验证「配置文件
 * 尚未加载时不改变既有行为」的 fallback，也锁定三个开关的默认值。
 */
class ExplorerPreferencesTest {

    @Test
    void recipeViewerSwitchesDefaultToEnabled() {
        assertTrue(ExplorerPreferences.doubleClickViewsRecipe());
        assertTrue(ExplorerPreferences.hideExplorerOnRecipeViewer());
        assertFalse(ExplorerPreferences.showDiskCountInTooltips());
    }
}
