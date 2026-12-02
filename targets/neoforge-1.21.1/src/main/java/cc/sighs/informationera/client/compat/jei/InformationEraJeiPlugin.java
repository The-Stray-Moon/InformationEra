package cc.sighs.informationera.client.compat.jei;

import cc.sighs.informationera.InformationEraNeoForge121;
import cc.sighs.informationera.client.compat.RecipeViewerRegistry;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;

/**
 * JEI 插件入口。
 *
 * <p>JEI 只会在自己安装时扫描并加载带 {@link JeiPlugin} 的类，因此本类和资源管理器
 * 共用的其他类都不需要把 JEI 变成玩家必需依赖。
 */
@JeiPlugin
public final class InformationEraJeiPlugin implements IModPlugin {

    private static final ResourceLocation UID =
            ResourceLocation.fromNamespaceAndPath(InformationEraNeoForge121.MOD_ID, "jei");

    @Override
    public ResourceLocation getPluginUid() {
        return UID;
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        RecipeViewerRegistry.install(new JeiRecipeViewerAdapter(runtime));
    }

    @Override
    public void onRuntimeUnavailable() {
        RecipeViewerRegistry.uninstall("jei");
    }
}
