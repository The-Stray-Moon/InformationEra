package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 世界级的「控制器 ↔ 发生器」唯一索引。
 *
 * <p>一个控制器最多对应一台发生器。索引按发生器 UUID 与控制器位置双向保存，存档加载时
 * 拒绝重复的控制器/位置；只有能证明旧记录已经失效（方块/方块实体不存在）时，新的发生器
 * 才能接管同一控制器。索引只保存稳定身份和位置，不保存任何库存。
 */
public final class StorageGeneratorIndex extends SavedData {

    private static final String DATA_NAME = "informationera_storage_generators";
    private static final String TAG_ENTRIES = "Generators";
    private static final String TAG_GENERATOR = "Generator";
    private static final String TAG_OWNER = "Owner";
    private static final String TAG_DIMENSION = "Dimension";
    private static final String TAG_POS = "Pos";
    private static final String TAG_CONTROLLER = "Controller";
    private static final String TAG_TOPOLOGIES = "Topologies";
    private static final String TAG_NODES = "Nodes";
    private static final String TAG_INVENTORIES = "Inventories";
    private static final String TAG_CHUNK_LOADS = "ChunkLoads";
    private static final String TAG_REVISION = "Revision";
    private static final String TAG_SELECTION = "Selection";

    private final Map<UUID, Entry> byGenerator = new LinkedHashMap<>();
    private final Map<String, UUID> byController = new LinkedHashMap<>();
    private final Map<String, UUID> byPosition = new LinkedHashMap<>();
    private final Map<UUID, GeneratorTopology.Baseline> baselines = new LinkedHashMap<>();
    private final Map<UUID, Set<Long>> chunkSelections = new LinkedHashMap<>();
    private final Map<UUID, Integer> chunkRevisions = new LinkedHashMap<>();

    public static StorageGeneratorIndex get(MinecraftServer server) {
        if (server == null) {
            return null;
        }
        return get(server.overworld());
    }

