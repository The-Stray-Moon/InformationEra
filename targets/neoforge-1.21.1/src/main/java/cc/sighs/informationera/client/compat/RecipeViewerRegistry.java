package cc.sighs.informationera.client.compat;

import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 已安装配方浏览器的适配器注册表。
 *
 * <p>资源管理器只和这里打交道，不直接引用 JEI/EMI 的类型。插件在浏览器运行时可用时
 * 注册适配器，卸载时移除；没有适配器时所有调用都是安全 no-op。
 *
 * <p>同时安装 JEI 与 EMI 时按固定顺序选择：优先 JEI，其次 EMI。一次操作只交给一个
 * 浏览器执行，避免同时弹出两个界面。只有前一个明确返回失败（例如没有配方）才尝试下一个。
 */
public final class RecipeViewerRegistry {

    private static final List<RecipeViewerAdapter> ADAPTERS = new CopyOnWriteArrayList<>();

    private RecipeViewerRegistry() {
    }

    public static void install(RecipeViewerAdapter adapter) {
        if (adapter == null) {
            return;
        }
        ADAPTERS.removeIf(existing -> existing.id().equals(adapter.id()));
        ADAPTERS.add(adapter);
        ADAPTERS.sort(Comparator.comparingInt(RecipeViewerRegistry::priority));
    }

    public static void uninstall(String id) {
        if (id != null) {
            ADAPTERS.removeIf(existing -> existing.id().equals(id));
        }
    }

    public static boolean hasViewer() {
        return !ADAPTERS.isEmpty();
    }

    /** 当前适配器 id，按实际调用顺序排列；同时安装 JEI/EMI 时用于确认优先级。 */
    static List<String> installedIds() {
        List<String> ids = new ArrayList<>(ADAPTERS.size());
        for (RecipeViewerAdapter adapter : ADAPTERS) {
            ids.add(adapter.id());
        }
        return ids;
    }

    public static boolean showRecipes(ItemStack stack) {
        return show(stack, false);
    }

    public static boolean showUses(ItemStack stack) {
        return show(stack, true);
    }

    public static ItemStack hoveredItem() {
        for (RecipeViewerAdapter adapter : ADAPTERS) {
            ItemStack stack = adapter.hoveredItem();
            if (stack != null && !stack.isEmpty()) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    /**
     * 当前需要为配方浏览器图标列表让出的右侧宽度；没有显示列表时返回 0。
     *
     * <p>同时安装多个浏览器时取最大值，避免内建工作台窗口压住任何一个列表。
     */
    public static int reservedRightWidth() {
        int reserved = 0;
        for (RecipeViewerAdapter adapter : ADAPTERS) {
            reserved = Math.max(reserved, adapter.reservedRightWidth());
        }
        return reserved;
    }

    private static boolean show(ItemStack stack, boolean uses) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        for (RecipeViewerAdapter adapter : new ArrayList<>(ADAPTERS)) {
            boolean shown = uses ? adapter.showUses(stack) : adapter.showRecipes(stack);
            if (shown) {
                return true;
            }
        }
        return false;
    }

    private static int priority(RecipeViewerAdapter adapter) {
        return switch (adapter.id()) {
            case "jei" -> 0;
            case "emi" -> 1;
            default -> 2;
        };
    }
}
