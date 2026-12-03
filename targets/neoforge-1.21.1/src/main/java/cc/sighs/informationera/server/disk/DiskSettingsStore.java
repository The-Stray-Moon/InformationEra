package cc.sighs.informationera.server.disk;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 按真实磁盘身份持久化的磁盘设置。
 *
 * <p>key 由真实储存生成（储存卡 {@code card:<uuid>}、第三方 {@code drive:<DiskId>}），
 * 不按玩家名、虚拟共享 drive 或界面槽位索引。共享盘使用其真实绑定键，因此所有者与接收者
 * 看到同一份设置；新存档和旧存档中没有记录时 {@link #keepZeroStock(String)} 默认 true。
 */
public final class DiskSettingsStore extends SavedData {

    public static final String DATA_NAME = "informationera_disk_settings";
    private static final String TAG_SETTINGS = "settings";
    private static final int MAX_ENTRIES = 4096;

    /** 单盘设置值；revision 用于拒绝陈旧 UI 提交。 */
    public record Value(boolean keepZeroStock, int revision) {
    }

    private final Map<String, Value> settings = new LinkedHashMap<>();

    public static DiskSettingsStore get(MinecraftServer server) {
        if (server == null) {
            return null;
        }
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return null;
        }
        return overworld.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(DiskSettingsStore::new, DiskSettingsStore::load), DATA_NAME);
    }

    /** 没有记录即默认允许 0 库存保留。 */
    public boolean keepZeroStock(String storageId) {
        Value value = storageId == null ? null : settings.get(storageId);
        return value == null || value.keepZeroStock();
    }

    /** 没有记录视为默认 true / revision 0。 */
    public Value value(String storageId) {
        Value value = storageId == null ? null : settings.get(storageId);
        return value == null ? new Value(true, 0) : value;
    }

    /**
     * 乐观并发写入。
     *
     * @return 新 revision；storageId 非法、条目过多或 revision 过期返回 -1
     */
    public int set(String storageId, boolean keepZeroStock, int expectedRevision) {
        if (storageId == null || storageId.isBlank()
                || !(storageId.startsWith("card:") || storageId.startsWith("drive:"))) {
            return -1;
        }
        if (expectedRevision < 0) {
            return -1;
        }
        Value current = value(storageId);
        if (current.revision() != expectedRevision) {
            return -1;
        }
        if (!settings.containsKey(storageId) && settings.size() >= MAX_ENTRIES) {
            return -1;
        }
        int revision = current.revision() + 1;
        settings.put(storageId, new Value(keepZeroStock, revision));
        setDirty();
        return revision;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag all = new CompoundTag();
        for (Map.Entry<String, Value> entry : settings.entrySet()) {
            CompoundTag value = new CompoundTag();
            value.putBoolean("keepZeroStock", entry.getValue().keepZeroStock());
            value.putInt("revision", entry.getValue().revision());
            all.put(entry.getKey(), value);
        }
        tag.put(TAG_SETTINGS, all);
        tag.putInt("version", 1);
        return tag;
    }

    private static DiskSettingsStore load(CompoundTag tag, HolderLookup.Provider registries) {
        DiskSettingsStore store = new DiskSettingsStore();
        CompoundTag all = tag.getCompound(TAG_SETTINGS);
        for (String key : all.getAllKeys()) {
            if (store.settings.size() >= MAX_ENTRIES) {
                break;
            }
            if (!(key.startsWith("card:") || key.startsWith("drive:"))) {
                continue;
            }
            CompoundTag value = all.getCompound(key);
            store.settings.put(key, new Value(value.getBoolean("keepZeroStock"),
                    Math.max(0, value.getInt("revision"))));
        }
        return store;
    }

    public static DiskSettingsStore loadForTest(CompoundTag tag) {
        return load(tag, null);
    }

    public static DiskSettingsStore createForTest() {
        return new DiskSettingsStore();
    }

    public int size() {
        return settings.size();
    }
}
