package cc.sighs.informationera.server.backpack;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.server.PlayerDiskStore;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.Map;

/**
 * 一只背包磁盘的服务端视图：真实背包库存 + 持久化的文件夹/文件布局。
 *
 * <p>每次进资源管理器或发请求前都先完整读取背包真实内容，再写成布局的数量，
 * 为从未见过的新物品种类在根目录建一个文件。布局本身（文件夹、文件名、文件位置）只增不删，
 * 因此外部的拾取/取出/管道输入不会把玩家的分类整理冲掉。
 */
public final class BackpackDisk {

    private final ServerPlayer player;
    private final PlayerDiskStore store;
    private final BackpackDriveInfo drive;
    private final PlayerDisk disk;
    /** 本次挂载看到的显示名；重命名后立即更新，避免 sync 用旧快照把名字改回去。 */
    private String displayName;

    private BackpackDisk(ServerPlayer player, PlayerDiskStore store, BackpackDriveInfo drive) {
        this.player = player;
        this.store = store;
        this.drive = drive;
        this.disk = store.backpackDisk(drive.id(), drive.displayName());
        this.displayName = drive.displayName();
    }

    /** 按稳定身份挂载；背包已经不在玩家身上时返回 null。 */
    public static BackpackDisk mount(ServerPlayer player, PlayerDiskStore store, String driveId) {
        if (player == null || store == null || driveId == null || driveId.isEmpty()) {
            return null;
        }
        BackpackDriveInfo drive = BackpackDrives.find(player, driveId);
        if (drive == null) {
            return null;
        }
        return mount(player, store, drive);
    }

