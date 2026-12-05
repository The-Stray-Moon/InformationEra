package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.InformationEraNeoForge121;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;
import net.neoforged.neoforge.common.world.chunk.TicketHelper;
import net.neoforged.neoforge.common.world.chunk.TicketSet;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 发生器区块与附加区块的强加载票据。
 *
 * <p>只用官方 {@link TicketController} 管理自己拥有的票据，不调用
 * {@code setChunkForced}，因此不会破坏其它模组的强加载。发生器自身区块始终强加载；
 * 附加区块由面板按连通性、半径和总额校验后追加，任何失败都整体释放回仅发生器区块。
 * 所有票据的 owner 都是发生器方块位置，拆除方块时按同一 owner 一并释放。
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

    /** 发生器自身区块。 */
    public static void force(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        forceChunk(level, pos, pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** 释放发生器自身区块。 */
    public static void release(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null) {
            return;
        }
        releaseChunk(level, pos, pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** 追加一个附加区块票据；失败时返回 false，不抛出到方块逻辑。 */
    public static boolean forceChunk(ServerLevel level, BlockPos owner, int chunkX, int chunkZ) {
        if (level == null || owner == null) {
            return false;
        }
        try {
            CONTROLLER.forceChunk(level, owner, chunkX, chunkZ, true, false);
            return true;
        } catch (RuntimeException failure) {
            // 票据控制器尚未注册时保持普通加载状态；方块实体仍会按真实加载情况校验网络。
            return false;
        }
    }

    /** 释放一个附加区块票据。 */
    public static boolean releaseChunk(ServerLevel level, BlockPos owner, int chunkX, int chunkZ) {
        if (level == null || owner == null) {
            return false;
        }
        try {
            CONTROLLER.forceChunk(level, owner, chunkX, chunkZ, false, false);
            return true;
        } catch (RuntimeException failure) {
            // 没有票据时释放失败不影响方块拆除。
            return false;
        }
    }

    public static boolean releaseChunk(ServerLevel level, BlockPos owner, long chunkKey) {
        return releaseChunk(level, owner,
                GeneratorChunkPlan.chunkX(chunkKey), GeneratorChunkPlan.chunkZ(chunkKey));
    }

    /** 按已验证的新旧集合增删票据；发生器区块保持强加载。 */
    public static boolean apply(ServerLevel level, BlockPos owner,
                                Set<Long> previous, Set<Long> next) {
        if (level == null || owner == null) {
            return false;
        }
        GeneratorChunkPlan.Diff diff = GeneratorChunkPlan.diff(previous, next);
        boolean ok = true;
        for (Long chunk : diff.remove()) {
            ok &= releaseChunk(level, owner, chunk);
        }
        for (Long chunk : diff.add()) {
            ok &= forceChunk(level, owner,
                    GeneratorChunkPlan.chunkX(chunk), GeneratorChunkPlan.chunkZ(chunk));
        }
        force(level, owner);
        return ok;
    }

    /** 恢复一组已保存的附加票据；集合必须已通过连通性/半径/数量校验。 */
    public static boolean restore(ServerLevel level, BlockPos owner, Set<Long> extras) {
        if (level == null || owner == null) {
            return false;
        }
        boolean ok = true;
        for (Long chunk : extras == null ? Set.<Long>of() : extras) {
            ok &= forceChunk(level, owner,
                    GeneratorChunkPlan.chunkX(chunk), GeneratorChunkPlan.chunkZ(chunk));
        }
        force(level, owner);
        return ok;
    }

    /** 撤销全部附加票据，只保留发生器自身区块。 */
    public static void revokeExtras(ServerLevel level, BlockPos owner, Set<Long> extras) {
        if (level == null || owner == null) {
            return;
        }
        for (Long chunk : extras == null ? Set.<Long>of() : extras) {
            releaseChunk(level, owner, chunk);
        }
        force(level, owner);
    }

    /** 拆除/失效时释放发生器区块和全部附加区块。 */
    public static void releaseAll(ServerLevel level, BlockPos owner, Set<Long> extras) {
        if (level == null || owner == null) {
            return;
        }
        for (Long chunk : extras == null ? Set.<Long>of() : extras) {
            releaseChunk(level, owner, chunk);
        }
        release(level, owner);
    }

    /**
     * 世界加载时校正票据：已删除的发生器丢弃全部票据；仍存在的发生器只保留自身区块
     * 与索引中仍合法的附加区块，旧版本/损坏数据留下的远方票据在这里被清除。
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
                StorageGeneratorIndex.Entry entry = index.findByPosition(dimension, pos);
                if (entry == null) {
                    helper.removeAllTickets(pos);
                    continue;
                }
                Set<Long> allowed = allowedTickets(entry, index);
                TicketSet tickets = helper.getBlockTickets().get(pos);
                if (tickets == null) {
                    continue;
                }
                for (long chunk : List.copyOf(tickets.nonTicking())) {
                    if (!allowed.contains(chunk)) {
                        helper.removeTicket(pos, chunk, false);
                    }
                }
                for (long chunk : List.copyOf(tickets.ticking())) {
                    // 本模组从不申请 ticking 票据；任何残留都视为异常并清除。
                    helper.removeTicket(pos, chunk, true);
                }
            }
        } catch (RuntimeException failure) {
            // 票据校验失败不阻断世界加载。
        }
    }

    private static Set<Long> allowedTickets(StorageGeneratorIndex.Entry entry,
                                            StorageGeneratorIndex index) {
        LinkedHashSet<Long> allowed = new LinkedHashSet<>();
        int baseX = entry.pos().getX() >> 4;
        int baseZ = entry.pos().getZ() >> 4;
        allowed.add(GeneratorChunkPlan.baseKey(baseX, baseZ));
        Set<Long> selection = index.chunkSelection(entry.generatorId());
        if (GeneratorChunkPlan.validate(baseX, baseZ, selection).ok()) {
            allowed.addAll(selection);
        }
        return allowed;
    }
}
