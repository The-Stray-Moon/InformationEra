package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.DiskInfo;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.item.StorageCardItem;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.util.DeviceSlots;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.Set;
import java.util.UUID;

/** 储存卡磁盘：真实物品在布局库存里，没有槽位 handler。 */
final class CardDiskBackend implements DiskBackend {

    private final ServerPlayer player;
    private final PlayerDiskStore store;
    private final DeviceSlots device;
    private final PlayerDisk disk;
    private final UUID cardId;

    CardDiskBackend(ServerPlayer player, PlayerDiskStore store, DeviceSlots device,
                    PlayerDisk disk, UUID cardId) {
        this.player = player;
        this.store = store;
        this.device = device;
        this.disk = disk;
        this.cardId = cardId;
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
        return disk.diskName();
    }

    @Override
    public ItemStack iconStack() {
        ItemStack card = device.card().copy();
        if (!card.isEmpty()) {
            card.setCount(1);
        }
        return card;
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
        DiskSettingsStore settings = DiskSettingsStore.get(player.getServer());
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
        return taken <= 0L ? ItemStack.EMPTY
                : ItemStacks.stackOf(key, taken, player.registryAccess());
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
        ItemKey key = ItemStacks.keyOf(stack, player.registryAccess());
        if (key == null) {
            return 0L;
        }
        return disk.deposit(null, key, stack.getCount()).isOk() ? stack.getCount() : 0L;
    }

    @Override
    public void save() {
        store.markPlayerDirty(player.getUUID());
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
        return "CardDiskBackend{" + cardId + '}';
    }

    /** 内置玩家设备磁盘 provider。 */
    static final class Provider implements DeviceDiskProvider {

        @Override
        public DiskId identify(ServerPlayer player, PlayerDiskStore store, DeviceSlots device) {
            if (player == null || store == null || device == null || device.card().isEmpty()) {
                return null;
            }
            return DiskId.CARD;
        }

        @Override
        public DiskInfo describe(ServerPlayer player, PlayerDiskStore store, DeviceSlots device) {
            if (identify(player, store, device) == null) {
                return null;
            }
            try {
                UUID cardId = StorageCardItem.ensureDiskId(device.card());
                PlayerDisk disk = store.diskOfCard(cardId, StorageCardItem.defaultDiskName(cardId));
                return new DiskInfo(DiskId.CARD, Component.literal(disk.diskName()), icon(device),
                        Set.of(DiskCapability.QUANTITY));
            } catch (RuntimeException | LinkageError failure) {
                return null;
            }
        }

        @Override
        public DiskBackend mount(ServerPlayer player, PlayerDiskStore store, DeviceSlots device) {
            if (identify(player, store, device) == null) {
                return null;
            }
            try {
                UUID cardId = StorageCardItem.ensureDiskId(device.card());
                cc.sighs.informationera.server.share.SharedDiskService.reconcileHolder(player,
                        cc.sighs.informationera.server.share.SharedEntry.KIND_CARD, cardId.toString());
                store.adoptLegacyDisk(player.getUUID(), cardId);
                PlayerDisk disk = store.diskOfCard(cardId, StorageCardItem.defaultDiskName(cardId));
                return new CardDiskBackend(player, store, device, disk, cardId);
            } catch (RuntimeException | LinkageError failure) {
                return null;
            }
        }

        private static ItemStack icon(DeviceSlots device) {
            ItemStack card = device.card().copy();
            if (!card.isEmpty()) {
                card.setCount(1);
            }
            return card;
        }
    }
}
