package cc.sighs.informationera.client.compat.jei;

import cc.sighs.informationera.client.compat.RecipeViewerAdapter;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IJeiRuntime;
import mezz.jei.api.runtime.IRecipesGui;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * JEI 19.x（Minecraft 1.21.1 / NeoForge）的官方 API 适配。
 *
 * <p>只由 {@link InformationEraJeiPlugin} 在 JEI 运行时可用后创建，因此未安装 JEI 时
 * 这个类不会被加载。查询配方/用途使用官方的 {@link RecipeIngredientRole} focus，
 * 打开成功与否用 {@link IRecipesGui} 这个官方 API 接口确认。
 */
final class JeiRecipeViewerAdapter implements RecipeViewerAdapter {

    private final IJeiRuntime runtime;

    JeiRecipeViewerAdapter(IJeiRuntime runtime) {
        this.runtime = runtime;
    }

    @Override
    public String id() {
        return "jei";
    }

    @Override
    public boolean showRecipes(ItemStack stack) {
        return show(stack, RecipeIngredientRole.OUTPUT);
    }

    @Override
    public boolean showUses(ItemStack stack) {
        return show(stack, RecipeIngredientRole.INPUT);
    }

    private boolean show(ItemStack stack, RecipeIngredientRole role) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        IFocus<ItemStack> focus = runtime.getJeiHelpers().getFocusFactory()
                .createFocus(role, VanillaTypes.ITEM_STACK, stack.copyWithCount(1));
        List<IFocus<?>> focuses = new ArrayList<>(1);
        focuses.add(focus);
        runtime.getRecipesGui().show(focuses);
        // JEI 在没有匹配配方时不会打开界面；界面是否打开以官方 API 接口为准。
        return Minecraft.getInstance().screen instanceof IRecipesGui;
    }

    @Override
    public ItemStack hoveredItem() {
        // getParentScreen() 在 19.x 早期版本不存在，统一用官方的 IRecipesGui 接口
        // 判断当前是否处于 JEI 配方界面。
        if (Minecraft.getInstance().screen instanceof IRecipesGui) {
            Optional<ItemStack> hovered = runtime.getRecipesGui().getIngredientUnderMouse(VanillaTypes.ITEM_STACK);
            if (hovered.isPresent() && !hovered.get().isEmpty()) {
                return hovered.get();
            }
        }
        ItemStack overlay = runtime.getIngredientListOverlay().getIngredientUnderMouse(VanillaTypes.ITEM_STACK);
        return overlay == null ? ItemStack.EMPTY : overlay;
    }

    @Override
    public int reservedRightWidth() {
        // JEI 在容器界面上把图标列表贴在 GUI 右侧；180 覆盖默认列表宽度，
        // 列表被快捷键隐藏时不占用窗口布局。
        return runtime.getIngredientListOverlay().isListDisplayed() ? 180 : 0;
    }
}
