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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 储存卡磁盘：真实物品在布局库存里，没有槽位 handler。
 *
 * <p>第一张卡继续使用 {@link DiskId#CARD}（裸 {@code card} 协议/节点 key 兼容旧存档）；
 * 第二张及以后按卡自身 UUID 使用唯一 {@link DiskId}。每张卡对应独立的 {@link PlayerDisk}，
 * 因此多卡时不会只读写第一张，也不会把不同卡的数据混在一起。
 */
final class CardDiskBackend implements DiskBackend {

    private final ServerPlayer player;
    private final PlayerDiskStore store;
    private final ItemStack card;
    private final PlayerDisk disk;
    private final UUID cardId;
    private final DiskId id;

    CardDiskBackend(ServerPlayer player, PlayerDiskStore store, ItemStack card,
                    PlayerDisk disk, UUID cardId, DiskId id) {
        this.player = player;
        this.store = store;
        this.card = card;
        this.disk = disk;
        this.cardId = cardId;
        this.id = id;
    }

    /** 一张真实安装的卡：槽位、物品栈、UUID 与稳定磁盘身份。 */
    record Installed(int index, ItemStack stack, UUID cardId, DiskId diskId) {
    }

    /**
     * 当前设备里所有真实卡（按槽位顺序，UUID 去重）。第一张用 {@link DiskId#CARD}，
     * 其余用 {@code informationera:card/<uuid>}。
     */
    static List<Installed> installed(ServerPlayer player, PlayerDiskStore store, DeviceSlots device) {
        if (player == null || store == null || device == null) {
            return List.of();
        }
        List<Installed> result = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < device.cardCount(); i++) {
            ItemStack stack = device.cardAt(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            UUID cardId = StorageCardItem.ensureDiskId(stack);
            if (cardId == null || !seen.add(cardId)) {
                continue;
            }
            DiskId diskId = i == 0 ? DiskId.CARD : DiskId.cardDisk(cardId);
            result.add(new Installed(i, stack, cardId, diskId));
        }
        return List.copyOf(result);
    }

    /** 按槽位挂载一张卡；卡 UUID 缺失时先分配并写回真实物品栈。 */
    static CardDiskBackend mountAt(ServerPlayer player, PlayerDiskStore store, DeviceSlots device,
                                   int index, DiskId id) {
        if (player == null || store == null || device == null || id == null) {
            return null;
        }
        ItemStack card = device.cardAt(index);
        if (card == null || card.isEmpty()) {
            return null;
        }
        UUID cardId = StorageCardItem.ensureDiskId(card);
        if (cardId == null) {
            return null;
        }
        if (id.isCard()) {
            if (index != 0) {
                return null;
            }
        } else if (id.isCardDisk()) {
            if (!cardId.equals(id.cardUuid())) {
                return null;
            }
        } else {
            return null;
        }
        cc.sighs.informationera.server.share.SharedDiskService.reconcileHolder(player,
                cc.sighs.informationera.server.share.SharedEntry.KIND_CARD, cardId.toString());
        store.adoptLegacyDisk(player.getUUID(), cardId);
        DiskSettingsStore settings = DiskSettingsStore.get(player.getServer());
        if (settings != null) {
            // 旧卡没有持久所有者时，升级后第一次服务端挂载的持有者成为权威所有者；
            // 客户端不能提交 owner，已有记录也绝不覆盖。
            settings.ensureOwner("card:" + cardId, player.getUUID());
        }
        PlayerDisk disk = store.diskOfCard(cardId, StorageCardItem.defaultDiskName(cardId));
        return new CardDiskBackend(player, store, card, disk, cardId, id);
    }

    @Override
    public DiskId id() {
        return id;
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
        ItemStack icon = card.copy();
        if (!icon.isEmpty()) {
            icon.setCount(1);
        }
        return icon;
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
        OpResult result = disk.renameDisk(name);
        if (!result.isOk()) {
            return false;
        }
        // 卡上的名字副本只给 tooltip 看；真名仍在磁盘数据里，这里写回真实卡栈并持久化设备槽。
        StorageCardItem.applyDiskName(card, disk.diskName());
        store.markPlayerDirty(player.getUUID());
        return true;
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
        return "CardDiskBackend{" + id + ',' + cardId + '}';
    }

    /** 内置玩家设备磁盘 provider：只负责第一张卡；附加卡由 {@link PlayerDiskService} 挂载。 */
    static final class Provider implements DeviceDiskProvider {

        @Override
        public DiskId identify(ServerPlayer player, PlayerDiskStore store, DeviceSlots device) {
            if (player == null || store == null || device == null || device.cardCount() == 0) {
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
                ItemStack card = device.cardAt(0);
                UUID cardId = StorageCardItem.ensureDiskId(card);
                PlayerDisk disk = store.diskOfCard(cardId, StorageCardItem.defaultDiskName(cardId));
                return new DiskInfo(DiskId.CARD, Component.literal(disk.diskName()), icon(card),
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
                return mountAt(player, store, device, 0, DiskId.CARD);
            } catch (RuntimeException | LinkageError failure) {
                return null;
            }
        }

        private static ItemStack icon(ItemStack card) {
            ItemStack icon = card == null ? ItemStack.EMPTY : card.copy();
            if (!icon.isEmpty()) {
                icon.setCount(1);
            }
            return icon;
        }
    }
}
