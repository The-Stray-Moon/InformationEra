package cc.sighs.informationera.server.share;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.server.disk.DiskBackend;
import cc.sighs.informationera.server.disk.DiskSettingsStore;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.Set;
import java.util.UUID;

/**
 * 不需要所有者在线的储存卡后端。
 *
 * <p>储存卡真实库存按卡 UUID 存在 {@link PlayerDiskStore}，所以接收者打开共享盘时
 * 直接读这一个存档：没有玩家实体、没有影子库存、也没有按所有者名称或槽位定位。
 * 写入直接落回同一个存档，所有者在任何地方重新插入这张卡都会看到同一份内容。
 */
public final class OfflineCardDiskBackend implements DiskBackend {

    private final MinecraftServer server;
    private final PlayerDiskStore store;
    private final UUID cardId;
    private final PlayerDisk disk;
    private final String displayName;
    private final ItemStack icon;

    public OfflineCardDiskBackend(MinecraftServer server, PlayerDiskStore store, UUID cardId,
                                  PlayerDisk disk, String displayName, ItemStack icon) {
        this.server = server;
        this.store = store;
        this.cardId = cardId;
        this.disk = disk;
        this.displayName = displayName;
        this.icon = icon == null ? ItemStack.EMPTY : icon;
    }

    @Override
    public DiskId id() {
        return DiskId.CARD;
    }

    @Override
    public PlayerDisk disk() {
        return disk;
    }

    @Override
    public String displayName() {
        return displayName;
    }

    @Override
    public ItemStack iconStack() {
        return icon.copy();
    }

    @Override
    public Set<DiskCapability> capabilities() {
        return Set.of(DiskCapability.QUANTITY);
    }

    @Override
    public IItemHandler itemHandler() {
        return null;
    }

    @Override
    public Set<String> storageIdentities() {
        return cardId == null ? null : Set.of("card:" + cardId);
    }

    @Override
    public String settingsStorageId() {
        return cardId == null ? null : "card:" + cardId;
    }

    @Override
    public boolean keepsZeroStockAliases() {
        DiskSettingsStore settings = DiskSettingsStore.get(server);
        return settings == null || settings.keepZeroStock(settingsStorageId());
    }

    @Override
    public boolean rename(String name) {
        return disk.renameDisk(name).isOk();
    }

    @Override
    public long insert(ItemKey key, long amount, String displayName, String folderId) {
        if (key == null || amount <= 0L) {
            return 0L;
        }
        return disk.deposit(folderId, key, amount, displayName).isOk() ? amount : 0L;
    }

    @Override
    public ItemStack extract(ItemKey key, long amount) {
        long taken = withdrawStored(key, amount, null);
        return taken <= 0L ? ItemStack.EMPTY : ItemStacks.stackOf(key, taken, server.registryAccess());
    }

    @Override
    public ItemStack extractRaw(ItemKey key, long amount) {
        return extract(key, amount);
    }

    @Override
    public long count(ItemKey key) {
        return disk.quantityOf(key);
    }

    @Override
    public long discard(ItemKey key, long amount) {
        return disk.withdraw(key, amount);
    }

    @Override
    public long reinsert(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0L;
        }
        ItemKey key = ItemStacks.keyOf(stack, server.registryAccess());
        if (key == null) {
            return 0L;
        }
        return disk.deposit(DiskFolder.ROOT_ID, key, stack.getCount()).isOk() ? stack.getCount() : 0L;
    }

    @Override
    public void save() {
        store.setDirty();
    }

    @Override
    public String ticketStorageId() {
        return cardId == null ? "" : cardId.toString();
    }

    @Override
    public boolean matchesTicketStorage(String storageId) {
        return cardId != null && cardId.toString().equals(storageId);
    }

    @Override
    public OpResult emptyRecycleBin() {
        OpResult result = disk.emptyRecycleBin();
        if (result.isOk()) {
            save();
        }
        return result;
    }

    @Override
    public String toString() {
        return "OfflineCardDiskBackend{" + cardId + '}';
    }
}
