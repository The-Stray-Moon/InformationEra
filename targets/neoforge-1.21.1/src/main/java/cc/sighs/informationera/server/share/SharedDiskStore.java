package cc.sighs.informationera.server.share;

import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.share.ShareAcl;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 世界级共享 ACL 存档。
 *
 * <p>按共享条目持久化：条目 id、所有者、真实储存绑定、显示名、图标引用与按文件夹的规则。
 * 存档从不用玩家名或 {@code card} 字面量索引；卡用卡 UUID，第三方用稳定 drive id。
 * ACL 独立于玩家在线状态，因此所有者离线时接收者仍能按真实储存访问储存卡磁盘。
 */
public final class SharedDiskStore extends SavedData {

    private static final String DATA_NAME = "informationera_shares";
    private static final String TAG_ENTRIES = "entries";
    private static final int MAX_ENTRIES = 1024;

    private final Map<UUID, SharedEntry> entries = new LinkedHashMap<>();

    public static SharedDiskStore get(MinecraftServer server) {
        if (server == null) {
            return null;
        }
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return null;
        }
        return overworld.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(SharedDiskStore::new, SharedDiskStore::load), DATA_NAME);
    }

    public SharedEntry entry(UUID entryId) {
        return entryId == null ? null : entries.get(entryId);
    }

    public SharedEntry findByBinding(UUID owner, String kind, String bindingId) {
        if (owner == null || kind == null || bindingId == null) {
            return null;
        }
        for (SharedEntry entry : entries.values()) {
            if (entry.owner().equals(owner) && entry.bindingKind().equals(kind)
                    && entry.bindingId().equals(bindingId)) {
                return entry;
            }
        }
        return null;
    }

    /** 按真实储存键找条目；同一块盘只允许一个共享记录。 */
    public SharedEntry findByStorage(String storageKey) {
        if (storageKey == null) {
            return null;
        }
        for (SharedEntry entry : entries.values()) {
            if (entry.storageKey().equals(storageKey)) {
                return entry;
            }
        }
        return null;
    }

    public SharedEntry findOrCreate(UUID owner, String ownerName, String kind, String bindingId,
                                    String storageKey, String diskName, ItemKey icon) {
        SharedEntry existing = findByBinding(owner, kind, bindingId);
        if (existing != null) {
            existing.refreshOwnerName(ownerName);
            existing.setDiskName(diskName);
            if (icon != null) {
                existing.setIcon(icon);
            }
            setDirty();
            return existing;
        }
        if (entries.size() >= MAX_ENTRIES) {
            return null;
        }
        SharedEntry created = new SharedEntry(UUID.randomUUID(), owner, ownerName, kind, bindingId,
                storageKey, diskName, icon == null ? "" : icon.itemId(),
                icon == null ? "" : icon.nbt(), new ShareAcl(owner));
        entries.put(created.entryId(), created);
        setDirty();
        return created;
    }

    public Collection<SharedEntry> all() {
        return List.copyOf(entries.values());
    }

    public boolean remove(UUID entryId) {
        if (entryId == null || entries.remove(entryId) == null) {
            return false;
        }
        setDirty();
        return true;
    }

    /**
     * 乐观并发保存：只有提交的 revision 与当前一致时才替换，并自增 revision。
     *
     * @return 成功后的新 revision；冲突或条目不存在返回 -1
     */
    public int replaceAcl(UUID entryId, int expectedRevision, ShareAcl incoming) {
        SharedEntry entry = entries.get(entryId);
        if (entry == null || incoming == null || entry.acl().revision() != expectedRevision) {
            return -1;
        }
        ShareAcl current = entry.acl();
        Map<String, List<cc.sighs.informationera.share.ShareRule>> copied =
                new LinkedHashMap<>(incoming.folders());
        for (String folderId : new ArrayList<>(current.folders().keySet())) {
            current.clearFolder(folderId);
        }
        for (Map.Entry<String, List<cc.sighs.informationera.share.ShareRule>> folder
                : copied.entrySet()) {
            current.setRules(folder.getKey(), folder.getValue());
        }
        current.setRevision(expectedRevision + 1);
        setDirty();
        return current.revision();
    }

    /** 所有者转手时清空 ACL；由服务端在真实挂载时调用。 */
    public void revokeOnTransfer(UUID entryId, UUID newOwner, String newOwnerName) {
        SharedEntry entry = entries.get(entryId);
        if (entry != null && entry.transferOwnership(newOwner, newOwnerName)) {
            setDirty();
        }
    }

    public int size() {
        return entries.size();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        CompoundTag all = new CompoundTag();
        for (SharedEntry entry : entries.values()) {
            all.put(entry.entryId().toString(), entry.save());
        }
        tag.put(TAG_ENTRIES, all);
        tag.putInt("version", 1);
        return tag;
    }

    private static SharedDiskStore load(CompoundTag tag, HolderLookup.Provider registries) {
        SharedDiskStore store = new SharedDiskStore();
        CompoundTag all = tag.getCompound(TAG_ENTRIES);
        for (String key : all.getAllKeys()) {
            if (store.entries.size() >= MAX_ENTRIES) {
                break;
            }
            SharedEntry entry = SharedEntry.load(all.getCompound(key));
            if (entry != null) {
                store.entries.put(entry.entryId(), entry);
            }
        }
        return store;
    }

    /** 测试入口：不经过世界数据存储，直接读写同一份 NBT 结构。 */
    public static SharedDiskStore loadForTest(CompoundTag tag) {
        return load(tag, null);
    }

    public static SharedDiskStore createForTest() {
        return new SharedDiskStore();
    }

    /** 测试/持久化检查：返回所有条目的快照。 */
    public List<SharedEntry> entriesForTest() {
        return new ArrayList<>(entries.values());
    }
}
