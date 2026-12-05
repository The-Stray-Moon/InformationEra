package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.block.StorageGeneratorBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;
import java.util.UUID;

/**
 * 储存发生器管理面板的服务端权威逻辑。
 *
 * <p>客户端只提交发生器身份、维度/位置、旧 revision 与期望的附加区块坐标。这里每次
 * 重新解析真实方块实体、所有者、当前锚点网络与票据状态，绝不信任客户端提交的 owner、
 * 状态或“已经强加载”的声明。任何不满足所有者、运行态、revision、半径、总额或 4 邻接
 * 连通性的请求都不会写入索引或票据。
 */
public final class StorageGeneratorPanel {

    /** 面板操作允许的最大距离；右键本身仍受原版交互距离限制。 */
    public static final double MAX_INTERACTION_DISTANCE = 16.0;

    private StorageGeneratorPanel() {
    }

    public record Status(UUID generatorId, UUID owner, String ownerName, String dimension,
                         BlockPos pos, BlockPos anchorPos, String anchorKindKey,
                         boolean valid, String reasonKey, int revision,
                         Set<Long> selection, boolean active, int forcedChunks,
                         boolean editable, GeneratorTerrainMap.Result terrain) {
        public Status {
            selection = selection == null ? Set.of() : Set.copyOf(selection);
        }
    }

    public record Result(boolean ok, String messageKey, Status status) {
    }

