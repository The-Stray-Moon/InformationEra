package cc.sighs.informationera.block;

import cc.sighs.informationera.server.disk.StorageGeneratorDisks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 储存发生器的方块实体。
 *
 * <p>所有者与稳定发生器 UUID 只在这里持久化；放置时由权威的服务端玩家写入，不从物品数据
 * 或客户端消息推断。磁盘身份只由发生器 UUID 派生，不依赖任一存储模组的方块实体类型。
 */
public class StorageGeneratorBlockEntity extends BlockEntity {

    private static final String TAG_GENERATOR = "GeneratorId";
    private static final String TAG_OWNER = "Owner";
    private static final String TAG_CONTROLLER = "ControllerPos";
    private static final String TAG_CHUNK_REVISION = "ChunkRevision";
    private static final String TAG_CHUNK_SELECTION = "ChunkSelection";

    private UUID generatorId;
    private UUID ownerId;
    private BlockPos controllerPos = BlockPos.ZERO;
    private boolean ready;
    private int chunkRevision;
    private Set<Long> chunkSelection = Set.of();

    public StorageGeneratorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.STORAGE_GENERATOR.get(), pos, state);
    }

    /**
     * 由权威放置写入所有者。非服务端玩家、重复绑定或控制器已被占用时返回 false。
     */
    public boolean bindOwner(ServerPlayer player) {
        if (player == null || ownerId != null || generatorId != null
                || !(level instanceof ServerLevel serverLevel)) {
            return false;
        }
        UUID candidate = UUID.randomUUID();
        if (!StorageGeneratorDisks.bind(serverLevel, worldPosition, candidate, player.getUUID())) {
            return false;
        }
        generatorId = candidate;
        ownerId = player.getUUID();
        controllerPos = worldPosition.below();
        ready = true;
        setChanged();
        return true;
    }

    /** 重新用真实方块与世界索引校验当前绑定；失败时保持不可用。 */
    public void reconcile() {
        ready = StorageGeneratorDisks.reconcile(this);
    }

    public void setReady(boolean ready) {
        this.ready = ready;
    }

    public UUID generatorId() {
        return generatorId;
    }

    public UUID ownerId() {
        return ownerId;
    }

    public BlockPos controllerPos() {
        return controllerPos;
    }

    public boolean isReady() {
        return ready;
    }

    public int chunkRevision() {
        return chunkRevision;
    }

    public Set<Long> chunkSelection() {
        return chunkSelection;
    }

    /** 与服务端索引镜像附加区块配置；调用方已完成所有权、半径、连通性与 revision 校验。 */
    public void setChunkState(int revision, Set<Long> selection) {
        int safeRevision = Math.max(0, revision);
        Set<Long> safeSelection = selection == null ? Set.of() : Set.copyOf(selection);
        if (chunkRevision == safeRevision && chunkSelection.equals(safeSelection)) {
            return;
        }
        chunkRevision = safeRevision;
        chunkSelection = safeSelection;
        setChanged();
    }

    @Override
    public void onLoad() {
        super.onLoad();
        reconcile();
        if (level instanceof ServerLevel serverLevel && serverLevel.getServer() != null) {
            // 强加载票据/区块加载可能需要到下一 tick 才稳定；延迟恢复索引与附加票据。
            serverLevel.getServer().execute(
                    () -> StorageGeneratorDisks.restorePanel(serverLevel, worldPosition));
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (generatorId != null) {
            tag.putUUID(TAG_GENERATOR, generatorId);
        }
        if (ownerId != null) {
            tag.putUUID(TAG_OWNER, ownerId);
        }
        tag.putLong(TAG_CONTROLLER, controllerPos.asLong());
        tag.putInt(TAG_CHUNK_REVISION, Math.max(0, chunkRevision));
        long[] selection = new long[chunkSelection.size()];
        int index = 0;
        for (Long chunk : chunkSelection) {
            selection[index++] = chunk == null ? 0L : chunk;
        }
        tag.putLongArray(TAG_CHUNK_SELECTION, selection);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        generatorId = tag.hasUUID(TAG_GENERATOR) ? tag.getUUID(TAG_GENERATOR) : null;
        ownerId = tag.hasUUID(TAG_OWNER) ? tag.getUUID(TAG_OWNER) : null;
        controllerPos = tag.contains(TAG_CONTROLLER)
                ? BlockPos.of(tag.getLong(TAG_CONTROLLER)) : BlockPos.ZERO;
        chunkRevision = Math.max(0, tag.getInt(TAG_CHUNK_REVISION));
        LinkedHashSet<Long> selection = new LinkedHashSet<>();
        for (long chunk : tag.getLongArray(TAG_CHUNK_SELECTION)) {
            selection.add(chunk);
        }
        chunkSelection = Set.copyOf(selection);
        ready = false;
    }
}
