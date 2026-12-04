package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.p3pp3rf1y.sophisticatedstorage.block.ControllerBlockEntity;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 精妙存储控制器的最小隔离适配器。
 *
 * <p>普通识别只使用注册 id 与 NeoForge 标准 {@code ItemHandler} 能力；只有确实需要确认
 * 整套网络都已加载时，才在本类内部访问 {@link ControllerBlockEntity}。未安装精妙存储、
 * 类型链接失败或能力缺失时一律返回 {@code null}，绝不把不完整网络当成空库存。
 */
public final class ControllerNetworkAccess {

    public static final String STORAGE_MOD_ID = "sophisticatedstorage";
    public static final String CORE_MOD_ID = "sophisticatedcore";
    public static final ResourceLocation CONTROLLER_ID =
            ResourceLocation.fromNamespaceAndPath(STORAGE_MOD_ID, "controller");

    private ControllerNetworkAccess() {
    }

    /** 整套控制器网络的完整 handler 与已确认加载的储存块位置。 */
    public record Snapshot(IItemHandler handler, Set<BlockPos> storagePositions) {
        public Snapshot {
            storagePositions = Set.copyOf(storagePositions);
        }
    }

    /** 两个可选模组都加载时才允许解析精妙存储类型。 */
    public static boolean available() {
        try {
            return ModList.get().isLoaded(STORAGE_MOD_ID) && ModList.get().isLoaded(CORE_MOD_ID);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** 只按注册 id 判断，不加载精妙存储的 Java 类。 */
    public static boolean isControllerBlock(BlockState state) {
        return state != null && !state.isAir()
                && state.is(BuiltInRegistries.BLOCK.get(CONTROLLER_ID));
    }

    /**
     * 解析控制器网络；任何储存块未加载、能力缺失或类型不兼容都返回 {@code null}。
     */
    public static Snapshot snapshot(ServerLevel level, BlockPos controllerPos) {
        if (level == null || controllerPos == null || !available()) {
            return null;
        }
        if (!level.isLoaded(controllerPos) || !isControllerBlock(level.getBlockState(controllerPos))) {
            return null;
        }
        try {
            return RuntimeAccess.snapshot(level, controllerPos);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /**
     * 网络位置必须全部位于已加载区块，且列表不能为空。
     *
     * <p>空集合既可能表示还没有任何储存块，也可能表示网络尚未恢复；两种情况下都不能把它
     * 当成真实的空库存来对账。
     */
    static boolean allStoragePositionsLoaded(Set<BlockPos> positions, Predicate<BlockPos> loaded) {
        if (positions == null || positions.isEmpty() || loaded == null) {
            return false;
        }
        for (BlockPos pos : positions) {
            if (pos == null || !loaded.test(pos)) {
                return false;
            }
        }
        return true;
    }

    /** 只在两个模组都加载后才加载；未安装时不会解析精妙存储类型。 */
    private static final class RuntimeAccess {

        private RuntimeAccess() {
        }

        static Snapshot snapshot(ServerLevel level, BlockPos controllerPos) {
            BlockEntity blockEntity = level.getBlockEntity(controllerPos);
            if (!(blockEntity instanceof ControllerBlockEntity controller)) {
                return null;
            }
            IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK,
                    controllerPos, null);
            if (handler == null) {
                return null;
            }
            Set<BlockPos> positions = new LinkedHashSet<>(controller.getStorageBlockPositions());
            if (!allStoragePositionsLoaded(positions, level::isLoaded)) {
                return null;
            }
            for (BlockPos pos : positions) {
                if (level.getBlockEntity(pos) == null) {
                    return null;
                }
            }
            return new Snapshot(handler, positions);
        }
    }
}
