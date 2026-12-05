package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DiskFile;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.DriveKey;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 资源管理器的客户端视图模型：把服务端的储存卡磁盘和若干精妙背包磁盘投影成界面用的条目树。
 *
 * <h2>这里没有任何写操作</h2>
 * 所有变更都必须发请求给服务端（见 {@link DiskClient}），服务端执行后回推新的权威状态，
 * 本类被整体重建。因此客户端不可能出现「本地改了但服务端没改」的不一致，也无法凭空造出物品。
 *
 * <h2>多磁盘与节点 key</h2>
 * 储存卡磁盘沿用裸节点 id（{@code r_root}、{@code recyclebin}），保证旧配置仍能打开；
 * 每只背包磁盘使用稳定身份前缀（{@code bp:<uuid>:r_root}）。前缀只用于区分界面/网络节点，
 * 磁盘内部的父子关系、文件夹名和物品数量仍由服务端那份布局决定。
 *
 * <p>左侧主目录按“玩家 / 磁盘”组织：本机玩家节点下只挂自己的盘；每个共享所有者是一个
 * 稳定 UUID 键控的虚拟玩家节点，下面挂他实际共享给我的盘。虚拟玩家节点不参与存取、
 * 导航和路径规则目标。
 */
public final class VirtualFileSystem {

    /** 一块已挂载磁盘在视图里的投影。 */
    private static final class Drive {
        private final String id;
        private final String name;
        private final ItemKey iconKey;
        private final PlayerDisk disk;
        private final String prefix;
        private final String rootKey;
        private final String ownerId;
        private final String ownerName;
        private final boolean shared;

        private Drive(String id, String name, ItemKey iconKey, PlayerDisk disk,
                      String ownerId, String ownerName, boolean shared) {
            this.id = id;
            this.name = name;
            this.iconKey = iconKey;
            this.disk = disk;
            this.prefix = DriveKey.CARD.equals(id) ? "" : id + ":";
            this.rootKey = prefix + DiskFolder.ROOT_ID;
            this.ownerId = ownerId == null ? "" : ownerId;
            this.ownerName = ownerName == null ? "" : ownerName;
            this.shared = shared;
        }
    }

    /** 一个界面条目：文件夹或物品文件。 */
    public static final class Entry {
        /** 节点稳定 id；文件夹与文件共用同一命名空间（含磁盘前缀）。 */
        public final String id;
        public final String name;
        public final boolean folder;
        /** 文件才有：该物品在库存中的数量；文件夹为 -1。 */
        public final long count;
        /** 文件夹才有：直接子节点数；文件为 0。 */
        public final int childCount;
        /** 文件才有：物品标识；文件夹为 null。 */
        public final ItemKey itemKey;
        /** 文件才有：物品 id，例如 {@code minecraft:apple}。 */
        public final String itemId;
        /** 显示用类型文本（本地化）。 */
        public final String type;
        public final String modified;
        public final String created;
        public final String author;
        /** 仅文件夹有意义：进入该文件夹所用的 key（等于 id，保留以兼容既有调用点）。 */
        public final String childKey;
        /** 该条目实际所在的父文件夹 key；扁平/子树视图用它定位真实来源。 */
        public final String parentFolderKey;
        /**
         * 快捷方式目标：该功能已取消（文件本身就是物品引用，Alt+拖动即为复制引用），
         * 恒为 null。保留字段是为了不牵动既有的菜单渲染与判定代码。
         */
        public final String shortcutTargetKey;
        /** 回收站内的条目：原父文件夹 id；回收站外为 null。 */
        public final String recycleOrigin;
        /** 该节点当前被剪切，用于虚化显示。 */
        public final boolean cut;
        /** 所属磁盘身份；卡为 {@code card}，背包为 {@code bp:<uuid>}。 */
        public final String driveId;
        /** 磁盘根条目才有：背包物品图标；储存卡盘为 null。 */
        public final ItemKey driveItemKey;

