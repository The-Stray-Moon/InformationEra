package cc.sighs.informationera.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * 服务端权威的公共配置。
 *
 * <p>精妙背包联动的开关只在服务端读取：客户端即使配置不同，也只会显示服务端实际下发的
 * 背包磁盘；关闭后服务端不扫描、不建布局、不写物品。默认开启，保持既有行为。
 *
 * <p>反应炉是否附带记忆卡同样以服务端为准，在合成的权威交付点读取；关闭时不额外生成
 * 任何记忆卡，默认关闭，保持原配方只产出反应炉的行为。
 */
public final class InformationEraCommonConfig {

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue ENABLE_BACKPACK_INTEGRATION;
    public static final ModConfigSpec.BooleanValue REACTOR_COMES_WITH_MEMORY_CARD;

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

        builder.comment(
                "Quantum Collapse Reactor crafting behavior.",
                "When true, crafting a Quantum Collapse Reactor also gives the crafter one unbound",
                "Quantum Self-Trapping Memory Card. The card receives its disk identity only on first",
                "insertion, so existing cards, disks and devices are not modified.",
                "When false, crafting only produces the reactor. Default false preserves existing saves.")
                .push("reactor");
        REACTOR_COMES_WITH_MEMORY_CARD = builder
                .comment("Give one unbound memory card when a Quantum Collapse Reactor is crafted.")
                .define("comesWithMemoryCard", false);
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

    /** 配置未加载或读取失败时按关闭处理，不凭空生成记忆卡。 */
    public static boolean reactorComesWithMemoryCard() {
        try {
            return SPEC.isLoaded() && REACTOR_COMES_WITH_MEMORY_CARD.get();
        } catch (RuntimeException failure) {
            return false;
        }
    }
}
