package cc.sighs.informationera.server.share;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.share.ShareAcl;
import cc.sighs.informationera.share.ShareRule;
import cc.sighs.informationera.share.ShareSubject;
import cc.sighs.informationera.share.ShareAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 一块真实磁盘的共享记录。
 *
 * <p>身份与内容分离：{@code owner}、ACL、显示名和图标是共享元数据；真实库存仍在
 * {@link cc.sighs.informationera.server.PlayerDiskStore}（储存卡 UUID）或第三方 provider
 * 自己的存储里。条目从不创建第二份库存。
 */
public final class SharedEntry {

    public static final String KIND_CARD = "card";
    public static final String KIND_ITEM = "item";

    private final UUID entryId;
    private UUID owner;
    private String ownerName;
    private final String bindingKind;
    private final String bindingId;
    private final String storageKey;
    private String diskName;
    private String iconItemId;
    private String iconNbt;
    private final ShareAcl acl;
    private CompoundTag providerData = new CompoundTag();

    public SharedEntry(UUID entryId, UUID owner, String ownerName, String bindingKind,
                       String bindingId, String storageKey, String diskName,
                       String iconItemId, String iconNbt, ShareAcl acl) {
        this.entryId = entryId;
        this.owner = owner;
        this.ownerName = ownerName == null ? "" : ownerName;
        this.bindingKind = bindingKind;
        this.bindingId = bindingId;
        this.storageKey = storageKey;
        this.diskName = diskName == null ? "" : diskName;
        this.iconItemId = iconItemId == null ? "" : iconItemId;
        this.iconNbt = iconNbt == null ? "" : iconNbt;
        this.acl = acl == null ? new ShareAcl(owner) : acl;
    }

    public UUID entryId() {
        return entryId;
    }

    public UUID owner() {
        return owner;
    }

    public String ownerName() {
        return ownerName;
    }

    public String bindingKind() {
        return bindingKind;
    }

    public String bindingId() {
        return bindingId;
    }

    /** 真实储存绑定键，用于识别同一块盘；不使用显示名或槽位。 */
    public String storageKey() {
        return storageKey;
    }

    public String diskName() {
        return diskName;
    }

    public void setDiskName(String diskName) {
        if (diskName != null && !diskName.isBlank()) {
            this.diskName = diskName;
        }
    }

    /** provider 定义的持久真实储存描述；只由实现 {@code PersistentItemDiskProvider} 的 provider 使用。 */
    public CompoundTag providerData() {
        return providerData.copy();
    }

    public void setProviderData(CompoundTag data) {
        this.providerData = data == null ? new CompoundTag() : data.copy();
    }

    public ItemKey iconKey() {
        if (iconItemId.isEmpty()) {
            return null;
        }
        try {
            return new ItemKey(iconItemId, iconNbt);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public void setIcon(ItemKey icon) {
        iconItemId = icon == null ? "" : icon.itemId();
        iconNbt = icon == null ? "" : icon.nbt();
    }

    public ShareAcl acl() {
        return acl;
    }

    /** 共享盘的虚拟驱动身份；由持久化 entryId 生成，重启后不变。 */
    public DiskId sharedId() {
        return DiskId.of(DiskId.NAMESPACE, "shared/" + entryId);
    }

    public String driveId() {
        return sharedId().wire();
    }

    public boolean isOwner(UUID viewer) {
        return viewer != null && viewer.equals(owner);
    }

    /** 磁盘转手：共享记录改归新持有者并清空旧 ACL，新持有者不继承任何管理权限。 */
    public boolean transferOwnership(UUID newOwner, String newOwnerName) {
        if (newOwner == null || newOwner.equals(owner)) {
            return false;
        }
        this.owner = newOwner;
        this.ownerName = newOwnerName == null ? "" : newOwnerName;
        acl.setOwner(newOwner);
        for (String folderId : new ArrayList<>(acl.folders().keySet())) {
            acl.clearFolder(folderId);
        }
        acl.setRevision(acl.revision() + 1);
        return true;
    }

    public void refreshOwnerName(String name) {
        if (name != null && !name.isBlank()) {
            ownerName = name;
        }
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("entry", entryId.toString());
        tag.putString("owner", owner.toString());
        tag.putString("ownerName", ownerName);
        tag.putString("kind", bindingKind);
        tag.putString("binding", bindingId);
        tag.putString("storage", storageKey);
        tag.putString("name", diskName);
        tag.putString("icon", iconItemId);
        tag.putString("iconNbt", iconNbt);
        tag.putInt("revision", acl.revision());
        CompoundTag folders = new CompoundTag();
        for (Map.Entry<String, List<ShareRule>> entry : acl.folders().entrySet()) {
            ListTag rules = new ListTag();
            for (ShareRule rule : entry.getValue()) {
                CompoundTag ruleTag = new CompoundTag();
                ruleTag.putString("level", rule.access().wire());
                ListTag subjects = new ListTag();
                for (ShareSubject subject : rule.subjects()) {
                    subjects.add(StringTag.valueOf(subject.wire()));
                }
                ruleTag.put("subjects", subjects);
                rules.add(ruleTag);
            }
            folders.put(entry.getKey(), rules);
        }
        tag.put("folders", folders);
        tag.put("providerData", providerData.copy());
        return tag;
    }

    public static SharedEntry load(CompoundTag tag) {
        UUID entryId = parseUuid(tag.getString("entry"));
        UUID owner = parseUuid(tag.getString("owner"));
        String kind = tag.getString("kind");
        String binding = tag.getString("binding");
        if (entryId == null || owner == null || binding.isBlank()
                || (!KIND_CARD.equals(kind) && !KIND_ITEM.equals(kind))) {
            return null;
        }
        Map<String, List<ShareRule>> folders = new LinkedHashMap<>();
        CompoundTag folderTags = tag.getCompound("folders");
        for (String folderId : folderTags.getAllKeys()) {
            List<ShareRule> rules = new ArrayList<>();
            ListTag list = folderTags.getList(folderId, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size() && rules.size() < ShareAcl.MAX_RULES_PER_FOLDER; i++) {
                CompoundTag ruleTag = list.getCompound(i);
                ShareAccess level = ShareAccess.parse(ruleTag.getString("level"));
                List<ShareSubject> subjects = new ArrayList<>();
                ListTag subjectTags = ruleTag.getList("subjects", Tag.TAG_STRING);
                for (int j = 0; j < subjectTags.size() && subjects.size() < ShareRule.MAX_SUBJECTS; j++) {
                    ShareSubject subject = ShareSubject.parse(subjectTags.getString(j));
                    if (subject != null) {
                        subjects.add(subject);
                    }
                }
                rules.add(new ShareRule(subjects, level));
            }
            if (!rules.isEmpty()) {
                folders.put(folderId, rules);
            }
        }
        ShareAcl acl = new ShareAcl(owner, folders, tag.getInt("revision"));
        SharedEntry entry = new SharedEntry(entryId, owner, tag.getString("ownerName"), kind, binding,
                tag.getString("storage"), tag.getString("name"), tag.getString("icon"),
                tag.getString("iconNbt"), acl);
        entry.setProviderData(tag.getCompound("providerData"));
        return entry;
    }

    private static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    @Override
    public String toString() {
        return "SharedEntry{" + entryId + ", " + bindingKind + ":" + bindingId
                + ", owner=" + owner + ", rules=" + acl.ruleCount() + '}';
    }
}
