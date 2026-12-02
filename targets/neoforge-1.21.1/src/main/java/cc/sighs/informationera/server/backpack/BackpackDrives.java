package cc.sighs.informationera.server.backpack;

import cc.sighs.informationera.config.InformationEraCommonConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.List;
import java.util.Set;

/**
 * 精妙背包联动的可选依赖闸门。
 *
 * <p>发布 jar 不包含精妙背包/核心。启动和普通物品处理只经过本类与 NeoForge 标准类型；
 * 直接引用精妙背包 API 的 {@code SophisticatedBackpackRuntime} 只有在两个模组确实加载、
 * COMMON 配置开启、并且物品暴露了标准 {@link Capabilities.ItemHandler#ITEM} 能力后才会被解析。
 * 因此未安装/关闭配置/能力缺失时不会触发 NoClassDefFoundError，也没有反射或第三方 NBT 猜测。
 *
 * <p>能力本身不作为完整库存语义：SB 的物品能力在 contents UUID 尚未建立时返回
 * {@code EmptyItemHandler}，建立后返回的是 Input/Output 过滤视图，不是完整 54 格库存。
 * 能力只用于“这是不是一个可访问的背包”的兼容性闸门，真实读写仍由隔离的适配器完成。
 */
public final class BackpackDrives {

    private static final String MOD_ID = "sophisticatedbackpacks";
    private static final String CORE_MOD_ID = "sophisticatedcore";

    private BackpackDrives() {
    }

    /** 两个模组同时存在且服务端 COMMON 配置开启。 */
    public static boolean available() {
        if (!InformationEraCommonConfig.backpackIntegrationEnabled()) {
            return false;
        }
        ModList mods = ModList.get();
        return mods.isLoaded(MOD_ID) && mods.isLoaded(CORE_MOD_ID);
    }

    /**
     * 命名空间属于精妙背包且“可能是一个背包”。
     *
     * <p>优先用标准 ItemHandler 能力识别；没有能力时只把注册路径形如
     * {@code backpack}/{@code *_backpack} 的物品视为候选（升级物品会因此跳过），
     * 用于嵌套检查时对“看起来是背包但能力缺失”的情况保守拒绝。
     */
    public static boolean isBackpackCandidate(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !available()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null || !MOD_ID.equals(id.getNamespace())) {
            return false;
        }
        String path = id.getPath();
        if ("backpack".equals(path) || path.endsWith("_backpack")) {
            return true;
        }
        return hasItemHandlerCapability(stack);
    }

    /**
     * 真正可作为背包访问：命名空间匹配且物品暴露标准 ItemHandler 能力。
     *
     * <p>只读取 NeoForge 标准 capability；能力 provider 内部仍由精妙背包决定。
     * 能力缺失/抛出异常时不访问其库存，也不把该物品当作背包。
     */
    public static boolean isBackpackItem(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !available()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && MOD_ID.equals(id.getNamespace())
                && hasItemHandlerCapability(stack);
    }

    private static boolean hasItemHandlerCapability(ItemStack stack) {
        try {
            IItemHandler handler = Capabilities.ItemHandler.ITEM.getCapability(stack, null);
            return handler != null;
        } catch (RuntimeException | LinkageError incompatible) {
            // 能力实现不兼容/类链接缺失时保守地不识别；请求会因找不到背包而安全失败。
            return false;
        }
    }

    /** 玩家当前带在物品栏/盔甲/副手/饰品栏里的全部背包。 */
    public static List<BackpackDriveInfo> drives(ServerPlayer player) {
        if (player == null || !available()) {
            return List.of();
        }
        try {
            return SophisticatedBackpackRuntime.drives(player);
        } catch (RuntimeException | LinkageError failure) {
            // 精妙 API 版本不兼容时整块关闭，不影响储存卡或其它磁盘。
            return List.of();
        }
    }

    /** 按稳定身份找背包；找不到说明它已经不在玩家身上。 */
    public static BackpackDriveInfo find(ServerPlayer player, String driveId) {
        if (driveId == null || driveId.isEmpty() || !available()) {
            return null;
        }
        try {
            return SophisticatedBackpackRuntime.find(player, driveId);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 物品栈如果是背包，返回其稳定身份（必要时在服务端分配一次）；否则 null。 */
    public static String driveIdForStack(ItemStack stack) {
        if (!isBackpackItem(stack)) {
            return null;
        }
        try {
            return SophisticatedBackpackRuntime.driveIdForStack(stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /**
     * 物品栈的真实身份集合。
     *
     * <p>不是精妙命名空间物品返回空集合；是候选背包但能力/数据读不出来返回 null，
     * 调用方必须拒绝嵌套，不能把它当成普通物品。
     */
    public static Set<String> identitiesForStack(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !available()) {
            return Set.of();
        }
        if (!isBackpackCandidate(stack)) {
            return Set.of();
        }
        if (!isBackpackItem(stack)) {
            return null;
        }
        try {
            return SophisticatedBackpackRuntime.identitiesForStack(stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** {@code stack} 这只背包的库存（递归）是否包含目标身份；无法证明安全返回 UNKNOWN。 */
    public static BackpackInventory.Nesting contentsContainAny(ItemStack stack,
                                                              Set<String> targetIdentities) {
        if (stack == null || stack.isEmpty() || !available()) {
            return BackpackInventory.Nesting.UNKNOWN;
        }
        if (!isBackpackCandidate(stack)) {
            return BackpackInventory.Nesting.ABSENT;
        }
        if (!isBackpackItem(stack)) {
            return BackpackInventory.Nesting.UNKNOWN;
        }
        try {
            return SophisticatedBackpackRuntime.contentsContainAny(stack, targetIdentities);
        } catch (RuntimeException | LinkageError failure) {
            return BackpackInventory.Nesting.UNKNOWN;
        }
    }
}