    /** 用已经扫描到的背包信息挂载，避免回包时反复扫描同一批背包。 */
    public static BackpackDisk mount(ServerPlayer player, PlayerDiskStore store, BackpackDriveInfo drive) {
        if (player == null || store == null || drive == null) {
            return null;
        }
        try {
            // 先完整读取真实库存；读失败时不创建/不更新布局，也不把它当空库存。
            BackpackInventory.Contents contents = drive.inventory().contents(player.registryAccess());
            if (!contents.complete()) {
                return null;
            }
            BackpackDisk mounted = new BackpackDisk(player, store, drive);
            mounted.sync(contents);
            return mounted;
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    public String driveId() {
        return drive.id();
    }

    public ItemKey iconKey() {
        return drive.iconKey();
    }

    public String displayName() {
        return displayName;
    }

    public PlayerDisk disk() {
        return disk;
    }

    public BackpackDriveInfo drive() {
        return drive;
    }

    public BackpackInventory inventory() {
        return drive.inventory();
    }

    public HolderLookup.Provider registries() {
        return player.registryAccess();
    }

    /** 把已经完整读取的真实背包内容同步成布局数量。 */
    private void sync(BackpackInventory.Contents contents) {
        displayName = drive.inventory().displayName();
        java.util.Map<ItemKey, Long> before = new java.util.TreeMap<>(disk.inventory());
        int filesBefore = disk.files().size();
        String nameBefore = disk.diskName();
        disk.syncStock(contents.counts(), contents.names(), DiskFolder.ROOT_ID);
        if (displayName != null && !displayName.isBlank() && !displayName.equals(disk.diskName())) {
            disk.renameDisk(displayName);
        }
        if (!before.equals(disk.inventory()) || filesBefore != disk.files().size()
                || !nameBefore.equals(disk.diskName())) {
            store.markBackpackDirty(drive.id());
        }
    }

    /** 布局有写操作后标记待保存。物品本身由 {@link BackpackInventory} 的方法即时保存。 */
    public void save() {
        store.markBackpackDirty(drive.id());
    }

    /** 重命名磁盘：改背包物品的自定义名，布局根名随之更新。 */
    public boolean rename(String newName) {
        boolean renamed;
        try {
            renamed = drive.inventory().rename(newName);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
        if (renamed) {
            displayName = drive.inventory().displayName();
            if (displayName != null && !displayName.isBlank()) {
                disk.renameDisk(displayName);
            }
            store.markBackpackDirty(drive.id());
        }
        return renamed;
    }

    /** 插入真实背包，返回实际接收数量；布局只增加实际接收的数量。 */
    public long insert(ItemKey key, long amount, String displayName, String folderId) {
        long accepted;
        try {
            accepted = drive.inventory().insert(key, amount, registries());
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
        if (accepted > 0L) {
            // 真实库存是唯一事实源；布局写入异常不能反过来让调用方重试或丢弃已接收物品。
            try {
                disk.deposit(folderId, key, accepted, displayName);
                store.markBackpackDirty(drive.id());
            } catch (RuntimeException | LinkageError ignored) {
                // 下一次扫描会按真实数量重建文件；本次仍按 accepted 扣来源。
            }
        }
        return accepted;
    }

    /** 从真实背包取出，返回实际物品堆；布局按实际取出数量扣减。 */
    public ItemStack extract(ItemKey key, long amount) {
        ItemStack taken;
        try {
            taken = drive.inventory().extract(key, amount, registries());
        } catch (RuntimeException | LinkageError failure) {
            return ItemStack.EMPTY;
        }
        if (!taken.isEmpty()) {
            // 物品已经从真实库存取出；布局异常不能让调用方以为没取出而重复操作。
            try {
                disk.withdraw(key, taken.getCount());
                store.markBackpackDirty(drive.id());
            } catch (RuntimeException | LinkageError ignored) {
                // 下一次扫描会按真实数量修正布局。
            }
        }
        return taken;
    }

    /** 只从真实背包取出，不改布局；确认票据流程在放置成功后才结算别名。 */
    public ItemStack extractRaw(ItemKey key, long amount) {
        return drive.inventory().extract(key, amount, registries());
    }

    /** 彻底丢弃真实背包里的数量（文件被永久删除时）。 */
    public long discard(ItemKey key, long amount) {
        long discarded;
        try {
            discarded = drive.inventory().discard(key, amount, registries());
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
        if (discarded > 0L) {
            store.markBackpackDirty(drive.id());
        }
        return discarded;
    }

    /** 把已经取出的物品原样放回背包（放置失败回滚）。 */
    public long reinsert(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0L;
        }
        ItemKey key = cc.sighs.informationera.util.ItemStacks.keyOf(stack, registries());
        if (key == null) {
            return 0L;
        }
        long accepted = drive.inventory().insert(key, stack.getCount(), registries());
        return accepted;
    }

    /** 预览真实背包里该物品的数量（用于事务前校验）。 */
    public long count(ItemKey key) {
        try {
            return drive.inventory().count(key, registries());
        } catch (RuntimeException | LinkageError failure) {
            return -1L;
        }
    }

    /** 背包真实库存统计；不得把它当作可写库存。 */
    public Map<ItemKey, Long> counts() {
        return drive.inventory().contents(registries()).counts();
    }

    /** 本背包的真实身份（自定义 drive id + 精妙背包 contents UUID）；null 表示不可读。 */
    public java.util.Set<String> identities() {
        try {
            return drive.inventory().identities();
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /**
     * 递归检查本背包库存是否包含目标身份之一。
     *
     * <p>只有 {@link BackpackInventory.Nesting#ABSENT} 才表示完整扫描且未命中；
     * FOUND/UNKNOWN 都必须拒绝嵌套。
     */
    public BackpackInventory.Nesting containsAny(java.util.Set<String> targetIdentities) {
        try {
            return drive.inventory().containsAny(targetIdentities);
        } catch (RuntimeException | LinkageError failure) {
            return BackpackInventory.Nesting.UNKNOWN;
        }
    }

    @Override
    public String toString() {
        return "BackpackDisk{" + drive.id() + "}";
    }
}
