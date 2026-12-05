package cc.sighs.informationera.client;

import cc.sighs.informationera.item.ItemColorVariants;
import cc.sighs.informationera.item.ModItems;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.client.renderer.item.ItemPropertyFunction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyModifier;
import org.lwjgl.glfw.GLFW;

/** 客户端按键注册（mod 事件总线，仅物理客户端）。 */
public final class InformationEraClientEvents {

    private static final String CATEGORY = "key.categories.informationera";

    public static final KeyMapping OPEN_FILE_EXPLORER = new KeyMapping(
            "key.informationera.file_explorer",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_K,
            CATEGORY);

    /**
     * 资源管理器里查看选中物品配方/用途。
     *
     * <p>默认带 Alt，避开 JEI/EMI 自己的 R/U 按键；同时安装两个浏览器时也不会因为
     * 原版按键处理先弹出其中一个而重复触发。实际执行还要求资源管理器正在显示且
     * 恰好选中一个物品文件。
     */
    public static final KeyMapping VIEW_RECIPES = new KeyMapping(
            "key.informationera.view_recipes",
            KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_R,
            CATEGORY);

    public static final KeyMapping VIEW_USES = new KeyMapping(
            "key.informationera.view_uses",
            KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_U,
            CATEGORY);

    /**
     * 在 JEI/EMI 页面或资源管理器里搜索当前物品。
     *
     * <p>必须使用 UNIVERSAL 冲突上下文：玩家通常是在 JEI/EMI 的配方 Screen 上按这个键。
     */
    public static final KeyMapping SEARCH_ITEM = new KeyMapping(
            "key.informationera.search_item",
            KeyConflictContext.UNIVERSAL,
            KeyModifier.ALT,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_F,
            CATEGORY);

    private InformationEraClientEvents() {
    }

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(InformationEraClientEvents::registerKeyMappings);
        modEventBus.addListener(InformationEraClientEvents::onClientSetup);
    }

    /** 客户端模组类加载完成后扫描第三方详情列 provider，并注册物品颜色 predicate。 */
    private static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            ExplorerColumnService.discover();
            registerItemVariantProperties();
        });
    }

    /**
     * 让物品模型 JSON 的 {@code informationera:variant} predicate 能读到组件里的颜色序号。
     *
     * <p>只影响渲染选择，不参与服务端判断；注册晚于模型加载也没关系，override 是在每次
     * 解析 ItemStack 时才按名字查这个函数的。
     */
    @SuppressWarnings("deprecation")
    private static void registerItemVariantProperties() {
        ItemPropertyFunction variant =
                (stack, level, entity, seed) -> ItemColorVariants.variantOf(stack);
        ItemProperties.register(ModItems.STORAGE_CARD.get(), ItemColorVariants.VARIANT_PROPERTY, variant);
        ItemProperties.register(ModItems.PATH_RULE_CHIP.get(), ItemColorVariants.VARIANT_PROPERTY, variant);
    }

    private static void registerKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(OPEN_FILE_EXPLORER);
        event.register(VIEW_RECIPES);
        event.register(VIEW_USES);
        event.register(SEARCH_ITEM);
    }
}
