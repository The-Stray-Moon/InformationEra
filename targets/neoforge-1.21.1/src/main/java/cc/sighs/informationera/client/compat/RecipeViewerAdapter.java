package cc.sighs.informationera.client.compat;

import net.minecraft.world.item.ItemStack;

/**
 * 一个可选配方浏览器的适配器（JEI / EMI）。
 *
 * <p>实现类只由各自浏览器的插件入口加载，因此没有安装浏览器时这个接口和资源管理器
 * 都不会引用到对应浏览器的类。返回值表示界面是否真的打开成功，调用方据此决定
 * 要不要隐藏资源管理器。
 */
public interface RecipeViewerAdapter {

    /** 稳定标识，用于运行时替换/移除同一个浏览器的适配器。 */
    String id();

    /** 打开该物品的配方页；成功打开返回 true。 */
    boolean showRecipes(ItemStack stack);

    /** 打开该物品的用途页；成功打开返回 true。 */
    boolean showUses(ItemStack stack);

    /** 当前鼠标下的物品；没有则返回 {@link ItemStack#EMPTY}。 */
    ItemStack hoveredItem();

    /**
     * 配方浏览器自身的右侧面板需要预留的 GUI 宽度（没有显示时返回 0）。
     *
     * <p>只用于内建工作台把主题窗口让开浏览器列表；缺省 0 表示不影响布局。
     */
    default int reservedRightWidth() {
        return 0;
    }
}
