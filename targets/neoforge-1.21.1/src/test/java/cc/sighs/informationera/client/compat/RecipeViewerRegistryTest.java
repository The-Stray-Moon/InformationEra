package cc.sighs.informationera.client.compat;

import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 同时安装 JEI 与 EMI 时的适配器注册顺序与替换逻辑。 */
class RecipeViewerRegistryTest {

    @AfterEach
    void clearRegistry() {
        RecipeViewerRegistry.uninstall("jei");
        RecipeViewerRegistry.uninstall("emi");
    }

    @Test
    void jeiRunsBeforeEmiAndDuplicateInstallReplaces() {
        RecipeViewerRegistry.install(new DummyAdapter("emi"));
        RecipeViewerRegistry.install(new DummyAdapter("jei"));
        RecipeViewerRegistry.install(new DummyAdapter("jei"));

        assertTrue(RecipeViewerRegistry.hasViewer());
        assertEquals(List.of("jei", "emi"), RecipeViewerRegistry.installedIds());
    }

    @Test
    void uninstallRemovesOnlyThatViewer() {
        RecipeViewerRegistry.install(new DummyAdapter("jei"));
        RecipeViewerRegistry.uninstall("jei");

        assertFalse(RecipeViewerRegistry.hasViewer());
    }

    private record DummyAdapter(String id) implements RecipeViewerAdapter {
        @Override
        public boolean showRecipes(ItemStack stack) {
            return false;
        }

        @Override
        public boolean showUses(ItemStack stack) {
            return false;
        }

        @Override
        public ItemStack hoveredItem() {
            return ItemStack.EMPTY;
        }
    }
}
