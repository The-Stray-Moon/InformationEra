package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.InformationEraNeoForge121;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;
import net.neoforged.neoforge.common.world.chunk.TicketHelper;

import java.util.List;

/**
 * 发生器区块的强加载票据。
 *
 * <p>只用官方 {@link TicketController} 管理自己拥有的票据，不调用
 * {@code setChunkForced}，因此不会破坏其它模组的强加载。只强加载发生器自身所在区块；
 * 网络里的其它储存块必须本来就已加载，否则磁盘按不可用处理。
 */
public final class StorageGeneratorTickets {

    private static final ResourceLocation CONTROLLER_ID =
            ResourceLocation.fromNamespaceAndPath(InformationEraNeoForge121.MOD_ID, "storage_generator");
    private static final TicketController CONTROLLER =
            new TicketController(CONTROLLER_ID, StorageGeneratorTickets::validate);

    private StorageGeneratorTickets() {
    }

    public static void register(RegisterTicketControllersEvent event) {
        event.register(CONTROLLER);
    }

    public static void force(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        try {
            CONTROLLER.forceChunk(level, pos, pos.getX() >> 4, pos.getZ() >> 4, true, false);
        } catch (RuntimeException failure) {
            // 票据控制器尚未注册时保持普通加载状态；方块实体仍会按真实加载情况校验网络。
        }
    }

    public static void release(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        try {
            CONTROLLER.forceChunk(level, pos, pos.getX() >> 4, pos.getZ() >> 4, false, false);
        } catch (RuntimeException failure) {
            // 没有票据时释放失败不影响方块拆除。
        }
    }

    /**
     * 世界加载时丢弃已经没有索引记录的发生器票据。
     *
     * <p>索引读取失败时保留票据，让方块实体加载后再自行校验，避免误删仍有效的强加载。
     */
    private static void validate(ServerLevel level, TicketHelper helper) {
        if (level == null || helper == null) {
            return;
        }
        try {
            StorageGeneratorIndex index = StorageGeneratorIndex.get(level);
            if (index == null) {
                return;
            }
            String dimension = level.dimension().location().toString();
            for (BlockPos pos : List.copyOf(helper.getBlockTickets().keySet())) {
                if (index.findByPosition(dimension, pos) == null) {
                    helper.removeAllTickets(pos);
                }
            }
        } catch (RuntimeException failure) {
            // 票据校验失败不阻断世界加载。
        }
    }
}
