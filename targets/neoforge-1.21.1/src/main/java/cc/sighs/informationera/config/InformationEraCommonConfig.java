package cc.sighs.informationera.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 服务端权威的公共配置。
 *
 * <p>精妙背包联动的开关只在服务端读取：客户端即使配置不同，也只会显示服务端实际下发的
 * 背包磁盘；关闭后服务端不扫描、不建布局、不写物品。默认开启，保持既有行为。
 */
public final class InformationEraCommonConfig {

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue ENABLE_BACKPACK_INTEGRATION;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.comment(
                "Server-authoritative Sophisticated Backpacks integration.",
                "When false, Information Era does not inspect backpacks, create backpack disk layouts,",
                "or move items into/out of backpacks. Storage card disks continue to work.",
                "Clients only render backpack drives sent by the server; a client-side value does not enable it.")
                .push("backpackIntegration");
        ENABLE_BACKPACK_INTEGRATION = builder
                .comment("Enable the optional Sophisticated Backpacks integration.")
                .define("enabled", true);
        builder.pop();
        SPEC = builder.build();
    }

    private InformationEraCommonConfig() {
    }

    /** 配置未加载或读取失败时按关闭处理，绝不把第三方库存当空库存对账。 */
    public static boolean backpackIntegrationEnabled() {
        try {
            return SPEC.isLoaded() && ENABLE_BACKPACK_INTEGRATION.get();
        } catch (RuntimeException failure) {
            return false;
        }
    }
}
