package cc.sighs.informationera.client.compat.emi;

import cc.sighs.informationera.client.compat.RecipeViewerRegistry;
import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiInitRegistry;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;

/**
 * EMI 插件入口。
 *
 * <p>EMI 只在自己安装时扫描 {@link EmiEntrypoint} 注解，因此本类不会被未安装 EMI 的
 * 玩家加载。注册时只放入一个轻量适配器，真正的 EMI API 调用发生在玩家使用功能时。
 */
@EmiEntrypoint
public final class InformationEraEmiPlugin implements EmiPlugin {

    @Override
    public void initialize(EmiInitRegistry registry) {
        // 不需要在配方注册前做任何事。
    }

    @Override
    public void register(EmiRegistry registry) {
        RecipeViewerRegistry.install(new EmiRecipeViewerAdapter());
    }
}