        /** 兼容旧调用点：文件的「大小」语义现在就是数量。 */
        public final long size;

        private Entry(String id, String name, boolean folder, int childCount, long count, ItemKey itemKey,
                      String itemId, String type, String modified, String created, String author,
                      String childKey, String parentFolderKey, String recycleOrigin, boolean cut,
                      String driveId, ItemKey driveItemKey) {
            this.id = id;
            this.name = name;
            this.folder = folder;
            this.childCount = childCount;
            this.count = count;
            this.itemKey = itemKey;
            this.itemId = itemId;
            this.type = type;
            this.modified = modified;
            this.created = created;
            this.author = author;
            this.childKey = childKey;
            this.parentFolderKey = parentFolderKey;
            this.recycleOrigin = recycleOrigin;
            this.cut = cut;
            this.driveId = driveId;
            this.driveItemKey = driveItemKey;
            this.size = folder ? -1L : count;
            this.shortcutTargetKey = null;
        }

        public boolean isRecycleEntry() {
            return recycleOrigin != null;
        }

        /** 是否是某块磁盘的根（磁盘驱动器）。 */
        public boolean isDriveRoot() {
            return folder && DriveKey.isRootKey(childKey);
        }
    }

    /** 一个文件夹（供导航树与路径解析使用）。 */
    public static final class Folder {
        public final String key;
        public String name;
        public String parentKey;
        public final List<Entry> entries = new ArrayList<>();

        private Folder(String key, String name, String parentKey) {
            this.key = key;
            this.name = name;
            this.parentKey = parentKey;
        }
    }

    private final Map<String, Folder> folders = new LinkedHashMap<>();
    private final Map<String, String> parents = new LinkedHashMap<>();
    private final Map<String, Drive> drives = new LinkedHashMap<>();
    /** 共享所有者节点：稳定 key -> 显示名。key 由所有者 UUID 生成，不用名称。 */
    private final Map<String, String> sharedOwnerNames = new LinkedHashMap<>();
    private final Set<String> cutIds = new HashSet<>();
    private String diskName = "";
    private int recycleCount;

    private VirtualFileSystem() {
    }

    /** 空盘：服务端状态尚未到达时的初始视图（只有「玩家名」这一层）。 */
    public static VirtualFileSystem create() {
        VirtualFileSystem fs = new VirtualFileSystem();
        fs.addHost();
        return fs;
    }

    /** 从服务端镜像构建视图模型：储存卡磁盘 + 全部槽位型磁盘。 */
    public static VirtualFileSystem project(PlayerDisk disk, List<DriveMount> extraDrives,
                                            HolderLookup.Provider registries, Set<String> cut) {
        VirtualFileSystem fs = new VirtualFileSystem();
        if (cut != null) {
            fs.cutIds.addAll(cut);
        }
        fs.addHost();
        if (disk != null) {
            fs.attachCard(disk);
        }
        if (extraDrives != null) {
            for (DriveMount mount : extraDrives) {
                if (mount != null && mount.disk() != null) {
                    fs.attachExtraDrive(mount);
                }
            }
        }
        return fs;
    }

    /** 兼容旧调用点：只有储存卡磁盘。 */
    public static VirtualFileSystem project(PlayerDisk disk, HolderLookup.Provider registries, Set<String> cut) {
        return project(disk, List.of(), registries, cut);
    }

    /** 建一个「玩家名」虚拟目录：它不在磁盘数据里，只是把各块磁盘挂在更上一层。 */
    private void addHost() {
        folders.put(DiskFolder.HOST_ID, new Folder(DiskFolder.HOST_ID, hostName(), null));
        sharedOwnerNames.clear();
    }

