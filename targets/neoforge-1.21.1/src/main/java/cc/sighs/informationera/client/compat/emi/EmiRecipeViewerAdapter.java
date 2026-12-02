package cc.sighs.informationera.client.compat.emi;

import cc.sighs.informationera.client.compat.RecipeViewerAdapter;
import dev.emi.emi.api.EmiApi;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.stack.EmiStackInteraction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * EMI 1.1.x（Minecraft 1.21.1 / NeoForge）的官方 API 适配。
 *
 * <p>只由 {@link InformationEraEmiPlugin} 在 EMI 启动时注册，未安装 EMI 时不会加载。
 * EMI 没有提供「界面是否打开」的返回值，因此用调用前后的当前 Screen 是否变化来判断：
 * 只有真正生成了配方界面才把资源管理器隐藏起来。
 */
final class EmiRecipeViewerAdapter implements RecipeViewerAdapter {

    @Override
    public String id() {
        return "emi";
    }

    @Override
    public boolean showRecipes(ItemStack stack) {
        return show(stack, false);
    }

    @Override
    public boolean showUses(ItemStack stack) {
        return show(stack, true);
    }

    private boolean show(ItemStack stack, boolean uses) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        EmiStack emiStack = EmiStack.of(stack.copyWithCount(1));
        if (emiStack.isEmpty()) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Screen before = minecraft.screen;
        if (uses) {
            EmiApi.displayUses(emiStack);
        } else {
            EmiApi.displayRecipes(emiStack);
        }
        return minecraft.screen != before;
    }

    @Override
    public ItemStack hoveredItem() {
        EmiStackInteraction hovered = EmiApi.getHoveredStack(true);
        if (hovered == null || hovered.isEmpty()) {
            return ItemStack.EMPTY;
        }
        List<EmiStack> stacks = hovered.getStack().getEmiStacks();
        if (stacks.isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = stacks.get(0).getItemStack();
        return stack == null ? ItemStack.EMPTY : stack;
    }
}