    /**
     * 从任意服务端世界取得覆盖世界级索引。
     *
     * <p>主世界自身在构造期间还不在 {@code MinecraftServer.levels} 里，因此票据校验不能只走
     * {@link MinecraftServer#overworld()}；传入的世界本身就是主世界时直接使用它的数据存储。
     */
    public static StorageGeneratorIndex get(ServerLevel level) {
        if (level == null) {
            return null;
        }
        MinecraftServer server = level.getServer();
        ServerLevel overworld = server == null ? null : server.overworld();
        if (overworld == null && Level.OVERWORLD.equals(level.dimension())) {
            overworld = level;
        }
        if (overworld == null) {
            return null;
        }
        return overworld.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(StorageGeneratorIndex::new, StorageGeneratorIndex::load),
                DATA_NAME);
    }

    /** 一根发生器与它所在控制器、所有者的稳定记录。 */
    public record Entry(UUID generatorId, UUID owner, String dimension,
                        BlockPos pos, BlockPos controllerPos) {
        public Entry {
            Objects.requireNonNull(generatorId, "generatorId");
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(pos, "pos");
            Objects.requireNonNull(controllerPos, "controllerPos");
            if (dimension.isBlank()) {
                throw new IllegalArgumentException("dimension is required");
            }
        }

        String positionKey() {
            return dimension + "|" + pos.asLong();
        }

        String controllerKey() {
            return dimension + "|" + controllerPos.asLong();
        }

        public boolean sameMachine(Entry other) {
            return other != null
                    && generatorId.equals(other.generatorId)
                    && owner.equals(other.owner)
                    && dimension.equals(other.dimension)
                    && pos.equals(other.pos)
                    && controllerPos.equals(other.controllerPos);
        }
    }

    public Entry find(UUID generatorId) {
        return generatorId == null ? null : byGenerator.get(generatorId);
    }

    public Entry findByPosition(String dimension, BlockPos pos) {
        if (dimension == null || pos == null) {
            return null;
        }
        UUID id = byPosition.get(dimension + "|" + pos.asLong());
        return id == null ? null : byGenerator.get(id);
    }

    public Entry findByController(String dimension, BlockPos controllerPos) {
        if (dimension == null || controllerPos == null) {
            return null;
        }
        UUID id = byController.get(dimension + "|" + controllerPos.asLong());
        return id == null ? null : byGenerator.get(id);
    }

    public List<Entry> entries() {
        return List.copyOf(byGenerator.values());
    }

    public List<Entry> entriesFor(UUID owner) {
        if (owner == null) {
            return List.of();
        }
        List<Entry> result = new ArrayList<>();
        for (Entry entry : byGenerator.values()) {
            if (owner.equals(entry.owner())) {
                result.add(entry);
            }
        }
        return List.copyOf(result);
    }

    /** 已证明的网络拓扑；没有基线（旧存档或从未完整解析）时返回 null。 */
    public GeneratorTopology.Baseline baseline(UUID generatorId) {
        return generatorId == null ? null : baselines.get(generatorId);
    }

    /** 记录新的完整拓扑；只有确认无人共享同一真实库存后才应调用。 */
    public void setBaseline(UUID generatorId, GeneratorTopology.Baseline baseline) {
        if (generatorId == null || baseline == null) {
            return;
        }
        GeneratorTopology.Baseline existing = baselines.get(generatorId);
        if (existing != null
                && existing.nodes().equals(baseline.nodes())
                && existing.inventories().equals(baseline.inventories())) {
            return;
        }
        baselines.put(generatorId, baseline);
        setDirty();
    }

    /** 已保存的附加强加载区块；没有记录时返回空集合。 */
    public Set<Long> chunkSelection(UUID generatorId) {
        if (generatorId == null) {
            return Set.of();
        }
        Set<Long> selection = chunkSelections.get(generatorId);
        return selection == null ? Set.of() : Set.copyOf(selection);
    }

    /** 附加区块配置的 revision；没有记录时为 0。 */
    public int chunkRevision(UUID generatorId) {
        if (generatorId == null) {
            return 0;
        }
        Integer revision = chunkRevisions.get(generatorId);
        return revision == null ? 0 : revision;
    }

    /**
     * 原子写入一台发生器的附加区块选择与 revision。
     *
     * <p>只接受索引中已登记的发生器；不会为未知 UUID 创建记录。调用方必须先完成
     * 所有者、运行态、revision 与连通性校验。
     */
    public boolean setChunkState(UUID generatorId, int revision, Set<Long> selection) {
        if (generatorId == null || !byGenerator.containsKey(generatorId)) {
            return false;
        }
        int safeRevision = Math.max(0, revision);
        Set<Long> safeSelection = selection == null ? Set.of() : Set.copyOf(selection);
        Set<Long> existing = chunkSelections.get(generatorId);
        Integer existingRevision = chunkRevisions.get(generatorId);
        if ((existingRevision == null ? 0 : existingRevision) == safeRevision
                && (existing == null ? Set.of() : existing).equals(safeSelection)) {
            return false;
        }
        chunkRevisions.put(generatorId, safeRevision);
        chunkSelections.put(generatorId, safeSelection);
        setDirty();
        return true;
    }

    /** 删除附加区块记录；方块拆除或记录损坏时调用。 */
    public void clearChunkState(UUID generatorId) {
        if (generatorId == null) {
            return;
        }
        boolean changed = chunkSelections.remove(generatorId) != null;
        changed |= chunkRevisions.remove(generatorId) != null;
        if (changed) {
            setDirty();
        }
    }

    /** 该位置是否已被另一台发生器的已证明拓扑覆盖。 */
    public boolean anchorCoveredByOther(String dimension, BlockPos anchor, UUID self) {
        if (dimension == null || anchor == null) {
            return false;
        }
        long key = anchor.asLong();
        for (Map.Entry<UUID, GeneratorTopology.Baseline> entry : baselines.entrySet()) {
            if (self != null && self.equals(entry.getKey())) {
                continue;
            }
            Entry owner = byGenerator.get(entry.getKey());
            if (owner == null || !owner.dimension().equals(dimension)) {
                continue;
            }
            if (entry.getValue().all().contains(key)) {
                return true;
            }
        }
        return false;
    }

    /** 按索引登记顺序判断 {@code first} 是否早于 {@code second}。 */
    public boolean isEarlier(UUID first, UUID second) {
        if (first == null || second == null || first.equals(second)) {
            return false;
        }
        for (UUID id : byGenerator.keySet()) {
            if (id.equals(first)) {
                return true;
            }
            if (id.equals(second)) {
                return false;
            }
        }
        return false;
    }

    /**
     * 登记一根发生器。
     *
     * @param isLive 用来判断同一控制器上的旧记录是否仍然真实存在；不能证明失效时拒绝接管
     * @return true 表示登记成功；控制器已被另一台真实发生器占用时返回 false
     */
    public boolean claim(Entry candidate, Predicate<Entry> isLive) {
        if (candidate == null) {
            return false;
        }
        Entry existing = byGenerator.get(candidate.generatorId());
        if (existing != null) {
            return existing.sameMachine(candidate);
        }
        UUID controllerOwner = byController.get(candidate.controllerKey());
        if (controllerOwner != null && !controllerOwner.equals(candidate.generatorId())) {
            Entry other = byGenerator.get(controllerOwner);
            if (other != null) {
                boolean live = true;
                if (isLive != null) {
                    try {
                        live = isLive.test(other);
                    } catch (RuntimeException failure) {
                        // 无法判断旧记录是否失效时保守拒绝，不抢占控制器。
                        live = true;
                    }
                }
                if (live) {
                    return false;
                }
                release(other.generatorId());
            } else {
                byController.remove(candidate.controllerKey());
            }
        }
        Entry atPosition = findByPosition(candidate.dimension(), candidate.pos());
        if (atPosition != null && !atPosition.generatorId().equals(candidate.generatorId())) {
            return false;
        }
        byGenerator.put(candidate.generatorId(), candidate);
        byController.put(candidate.controllerKey(), candidate.generatorId());
        byPosition.put(candidate.positionKey(), candidate.generatorId());
        setDirty();
        return true;
    }

    public boolean release(UUID generatorId) {
        Entry entry = generatorId == null ? null : byGenerator.remove(generatorId);
        if (entry == null) {
            return false;
        }
        byController.remove(entry.controllerKey(), generatorId);
        byPosition.remove(entry.positionKey(), generatorId);
        baselines.remove(generatorId);
        chunkSelections.remove(generatorId);
        chunkRevisions.remove(generatorId);
        setDirty();
        return true;
    }

    public boolean releaseAt(String dimension, BlockPos pos) {
        Entry entry = findByPosition(dimension, pos);
        return entry != null && release(entry.generatorId());
    }

    public boolean isEmpty() {
        return byGenerator.isEmpty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        write(tag);
        return tag;
    }

    void write(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Entry entry : byGenerator.values()) {
            CompoundTag encoded = new CompoundTag();
            encoded.putUUID(TAG_GENERATOR, entry.generatorId());
            encoded.putUUID(TAG_OWNER, entry.owner());
            encoded.putString(TAG_DIMENSION, entry.dimension());
            encoded.putLong(TAG_POS, entry.pos().asLong());
            encoded.putLong(TAG_CONTROLLER, entry.controllerPos().asLong());
            list.add(encoded);
        }
        tag.put(TAG_ENTRIES, list);
        ListTag topologies = new ListTag();
        for (Map.Entry<UUID, GeneratorTopology.Baseline> entry : baselines.entrySet()) {
            GeneratorTopology.Baseline baseline = entry.getValue();
            if (baseline == null) {
                continue;
            }
            CompoundTag encoded = new CompoundTag();
            encoded.putUUID(TAG_GENERATOR, entry.getKey());
            encoded.putLongArray(TAG_NODES, toArray(baseline.nodes()));
            encoded.putLongArray(TAG_INVENTORIES, toArray(baseline.inventories()));
            topologies.add(encoded);
        }
        tag.put(TAG_TOPOLOGIES, topologies);
        ListTag chunkLoads = new ListTag();
        for (Map.Entry<UUID, Integer> entry : chunkRevisions.entrySet()) {
            UUID generatorId = entry.getKey();
            if (generatorId == null || !byGenerator.containsKey(generatorId)) {
                continue;
            }
            CompoundTag encoded = new CompoundTag();
            encoded.putUUID(TAG_GENERATOR, generatorId);
            encoded.putInt(TAG_REVISION, Math.max(0, entry.getValue() == null ? 0 : entry.getValue()));
            encoded.putLongArray(TAG_SELECTION,
                    toArray(chunkSelections.getOrDefault(generatorId, Set.of())));
            chunkLoads.add(encoded);
        }
        for (Map.Entry<UUID, Set<Long>> entry : chunkSelections.entrySet()) {
            if (chunkRevisions.containsKey(entry.getKey()) || !byGenerator.containsKey(entry.getKey())) {
                continue;
            }
            CompoundTag encoded = new CompoundTag();
            encoded.putUUID(TAG_GENERATOR, entry.getKey());
            encoded.putInt(TAG_REVISION, 0);
            encoded.putLongArray(TAG_SELECTION, toArray(entry.getValue()));
            chunkLoads.add(encoded);
        }
        tag.put(TAG_CHUNK_LOADS, chunkLoads);
    }

    private static long[] toArray(Set<Long> values) {
        long[] array = new long[values.size()];
        int index = 0;
        for (Long value : values) {
            array[index++] = value == null ? 0L : value;
        }
        return array;
    }

    CompoundTag writeTag() {
        CompoundTag tag = new CompoundTag();
        write(tag);
        return tag;
    }

    static StorageGeneratorIndex load(CompoundTag tag, HolderLookup.Provider registries) {
        return read(tag);
    }

    /** 读取并去重；重复的控制器或位置只保留第一条记录。 */
    static StorageGeneratorIndex read(CompoundTag tag) {
        StorageGeneratorIndex index = new StorageGeneratorIndex();
        ListTag list = tag.getList(TAG_ENTRIES, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag encoded = list.getCompound(i);
            if (!encoded.hasUUID(TAG_GENERATOR) || !encoded.hasUUID(TAG_OWNER)) {
                continue;
            }
            String dimension = encoded.getString(TAG_DIMENSION);
            if (dimension.isEmpty()) {
                continue;
            }
            BlockPos pos = encoded.contains(TAG_POS)
                    ? BlockPos.of(encoded.getLong(TAG_POS)) : null;
            BlockPos controller = encoded.contains(TAG_CONTROLLER)
                    ? BlockPos.of(encoded.getLong(TAG_CONTROLLER)) : null;
            if (pos == null || controller == null) {
                continue;
            }
            Entry entry;
            try {
                entry = new Entry(encoded.getUUID(TAG_GENERATOR), encoded.getUUID(TAG_OWNER),
                        dimension, pos, controller);
            } catch (RuntimeException invalid) {
                continue;
            }
            if (index.byGenerator.containsKey(entry.generatorId())
                    || index.byController.containsKey(entry.controllerKey())
                    || index.byPosition.containsKey(entry.positionKey())) {
                continue;
            }
            index.byGenerator.put(entry.generatorId(), entry);
            index.byController.put(entry.controllerKey(), entry.generatorId());
            index.byPosition.put(entry.positionKey(), entry.generatorId());
        }
        ListTag topologies = tag.getList(TAG_TOPOLOGIES, Tag.TAG_COMPOUND);
        for (int i = 0; i < topologies.size(); i++) {
            CompoundTag encoded = topologies.getCompound(i);
            if (!encoded.hasUUID(TAG_GENERATOR) || !index.byGenerator.containsKey(encoded.getUUID(TAG_GENERATOR))) {
                continue;
            }
            index.baselines.put(encoded.getUUID(TAG_GENERATOR),
                    new GeneratorTopology.Baseline(longSet(encoded.getLongArray(TAG_NODES)),
                            longSet(encoded.getLongArray(TAG_INVENTORIES))));
        }
        ListTag chunkLoads = tag.getList(TAG_CHUNK_LOADS, Tag.TAG_COMPOUND);
        for (int i = 0; i < chunkLoads.size(); i++) {
            CompoundTag encoded = chunkLoads.getCompound(i);
            if (!encoded.hasUUID(TAG_GENERATOR)) {
                continue;
            }
            UUID generatorId = encoded.getUUID(TAG_GENERATOR);
            if (!index.byGenerator.containsKey(generatorId)) {
                continue;
            }
            int revision = Math.max(0, encoded.getInt(TAG_REVISION));
            Set<Long> selection = longSet(encoded.getLongArray(TAG_SELECTION));
            index.chunkRevisions.put(generatorId, revision);
            index.chunkSelections.put(generatorId, selection);
        }
        return index;
    }

    private static Set<Long> longSet(long[] values) {
        Set<Long> result = new LinkedHashSet<>();
        for (long value : values) {
            result.add(value);
        }
        return result;
    }

    /** 维度字符串对应的服务端世界；无法解析或世界已移除时返回 null。 */
    public static ServerLevel levelOf(MinecraftServer server, String dimension) {
        if (server == null || dimension == null) {
            return null;
        }
        ResourceLocation id = ResourceLocation.tryParse(dimension);
        if (id == null) {
            return null;
        }
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
    }
}