    /** 最上层那个目录的名字就是玩家名。 */
    private static String hostName() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return mc == null || mc.player == null ? "" : mc.player.getName().getString();
    }

    private void attachCard(PlayerDisk disk) {
        String id = DriveKey.CARD;
        String rootKey = DiskFolder.ROOT_ID;
        String name = disk.root() == null ? disk.diskName() : disk.root().name();
        Drive drive = new Drive(id, name, null, disk, "", "", false);
        drives.put(id, drive);
        diskName = name;
        Folder host = folders.get(DiskFolder.HOST_ID);
        if (host != null) {
            host.entries.add(new Entry(rootKey, name, true,
                    disk.root() == null ? 0 : disk.childrenOf(DiskFolder.ROOT_ID).size(),
                    -1L, null, null, FileExplorerText.t("informationera.fe.disk_type"),
                    "", "", null, rootKey, DiskFolder.HOST_ID, null, false, id, null));
            parents.put(rootKey, DiskFolder.HOST_ID);
        }
        projectDrive(drive, name, DiskFolder.HOST_ID);
        recycleCount = disk.recycleCount();
    }

    private static boolean isCardMount(DriveMount mount) {
        if (mount == null) {
            return false;
        }
        return (mount.id() != null && mount.id().startsWith("informationera:card/"))
                || (mount.iconKey() != null && "informationera:storage_card".equals(mount.iconKey().itemId()));
    }

    private void attachExtraDrive(DriveMount mount) {
        String id = mount.id();
        String prefix = id + ":";
        String rootKey = prefix + DiskFolder.ROOT_ID;
        String name = clientDriveName(mount);
        String ownerKey = mount.shared()
                ? ensureSharedOwnerNode(mount.ownerId(), mount.ownerName(), id) : DiskFolder.HOST_ID;
        Drive drive = new Drive(id, name, mount.iconKey(), mount.disk(),
                mount.ownerId(), mount.ownerName(), mount.shared());
        drives.put(id, drive);
        Folder parent = folders.get(ownerKey);
        if (parent != null) {
            parent.entries.add(new Entry(rootKey, name, true,
                    mount.disk().root() == null ? 0 : mount.disk().childrenOf(DiskFolder.ROOT_ID).size(),
                    -1L, null, null, FileExplorerText.t(isCardMount(mount)
                            ? "informationera.fe.drive_storage_card" : "informationera.fe.drive_type"),
                    "", "", null, rootKey, ownerKey, null, false, id, mount.iconKey()));
            parents.put(rootKey, ownerKey);
        }
        projectDrive(drive, name, ownerKey);
    }

    /**
     * 共享所有者是虚拟分组节点，不是可存取目录。key 只由真实所有者 UUID / 稳定 drive id
     * 生成，因此同名玩家不会被合并，显示名变化也不会改变节点身份。
     */
    private String ensureSharedOwnerNode(String ownerId, String ownerName, String fallbackDriveId) {
        String stable = ownerId == null || ownerId.isBlank()
                ? "drive/" + (fallbackDriveId == null ? "" : fallbackDriveId) : ownerId;
        String key = "ie_owner:" + stable;
        if (!folders.containsKey(key)) {
            String label = ownerName == null || ownerName.isBlank()
                    ? FileExplorerText.t("informationera.fe.unknown_player") : ownerName;
            folders.put(key, new Folder(key, label, null));
            sharedOwnerNames.put(key, label);
        } else if (ownerName != null && !ownerName.isBlank()) {
            Folder owner = folders.get(key);
            if (owner != null) {
                owner.name = ownerName;
            }
            sharedOwnerNames.put(key, ownerName);
        }
        return key;
    }

    /** 槽位型磁盘的显示名优先用客户端语言重算（自定义名仍在物品组件里，两种语言下都正确）。 */
    private static String clientDriveName(DriveMount mount) {
        if (mount.shared()) {
            // 共享盘的名称由服务端按真实磁盘名下发；不能用图标物品名（可能是通用箱子）。
            return mount.name() == null || mount.name().isBlank() ? mount.id() : mount.name();
        }
        if (mount.iconKey() != null && "informationera:storage_card".equals(mount.iconKey().itemId())) {
            // 附加储存卡使用卡物品作图标，但显示名必须是磁盘自己的名字，不是物品名。
            return mount.name() == null || mount.name().isBlank() ? mount.id() : mount.name();
        }
        if (mount.iconKey() != null) {
            HolderLookup.Provider registries = DiskClient.registryProvider();
            if (registries == null) {
                return mount.name() == null || mount.name().isBlank() ? mount.id() : mount.name();
            }
            ItemStack stack = ItemStacks.stackOf(mount.iconKey(), 1L, registries);
            if (!stack.isEmpty()) {
                String hover = stack.getHoverName().getString();
                if (hover != null && !hover.isBlank()) {
                    return hover;
                }
            }
        }
        return mount.name() == null || mount.name().isBlank() ? mount.id() : mount.name();
    }

    private void projectDrive(Drive drive, String rootName, String parentKey) {
        PlayerDisk disk = drive.disk;
        DiskFolder root = disk.root();
        if (root != null) {
            folders.put(drive.rootKey, new Folder(drive.rootKey, rootName, parentKey));
        }
        for (DiskFolder folder : disk.allFolders()) {
            if (root != null && folder.id().equals(root.id())) {
                continue;
            }
            String key = drive.prefix + folder.id();
            String folderParentKey = folder.parentId() == null ? null : drive.prefix + folder.parentId();
            folders.put(key, new Folder(key, displayFolderName(folder), folderParentKey));
        }
        for (DiskFolder folder : disk.allFolders()) {
            String folderKey = drive.prefix + folder.id();
            Folder target = folders.get(folderKey);
            if (target == null) {
                continue;
            }
            for (String childId : disk.childrenOf(folder.id())) {
                String childKey = drive.prefix + childId;
                parents.put(childKey, folderKey);
                DiskFile file = disk.file(childId);
                if (file != null) {
                    target.entries.add(fileEntry(disk, drive, file, folderKey));
                } else {
                    DiskFolder child = disk.folder(childId);
                    if (child != null) {
                        target.entries.add(folderEntry(disk, drive, child, folderKey));
                    }
                }
            }
        }
    }

    private Entry folderEntry(PlayerDisk disk, Drive drive, DiskFolder folder, String parentFolderKey) {
        String key = drive.prefix + folder.id();
        String origin = disk.isUnderRecycleBin(folder.id()) ? parents.get(key) : null;
        return new Entry(key, displayFolderName(folder), true, disk.childrenOf(folder.id()).size(), -1L, null, null,
                FileExplorerText.t("informationera.fe.folder_type"),
                formatTime(folder.updatedAt()), formatTime(folder.createdAt()), null,
                key, parentFolderKey, origin, cutIds.contains(key), drive.id, null);
    }

    /**
     * 文件夹的显示名。
     *
     * <p>预置分类文件夹在磁盘里存的是英文默认名，显示时换成玩家语言；
     * 一旦玩家改过名（名字不再等于默认值），就按玩家的命名显示，不再覆盖。
     */
    private static String displayFolderName(DiskFolder folder) {
        String key = DiskFolder.presetTranslationKey(folder.id());
        if (key == null) {
            // 根目录用磁盘名（也就是玩家名字）呈现。
            return folder.name();
        }
        String defaultName = DiskFolder.presetDefaultName(folder.id());
        if (defaultName != null && defaultName.equals(folder.name())) {
            return FileExplorerText.t(key);
        }
        return folder.name();
    }

    private Entry fileEntry(PlayerDisk disk, Drive drive, DiskFile file, String parentFolderKey) {
        String key = drive.prefix + file.id();
        long count = disk.quantityOf(file.key());
        String origin = disk.isUnderRecycleBin(file.id()) ? parents.get(key) : null;
        // 名字直接来自磁盘：入库时就写的是物品的显示名，所以这里原样显示。
        return new Entry(key, file.name(), false, 0, count, file.key(),
                file.key().itemId(),
                FileExplorerText.t("informationera.fe.item_type"),
                formatTime(file.updatedAt()), formatTime(file.createdAt()), null,
                null, parentFolderKey, origin, cutIds.contains(key), drive.id, null);
    }

    /** 展示用物品栈：数量已夹到堆叠上限，真实数量由 {@link #overlayTextOf} 呈现。 */
    public ItemStack iconStackOf(Entry entry, HolderLookup.Provider registries) {
        if (entry == null) {
            return ItemStack.EMPTY;
        }
        if (entry.folder) {
            ItemKey icon = entry.driveItemKey != null
                    ? entry.driveItemKey : driveIconKeyOf(entry.childKey);
            return icon == null ? ItemStack.EMPTY : ItemStacks.displayStackOf(icon, 1L, registries);
        }
        if (entry.itemKey == null) {
            return ItemStack.EMPTY;
        }
        // 0 库存的保留文件也要有图标，真实数量由角标显示为 0。
        return ItemStacks.displayStackOf(entry.itemKey, entry.count, registries);
    }

    /** 数量角标文本；少于 2 个返回 null（不需要角标）。 */
    public static String overlayTextOf(Entry entry) {
        return entry == null || entry.folder ? null : ItemStacks.overlayText(entry.count);
    }

    public void setCut(String nodeId, boolean cut) {
        if (nodeId == null) {
            return;
        }
        if (cut) {
            cutIds.add(nodeId);
        } else {
            cutIds.remove(nodeId);
        }
    }

    public void clearCut() {
        cutIds.clear();
    }

    public String diskName() {
        if (!diskName.isEmpty()) {
            return diskName;
        }
        for (Drive drive : drives.values()) {
            return drive.name;
        }
        return "";
    }

    public int recycleCount() {
        return recycleCount;
    }

    /** 显示名重命名（仅改内存视图；真正持久化由服务端状态推回时覆盖）。 */
    public void setDiskName(String name) {
        if (name != null && !name.isEmpty()) {
            Folder root = folders.get(DiskFolder.ROOT_ID);
            if (root != null) {
                root.name = name;
            }
            this.diskName = name;
            Drive drive = drives.get(DriveKey.CARD);
            if (drive != null) {
                Folder mounted = folders.get(drive.rootKey);
                if (mounted != null) {
                    mounted.name = name;
                }
            }
        }
    }

    public Folder folder(String key) {
        return key == null ? null : folders.get(key);
    }

    public boolean hasChildFolders(String key) {
        Folder folder = folders.get(key);
        if (folder == null) {
            return false;
        }
        for (Entry entry : folder.entries) {
            if (entry.folder) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- 多磁盘

    /** 共享所有者虚拟节点（按所有者稳定身份，不含本机玩家）。 */
    public List<String> sharedOwnerKeys() {
        return new ArrayList<>(sharedOwnerNames.keySet());
    }

    /** 是否是共享所有者虚拟节点；这类节点不能作为导航/存取/路径目标。 */
    public boolean isSharedOwnerKey(String key) {
        return key != null && sharedOwnerNames.containsKey(key);
    }

    /** 共享所有者显示名；不是所有者节点返回空串。 */
    public String sharedOwnerName(String key) {
        String name = sharedOwnerNames.get(key);
        return name == null ? "" : name;
    }

    /** 节点是否属于共享所有者的子树（用于自动展开，不代表它可导航）。 */
    public boolean isWithinSharedOwner(String key) {
        String current = key;
        Set<String> visited = new HashSet<>();
        while (current != null && visited.add(current)) {
            if (isSharedOwnerKey(current)) {
                return true;
            }
            Folder folder = folders.get(current);
            current = folder == null ? null : folder.parentKey;
        }
        return false;
    }

    /** 按稳定条目 id 查找当前视图里的最新条目；视图已不含该节点时返回 null。 */
    public Entry entryById(String id) {
        if (id == null) {
            return null;
        }
        for (Folder folder : folders.values()) {
            for (Entry entry : folder.entries) {
                if (id.equals(entry.id)) {
                    return entry;
                }
            }
        }
        return null;
    }

    /** 节点 key 所属磁盘身份；虚拟玩家/所有者节点不属于任何磁盘，返回 null。 */
    public String driveIdOf(String key) {
        if (isSharedOwnerKey(key)) {
            return null;
        }
        return DriveKey.driveIdOf(key);
    }

    /** 某块磁盘的根 key；未知磁盘返回 null。 */
    public String driveRootKey(String driveId) {
        Drive drive = drives.get(driveId);
        return drive == null ? null : drive.rootKey;
    }

    /** 节点所在磁盘的根 key；未知节点返回 null。 */
    public String driveRootKeyOf(String key) {
        Drive drive = drives.get(driveIdOf(key));
        return drive == null ? null : drive.rootKey;
    }

    /** 节点所在磁盘的回收站 key。 */
    public String recycleKeyOf(String key) {
        Drive drive = drives.get(driveIdOf(key));
        return drive == null ? null : drive.prefix + DiskFolder.RECYCLE_ID;
    }

    /** 是否是某块磁盘的根。 */
    public boolean isDriveRoot(String key) {
        Drive drive = drives.get(driveIdOf(key));
        return drive != null && drive.rootKey.equals(key);
    }

    /** 磁盘根对应的背包物品图标；卡磁盘/普通子文件夹返回 null（沿用原图标）。 */
    public ItemKey driveIconKeyOf(String key) {
        Drive drive = drives.get(driveIdOf(key));
        if (drive == null || drive.iconKey == null || !drive.rootKey.equals(key)) {
            return null;
        }
        return drive.iconKey;
    }

    public String driveName(String driveId) {
        Drive drive = drives.get(driveId);
        return drive == null ? "" : drive.name;
    }

    /** 当前视图里所有磁盘的根 key。 */
    public List<String> driveRoots() {
        List<String> roots = new ArrayList<>();
        for (Drive drive : drives.values()) {
            roots.add(drive.rootKey);
        }
        return roots;
    }

    /** 当前节点所属磁盘的根；节点未知时返回 null。 */
    public String activeRootKey(String key) {
        return driveRootKeyOf(key);
    }

    /** {@code key} 是否就是 {@code ancestor} 或位于它的子树里。 */
    public boolean isWithin(String key, String ancestor) {
        if (key == null || ancestor == null) {
            return false;
        }
        if (key.equals(ancestor)) {
            return true;
        }
        Set<String> visited = new HashSet<>();
        String current = key;
        while (current != null && visited.add(current)) {
            Folder folder = folders.get(current);
            if (folder == null || folder.parentKey == null) {
                return false;
            }
            if (folder.parentKey.equals(ancestor)) {
                return true;
            }
            current = folder.parentKey;
        }
        return false;
    }

    public List<Entry> childFolders(String key) {
        List<Entry> result = new ArrayList<>();
        Folder folder = folders.get(key);
        if (folder == null) {
            return result;
        }
        for (Entry entry : folder.entries) {
            if (entry.folder) {
                result.add(entry);
            }
        }
        return result;
    }

    /** 用显示名或 id 解析出文件夹 key，找不到返回 null。 */
    public String resolve(String input) {
        if (input == null) {
            return null;
        }
        String trimmed = input.trim();
        if (folders.containsKey(trimmed)) {
            return trimmed;
        }
        for (Folder folder : folders.values()) {
            if (folder.name.equalsIgnoreCase(trimmed) || folder.key.equalsIgnoreCase(trimmed)) {
                return folder.key;
            }
        }
        return null;
    }

    /** 兼容旧调用点。 */
    public boolean hasName(String folderKey, String name) {
        return contains(folderKey, name);
    }

    public boolean contains(String folderKey, String name) {
        Folder folder = folders.get(folderKey);
        if (folder == null) {
            return false;
        }
        for (Entry entry : folder.entries) {
            if (entry.name.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** 自然排序：数字段按数值比较，其余忽略大小写。 */
    public static int naturalCompare(String a, String b) {
        if (a == null) {
            a = "";
        }
        if (b == null) {
            b = "";
        }
        int ia = 0;
        int ib = 0;
        while (ia < a.length() && ib < b.length()) {
            char ca = a.charAt(ia);
            char cb = b.charAt(ib);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int ja = ia;
                while (ja < a.length() && Character.isDigit(a.charAt(ja))) {
                    ja++;
                }
                int jb = ib;
                while (jb < b.length() && Character.isDigit(b.charAt(jb))) {
                    jb++;
                }
                int cmp = compareNumeric(a.substring(ia, ja), b.substring(ib, jb));
                if (cmp != 0) {
                    return cmp;
                }
                ia = ja;
                ib = jb;
            } else {
                char ua = Character.toUpperCase(ca);
                char ub = Character.toUpperCase(cb);
                if (ua != ub) {
                    return ua - ub;
                }
                ia++;
                ib++;
            }
        }
        return (a.length() - ia) - (b.length() - ib);
    }

    private static int compareNumeric(String a, String b) {
        int sa = 0;
        int sb = 0;
        while (sa < a.length() - 1 && a.charAt(sa) == '0') {
            sa++;
        }
        while (sb < b.length() - 1 && b.charAt(sb) == '0') {
            sb++;
        }
        String ta = a.substring(sa);
        String tb = b.substring(sb);
        if (ta.length() != tb.length()) {
            return ta.length() - tb.length();
        }
        return ta.compareTo(tb);
    }

    /** 时间戳的友好显示。 */
    static String formatTime(long millis) {
        if (millis <= 0L) {
            return "";
        }
        long delta = System.currentTimeMillis() - millis;
        if (delta < 60_000L) {
            return FileExplorerText.t("informationera.fe.just_now");
        }
        return String.format(Locale.ROOT, "%1$tY-%1$tm-%1$td %1$tH:%1$tM", millis);
    }

    public List<Folder> allFolders() {
        return new ArrayList<>(folders.values());
    }

    /**
     * 全盘物品条目（跳过回收站子树）。默认覆盖所有已挂载磁盘，仅供需要全视图的调用方；
     * 资源管理器筛选和路径规则应分别使用当前盘/卡盘的重载。
     */
    public List<Entry> allFileEntries() {
        List<Entry> out = new ArrayList<>();
        for (Drive drive : drives.values()) {
            collectFiles(drive.rootKey, out, new HashSet<>(), 0);
        }
        return out;
    }

    /** 从指定磁盘根开始的物品条目；用于资源管理器当前盘筛选和路径规则卡盘。 */
    public List<Entry> allFileEntries(String rootKey) {
        List<Entry> out = new ArrayList<>();
        collectFiles(rootKey, out, new HashSet<>(), 0);
        return out;
    }

    public List<Entry> allFileEntriesForDrive(String driveId) {
        return allFileEntries(driveRootKey(driveId));
    }

    private void collectFiles(String folderKey, List<Entry> out, Set<String> visited, int depth) {
        if (depth > DiskFolder.MAX_DEPTH || folderKey == null || !visited.add(folderKey)) {
            return;
        }
        Folder folder = folders.get(folderKey);
        if (folder == null) {
            return;
        }
        for (Entry entry : folder.entries) {
            if (entry.folder) {
                String child = entry.childKey != null ? entry.childKey : entry.id;
                if (DriveKey.isRecycleKey(child)) {
                    continue;
                }
                collectFiles(child, out, visited, depth + 1);
            } else {
                out.add(entry);
            }
        }
    }
}
