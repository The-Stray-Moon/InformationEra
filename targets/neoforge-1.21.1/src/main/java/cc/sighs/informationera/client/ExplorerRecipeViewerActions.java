package cc.sighs.informationera.client;

import cc.sighs.informationera.client.compat.RecipeViewerRegistry;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.world.item.ItemStack;

/**
 * 资源管理器与配方浏览器之间的动作入口。
 *
 * <p>真正的浏览器 API 调用在 {@link RecipeViewerRegistry} 后面的适配器里；这里只负责
 * 成功后的资源管理器行为（最小化窗口、按物品 key 搜索），因此没有安装 JEI/EMI 时
 * 不会加载任何浏览器类，也不会改变原行为。
 */
public final class ExplorerRecipeViewerActions {

    private ExplorerRecipeViewerActions() {
    }

    /** 在可用的浏览器中查看配方；成功打开界面返回 true。 */
    public static boolean showRecipes(ItemStack stack) {
        return show(stack, false);
    }

    /** 在可用的浏览器中查看用途；成功打开界面返回 true。 */
    public static boolean showUses(ItemStack stack) {
        return show(stack, true);
    }

    /**
     * 把资源管理器切到「搜索当前物品」状态：搜索框显示物品名，结果按含组件的
     * {@link ItemKey} 精确匹配，因此同名但组件不同的物品不会混在一起。
     */
    public static void searchInExplorer(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        ItemKey key = ItemStacks.keyOf(stack, DiskClient.registryProvider());
        if (key == null) {
            return;
        }
        FileExplorerWindow.searchItem(key, stack.getHoverName().getString());
    }

    /** JEI/EMI 当前悬停的物品；没有安装浏览器时返回空栈。 */
    public static ItemStack hoveredItem() {
        return RecipeViewerRegistry.hoveredItem();
    }

    public static boolean hasViewer() {
        return RecipeViewerRegistry.hasViewer();
    }

    private static boolean show(ItemStack stack, boolean uses) {
        if (stack == null || stack.isEmpty() || !RecipeViewerRegistry.hasViewer()) {
            return false;
        }
        boolean shown = uses ? RecipeViewerRegistry.showUses(stack) : RecipeViewerRegistry.showRecipes(stack);
        if (shown && ExplorerPreferences.hideExplorerOnRecipeViewer()) {
            // 只有浏览器确实打开界面后才隐藏；最小化而不是关闭，玩家可以从任务栏恢复。
            FileExplorerWindow.hideForRecipeViewer();
        }
        return shown;
    }
}