    /** 右键打开时客户端只知道方块位置；由服务端从索引解析真实发生器 UUID。 */
    public static Result statusAt(ServerPlayer player, String dimension, BlockPos pos) {
        if (player == null || dimension == null || pos == null) {
            return new Result(false, "informationera.generator.msg.gone", null);
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(player.getServer());
        if (index == null) {
            return new Result(false, "informationera.generator.msg.gone", null);
        }
        StorageGeneratorIndex.Entry entry = index.findByPosition(dimension, pos);
        if (entry == null) {
            return new Result(false, "informationera.generator.msg.gone", null);
        }
        return status(player, entry.generatorId(), dimension, pos);
    }

    /**
     * 只读状态。所有者以外的玩家不会得到状态；运行态失效时立即撤销附加票据。
     */
    public static Result status(ServerPlayer player, UUID generatorId,
                                String dimension, BlockPos pos) {
        Identity identity = identity(player, generatorId, dimension, pos);
        if (!identity.ok()) {
            return new Result(false, identity.messageKey(), null);
        }
        StorageGeneratorIndex.Entry entry = identity.entry();
        ServerLevel level = identity.level();
        StorageGeneratorIndex index = identity.index();
        syncChunkState(level, entry, index);
        Check check = check(level, entry, index, player, true);
        if (!check.valid()) {
            revokeExtras(level, entry, index);
        } else {
            ensureTickets(level, entry, index);
        }
        return new Result(true, check.valid() ? "" : "informationera.generator.msg.runtime_invalid",
                buildStatus(level, entry, index, check, player, true));
    }

    /**
     * 保存新的附加区块集合。只有所有校验通过后才原子写入 revision 与票据。
     */
    public static Result save(ServerPlayer player, UUID generatorId, String dimension,
                              BlockPos pos, int requestedRevision, Set<Long> requestedExtras) {
        Identity identity = identity(player, generatorId, dimension, pos);
        if (!identity.ok()) {
            return new Result(false, identity.messageKey(), null);
        }
        StorageGeneratorIndex.Entry entry = identity.entry();
        ServerLevel level = identity.level();
        StorageGeneratorIndex index = identity.index();
        syncChunkState(level, entry, index);

        Check check = check(level, entry, index, player, true);
        if (!check.valid()) {
            revokeExtras(level, entry, index);
            return new Result(false, "informationera.generator.msg.runtime_invalid",
                    buildStatus(level, entry, index, check, player));
        }

        int baseX = entry.pos().getX() >> 4;
        int baseZ = entry.pos().getZ() >> 4;
        Set<Long> sanitized = normalizeSelection(baseX, baseZ, requestedExtras);
        if (sanitized == null) {
            return new Result(false, selectionError(baseX, baseZ, requestedExtras),
                    buildStatus(level, entry, index, check, player));
        }
        GeneratorChunkPlan.Validation plan = GeneratorChunkPlan.validate(baseX, baseZ, sanitized);
        int currentRevision = index.chunkRevision(entry.generatorId());
        GeneratorChunkPlan.Decision decision = GeneratorChunkPlan.decide(
                true, true, currentRevision, requestedRevision, plan);
        if (decision == GeneratorChunkPlan.Decision.REVISION_MISMATCH) {
            return new Result(false, "informationera.generator.msg.revision",
                    buildStatus(level, entry, index, check, player));
        }
        if (decision == GeneratorChunkPlan.Decision.PLAN_INVALID) {
            return new Result(false, messageKey(plan.reason()),
                    buildStatus(level, entry, index, check, player));
        }

        Set<Long> previous = index.chunkSelection(entry.generatorId());
        boolean changed = !previous.equals(sanitized);
        if (!changed) {
            ensureTickets(level, entry, index);
            return new Result(true, "informationera.generator.msg.saved",
                    buildStatus(level, entry, index, check, player));
        }
        boolean applied = StorageGeneratorTickets.apply(level, entry.pos(), previous, sanitized);
        if (!applied) {
            // 部分增删失败时不能留下半套票据；撤回全部附加区块，只保留发生器区块。
            StorageGeneratorTickets.revokeExtras(level, entry.pos(), sanitized);
            StorageGeneratorTickets.revokeExtras(level, entry.pos(), previous);
            index.setChunkState(entry.generatorId(), currentRevision + 1, Set.of());
            setBlockState(level, entry, currentRevision + 1, Set.of());
            return new Result(false, "informationera.generator.msg.ticket_failed",
                    buildStatus(level, entry, index, check, player));
        }
        index.setChunkState(entry.generatorId(), currentRevision + 1, sanitized);
        setBlockState(level, entry, currentRevision + 1, sanitized);
        return new Result(true, "informationera.generator.msg.saved",
                buildStatus(level, entry, index, check, player));
    }

    /**
     * 服务端启动校对：恢复已保存的附加票据后再验证网络；失效时只撤销票据，保留配置，
     * 以便供电/网络恢复后由下一次状态查询或启动恢复。损坏的区块配置直接丢弃。
     */
    public static void restore(ServerLevel level, StorageGeneratorIndex.Entry entry,
                               StorageGeneratorIndex index) {
        if (level == null || entry == null || index == null) {
            return;
        }
        syncChunkState(level, entry, index);
        int baseX = entry.pos().getX() >> 4;
        int baseZ = entry.pos().getZ() >> 4;
        Set<Long> selection = index.chunkSelection(entry.generatorId());
        if (!GeneratorChunkPlan.validate(baseX, baseZ, selection).ok()) {
            StorageGeneratorTickets.releaseAll(level, entry.pos(), selection);
            int revision = index.chunkRevision(entry.generatorId()) + 1;
            index.setChunkState(entry.generatorId(), revision, Set.of());
            setBlockState(level, entry, revision, Set.of());
            StorageGeneratorTickets.force(level, entry.pos());
            return;
        }
        ServerPlayer owner = level.getServer() == null ? null
                : level.getServer().getPlayerList().getPlayer(entry.owner());
        if (StorageGeneratorDisks.liveGenerator(level, entry, owner) == null) {
            StorageGeneratorTickets.revokeExtras(level, entry.pos(), selection);
            return;
        }
        syncChunkState(level, entry, index);
        selection = index.chunkSelection(entry.generatorId());
        if (!GeneratorChunkPlan.validate(baseX, baseZ, selection).ok()) {
            StorageGeneratorTickets.releaseAll(level, entry.pos(), selection);
            int revision = index.chunkRevision(entry.generatorId()) + 1;
            index.setChunkState(entry.generatorId(), revision, Set.of());
            setBlockState(level, entry, revision, Set.of());
            StorageGeneratorTickets.force(level, entry.pos());
            return;
        }
        StorageGeneratorTickets.restore(level, entry.pos(), selection);
        Check check = check(level, entry, index, owner, owner != null);
        if (!check.valid()) {
            StorageGeneratorTickets.revokeExtras(level, entry.pos(), selection);
        }
    }

    // ---------------------------------------------------------------- 内部

    private record Identity(boolean ok, String messageKey, StorageGeneratorIndex.Entry entry,
                            ServerLevel level, StorageGeneratorIndex index) {
    }

    private record Check(boolean valid, String reasonKey) {
    }

    private static Identity identity(ServerPlayer player, UUID generatorId,
                                     String dimension, BlockPos pos) {
        if (player == null || generatorId == null || dimension == null || pos == null) {
            return denied("informationera.generator.msg.gone");
        }
        StorageGeneratorIndex index = StorageGeneratorIndex.get(player.getServer());
        if (index == null) {
            return denied("informationera.generator.msg.gone");
        }
        StorageGeneratorIndex.Entry entry = index.find(generatorId);
        if (entry == null || !entry.pos().equals(pos) || !entry.dimension().equals(dimension)) {
            return denied("informationera.generator.msg.gone");
        }
        if (!entry.owner().equals(player.getUUID())) {
            return denied("informationera.generator.msg.not_owner");
        }
        ServerLevel level = StorageGeneratorIndex.levelOf(player.getServer(), entry.dimension());
        if (level == null) {
            return denied("informationera.generator.msg.gone");
        }
        if (player.level() != level
                || player.blockPosition().distSqr(entry.pos()) > MAX_INTERACTION_DISTANCE * MAX_INTERACTION_DISTANCE) {
            return denied("informationera.generator.msg.distance");
        }
        BlockEntity blockEntity = level.isLoaded(entry.pos()) ? level.getBlockEntity(entry.pos()) : null;
        if (!(blockEntity instanceof StorageGeneratorBlockEntity generator)
                || !entry.generatorId().equals(generator.generatorId())
                || !entry.owner().equals(generator.ownerId())
                || !entry.controllerPos().equals(generator.controllerPos())) {
            return denied("informationera.generator.msg.gone");
        }
        return new Identity(true, "", entry, level, index);
    }

    private static Identity denied(String messageKey) {
        return new Identity(false, messageKey, null, null, null);
    }

    private static Check check(ServerLevel level, StorageGeneratorIndex.Entry entry,
                               StorageGeneratorIndex index, ServerPlayer viewer,
                               boolean requirePermission) {
        StorageGeneratorDisks.Live live = StorageGeneratorDisks.liveGenerator(level, entry, viewer);
        if (live == null) {
            BlockState anchor = level.getBlockState(entry.controllerPos());
            if (!StorageGeneratorDisks.isAnchorBlock(anchor)) {
                return invalid(StorageGeneratorDisks.missingOptionalMod(anchor, level)
                        ? "informationera.generator.status.mod_missing"
                        : "informationera.generator.status.anchor_missing");
            }
            if (!StorageGeneratorDisks.anchorRuntimeAvailable(anchor)) {
                return invalid("informationera.generator.status.mod_missing");
            }
            return invalid("informationera.generator.status.not_ready");
        }
        BlockState anchorState = level.getBlockState(entry.controllerPos());
        if (QuantityControllers.isControllerBlock(anchorState)) {
            QuantityNetwork network = QuantityNetwork.of(anchorState);
            if (network == null || !network.available()) {
                return invalid("informationera.generator.status.mod_missing");
            }
            if (!network.networkOnline(level, entry.controllerPos())) {
                return invalid("informationera.generator.status.no_energy");
            }
            if (requirePermission && viewer != null
                    && !network.usable(level, entry.controllerPos(), viewer)) {
                return invalid("informationera.generator.status.no_permission");
            }
            for (StorageGeneratorIndex.Entry other : index.entries()) {
                if (other.generatorId().equals(entry.generatorId())
                        || !other.dimension().equals(entry.dimension())
                        || !index.isEarlier(other.generatorId(), entry.generatorId())) {
                    continue;
                }
                if (!StorageGeneratorDisks.entryLive(level.getServer(), other)) {
                    continue;
                }
                if (QuantityNetwork.of(level.getBlockState(other.controllerPos())) == network
                        && QuantityControllers.sameNetwork(level, entry.controllerPos(),
                        other.controllerPos())) {
                    return invalid("informationera.generator.status.network_duplicate");
                }
            }
            return new Check(true, "informationera.generator.status.ok");
        }
        StorageGeneratorDisks.Network network;
        try {
            network = StorageGeneratorDisks.readNetwork(level, entry);
        } catch (RuntimeException | LinkageError failure) {
            network = null;
        }
        if (network == null) {
            if (!StorageGeneratorDisks.anchorRuntimeAvailable(anchorState)) {
                return invalid("informationera.generator.status.mod_missing");
            }
            return invalid("informationera.generator.status.network_incomplete");
        }
        GeneratorTopology.Verdict verdict = GeneratorTopology.evaluate(
                network.scan(), index.baseline(entry.generatorId()));
        if (verdict == GeneratorTopology.Verdict.INCOMPLETE) {
            return invalid("informationera.generator.status.network_incomplete");
        }
        try {
            if (StorageGeneratorDisks.conflictsWithEarlier(index, entry, network.scan(), level)) {
                return invalid("informationera.generator.status.network_duplicate");
            }
        } catch (RuntimeException | LinkageError failure) {
            return invalid("informationera.generator.status.network_incomplete");
        }
        if (verdict == GeneratorTopology.Verdict.REBUILD) {
            index.setBaseline(entry.generatorId(), GeneratorTopology.Baseline.of(network.scan()));
        }
        return new Check(true, "informationera.generator.status.ok");
    }

    private static Check invalid(String reasonKey) {
        return new Check(false, reasonKey);
    }

    /**
     * 服务端不静默丢弃越界/基础区块：这类请求整体拒绝，避免客户端误以为远方区块已被接受。
     */
    private static Set<Long> normalizeSelection(int baseX, int baseZ, Set<Long> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        if (raw.size() > GeneratorChunkPlan.MAX_EXTRA_CHUNKS) {
            return null;
        }
        long base = GeneratorChunkPlan.baseKey(baseX, baseZ);
        for (Long key : raw) {
            if (key == null || key == base || !GeneratorChunkPlan.inRange(baseX, baseZ, key)) {
                return null;
            }
        }
        return Set.copyOf(raw);
    }

    private static String selectionError(int baseX, int baseZ, Set<Long> raw) {
        if (raw == null || raw.isEmpty()) {
            return "informationera.generator.msg.invalid";
        }
        if (raw.size() > GeneratorChunkPlan.MAX_EXTRA_CHUNKS) {
            return "informationera.generator.msg.too_many";
        }
        long base = GeneratorChunkPlan.baseKey(baseX, baseZ);
        for (Long key : raw) {
            if (key != null && key == base) {
                return "informationera.generator.msg.base_selected";
            }
            if (key == null || !GeneratorChunkPlan.inRange(baseX, baseZ, key)) {
                return "informationera.generator.msg.out_of_range";
            }
        }
        return "informationera.generator.msg.invalid";
    }

    private static void ensureTickets(ServerLevel level, StorageGeneratorIndex.Entry entry,
                                      StorageGeneratorIndex index) {
        syncChunkState(level, entry, index);
        int baseX = entry.pos().getX() >> 4;
        int baseZ = entry.pos().getZ() >> 4;
        Set<Long> selection = index.chunkSelection(entry.generatorId());
        if (!GeneratorChunkPlan.validate(baseX, baseZ, selection).ok()) {
            StorageGeneratorTickets.releaseAll(level, entry.pos(), selection);
            int revision = index.chunkRevision(entry.generatorId()) + 1;
            index.setChunkState(entry.generatorId(), revision, Set.of());
            setBlockState(level, entry, revision, Set.of());
            StorageGeneratorTickets.force(level, entry.pos());
            return;
        }
        StorageGeneratorTickets.restore(level, entry.pos(), selection);
    }

    private static void revokeExtras(ServerLevel level, StorageGeneratorIndex.Entry entry,
                                     StorageGeneratorIndex index) {
        syncChunkState(level, entry, index);
        StorageGeneratorTickets.revokeExtras(level, entry.pos(),
                index.chunkSelection(entry.generatorId()));
    }

    /** 索引与方块实体互为镜像；任一侧有更高 revision 时以它为准，并把结果写回另一侧。 */
    private static void syncChunkState(ServerLevel level, StorageGeneratorIndex.Entry entry,
                                       StorageGeneratorIndex index) {
        if (level == null || entry == null || index == null || !level.isLoaded(entry.pos())) {
            return;
        }
        BlockEntity blockEntity = level.getBlockEntity(entry.pos());
        if (!(blockEntity instanceof StorageGeneratorBlockEntity generator)) {
            return;
        }
        int blockRevision = generator.chunkRevision();
        Set<Long> blockSelection = generator.chunkSelection();
        int indexRevision = index.chunkRevision(entry.generatorId());
        Set<Long> indexSelection = index.chunkSelection(entry.generatorId());
        if (blockRevision > indexRevision) {
            index.setChunkState(entry.generatorId(), blockRevision, blockSelection);
        } else if (indexRevision > blockRevision || !indexSelection.equals(blockSelection)) {
            generator.setChunkState(indexRevision, indexSelection);
        }
    }

    private static void setBlockState(ServerLevel level, StorageGeneratorIndex.Entry entry,
                                      int revision, Set<Long> selection) {
        if (level == null || entry == null || !level.isLoaded(entry.pos())) {
            return;
        }
        BlockEntity blockEntity = level.getBlockEntity(entry.pos());
        if (blockEntity instanceof StorageGeneratorBlockEntity generator) {
            generator.setChunkState(revision, selection);
        }
    }

    private static Status buildStatus(ServerLevel level, StorageGeneratorIndex.Entry entry,
                                      StorageGeneratorIndex index, Check check,
                                      ServerPlayer viewer) {
        return buildStatus(level, entry, index, check, viewer, false);
    }

    private static Status buildStatus(ServerLevel level, StorageGeneratorIndex.Entry entry,
                                      StorageGeneratorIndex index, Check check,
                                      ServerPlayer viewer, boolean includeTerrain) {
        Set<Long> selection = index.chunkSelection(entry.generatorId());
        boolean owner = viewer != null && entry.owner().equals(viewer.getUUID());
        boolean editable = check.valid() && owner;
        String ownerName = viewer != null && entry.owner().equals(viewer.getUUID())
                ? viewer.getGameProfile().getName()
                : level.getServer() == null ? entry.owner().toString()
                : level.getServer().getPlayerList().getPlayer(entry.owner()) != null
                ? level.getServer().getPlayerList().getPlayer(entry.owner()).getGameProfile().getName()
                : entry.owner().toString();
        int forced = check.valid() ? 1 + selection.size() : 1;
        GeneratorTerrainMap.Result terrain = includeTerrain
                ? GeneratorTerrainMap.sample(level, entry.pos().getX() >> 4,
                entry.pos().getZ() >> 4)
                : null;
        return new Status(entry.generatorId(), entry.owner(), ownerName, entry.dimension(),
                entry.pos(), entry.controllerPos(), anchorKindKey(level, entry.controllerPos()),
                check.valid(), check.reasonKey(), index.chunkRevision(entry.generatorId()),
                selection, check.valid(), forced, editable, terrain);
    }

    private static String anchorKindKey(ServerLevel level, BlockPos anchorPos) {
        BlockState state = level.getBlockState(anchorPos);
        if (ControllerNetworkAccess.isControllerBlock(state)) {
            return "informationera.generator.anchor.sophisticatedstorage";
        }
        if (TomNetworkAccess.isConnectorBlock(state)) {
            return "informationera.generator.anchor.toms_storage";
        }
        QuantityNetwork network = QuantityNetwork.of(state);
        if (network == QuantityNetwork.AE2) {
            return "informationera.generator.anchor.ae2";
        }
        if (network == QuantityNetwork.RS) {
            return "informationera.generator.anchor.refinedstorage";
        }
        return "informationera.generator.anchor.unknown";
    }

    private static String messageKey(GeneratorChunkPlan.Reject reason) {
        if (reason == null) {
            return "informationera.generator.msg.invalid";
        }
        return switch (reason) {
            case OUT_OF_RANGE -> "informationera.generator.msg.out_of_range";
            case TOO_MANY -> "informationera.generator.msg.too_many";
            case DISCONNECTED -> "informationera.generator.msg.disconnected";
            case BASE_SELECTED -> "informationera.generator.msg.base_selected";
            case NONE -> "informationera.generator.msg.invalid";
        };
    }
}
