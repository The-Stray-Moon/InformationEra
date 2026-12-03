package cc.sighs.informationera.server.share;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.PersistentItemDiskProvider;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.server.disk.DiskBackend;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 由 {@link PersistentItemDiskProvider} 的真实持久描述重建的槽位型后端。
 *
 * <p>handler 必须由 provider 重建，不是快照；所有写入直接走该 handler，布局仍由
 * {@link PlayerDiskStore} 的 provider 段同步。provider 保存描述数据失败时只影响下一次
 * 离线解析，不会产生第二份库存。
 */
public final class OfflineItemDiskBackend implements DiskBackend {

    private final MinecraftServer server;
    private final PlayerDiskStore store;
    private final SharedEntry entry;
    private final PersistentItemDiskProvider provider;
    private final CompoundTag data;
    private final DiskId id;
    private final PlayerDisk disk;
    private final IItemHandler handler;

    private OfflineItemDiskBackend(MinecraftServer server, PlayerDiskStore store, SharedEntry entry,
                                   PersistentItemDiskProvider provider, CompoundTag data,
                                   DiskId id, PlayerDisk disk, IItemHandler handler) {
        this.server = server;
        this.store = store;
        this.entry = entry;
        this.provider = provider;
        this.data = data;
        this.id = id;
        this.disk = disk;
        this.handler = handler;
    }

    static DiskBackend mount(MinecraftServer server, PlayerDiskStore store, SharedEntry entry,
                             DiskId id, PersistentItemDiskProvider provider, CompoundTag data,
                             IItemHandler handler) {
        if (server == null || store == null || entry == null || id == null || provider == null
                || handler == null) {
            return null;
        }
        PlayerDisk disk = store.providerDisk(id.wire(), entry.diskName());
        try {
            Contents contents = read(handler, server.registryAccess());
            // 离线共享没有可信查看者，无法证明哪些别名可写；外部同步只更新数量并保留布局，
            // 关闭 0 库存后的清理由 ACL 包装后的真实取出路径负责。
            disk.syncStock(contents.counts(), contents.names(), DiskFolder.ROOT_ID);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
        store.markProviderDirty(id.wire());
        return new OfflineItemDiskBackend(server, store, entry, provider, data, id, disk, handler);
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
        return entry.iconKey() == null ? ItemStack.EMPTY
                : ItemStacks.stackOf(entry.iconKey(), 1L, server.registryAccess());
    }

    @Override
    public Set<DiskCapability> capabilities() {
        return Set.of(DiskCapability.ITEM_HANDLER);
    }

    @Override
    public IItemHandler itemHandler() {
        return handler;
    }

    @Override
    public Set<String> storageIdentities() {
        return Set.of("drive:" + id.wire());
    }

    @Override
    public String settingsStorageId() {
        return "drive:" + id.wire();
    }

    @Override
    public boolean keepsZeroStockAliases() {
        cc.sighs.informationera.server.disk.DiskSettingsStore settings =
                cc.sighs.informationera.server.disk.DiskSettingsStore.get(server);
        return settings == null || settings.keepZeroStock(settingsStorageId());
    }

    @Override
    public boolean rename(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        disk.renameDisk(name);
        entry.setDiskName(name.trim());
        store.markProviderDirty(id.wire());
        return true;
    }

    @Override
    public long insert(ItemKey key, long amount, String displayName, String folderId) {
        if (key == null || amount <= 0L) {
            return 0L;
        }
        long accepted;
        try {
            accepted = insertKey(handler, key, amount, server.registryAccess());
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
        if (accepted > 0L) {
            disk.deposit(folderId, key, accepted, displayName);
            save();
        }
        return accepted;
    }

    @Override
    public ItemStack extract(ItemKey key, long amount) {
        ItemStack taken;
        try {
            taken = extractKey(handler, key, amount, server.registryAccess());
        } catch (RuntimeException | LinkageError failure) {
            return ItemStack.EMPTY;
        }
        if (!taken.isEmpty()) {
            withdrawStored(key, taken.getCount(), null);
            save();
        }
        return taken;
    }

    @Override
    public ItemStack extractRaw(ItemKey key, long amount) {
        try {
            ItemStack taken = extractKey(handler, key, amount, server.registryAccess());
            if (!taken.isEmpty()) {
                save();
            }
            return taken;
        } catch (RuntimeException | LinkageError failure) {
            return ItemStack.EMPTY;
        }
    }

    @Override
    public long count(ItemKey key) {
        if (key == null) {
            return 0L;
        }
        try {
            long total = 0L;
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                ItemStack item = handler.getStackInSlot(slot);
                if (!item.isEmpty() && key.equals(ItemStacks.keyOf(item, server.registryAccess()))) {
                    total += item.getCount();
                }
            }
            return total;
        } catch (RuntimeException | LinkageError failure) {
            return -1L;
        }
    }

    @Override
    public long discard(ItemKey key, long amount) {
        return extractRaw(key, amount).getCount();
    }

    @Override
    public long reinsert(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0L;
        }
        try {
            long accepted = insertStack(handler, stack, server.registryAccess());
            if (accepted > 0L) {
                save();
            }
            return accepted;
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    @Override
    public void save() {
        try {
            provider.save(data);
            entry.setProviderData(data);
            SharedDiskStore shares = SharedDiskStore.get(server);
            if (shares != null) {
                shares.setDirty();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // 下一次在线挂载会重新同步真实描述。
        }
        store.markProviderDirty(id.wire());
    }

    @Override
    public boolean allowsDeposit(net.minecraft.server.level.ServerPlayer player, ItemStack stack) {
        return stack != null && !stack.isEmpty();
    }

    @Override
    public String ticketStorageId() {
        return id.wire();
    }

    @Override
    public boolean matchesTicketStorage(String storageId) {
        return id.wire().equals(storageId);
    }

    private record Contents(Map<ItemKey, Long> counts, Map<ItemKey, String> names) {
    }

    private static Contents read(IItemHandler handler, HolderLookup.Provider registries) {
        Map<ItemKey, Long> counts = new LinkedHashMap<>();
        Map<ItemKey, String> names = new LinkedHashMap<>();
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            ItemStack item = handler.getStackInSlot(slot);
            if (item.isEmpty()) {
                continue;
            }
            ItemKey key = ItemStacks.keyOf(item, registries);
            if (key == null) {
                continue;
            }
            counts.merge(key, (long) item.getCount(), Long::sum);
            names.putIfAbsent(key, item.getHoverName().getString());
        }
        return new Contents(counts, names);
    }

    private static long insertKey(IItemHandler handler, ItemKey key, long amount,
                                  HolderLookup.Provider registries) {
        long remaining = amount;
        long accepted = 0L;
        boolean progress = true;
        while (remaining > 0L && progress) {
            progress = false;
            for (int slot = 0; slot < handler.getSlots() && remaining > 0L; slot++) {
                ItemStack input = ItemStacks.stackOf(key, remaining, registries);
                if (input.isEmpty()) {
                    return accepted;
                }
                ItemStack current = handler.getStackInSlot(slot);
                if (!current.isEmpty() && !ItemStack.isSameItemSameComponents(current, input)) {
                    continue;
                }
                int limit = Math.min(handler.getSlotLimit(slot), input.getMaxStackSize());
                int room = limit - current.getCount();
                if (room <= 0) {
                    continue;
                }
                ItemStack attempt = input.copyWithCount(Math.min(room, input.getCount()));
                ItemStack rest = handler.insertItem(slot, attempt, false);
                int moved = attempt.getCount() - rest.getCount();
                if (moved > 0) {
                    accepted += moved;
                    remaining -= moved;
                    progress = true;
                }
            }
        }
        return accepted;
    }

    private static long insertStack(IItemHandler handler, ItemStack stack,
                                    HolderLookup.Provider registries) {
        long accepted = 0L;
        long remaining = stack.getCount();
        boolean progress = true;
        while (remaining > 0L && progress) {
            progress = false;
            for (int slot = 0; slot < handler.getSlots() && remaining > 0L; slot++) {
                ItemStack current = handler.getStackInSlot(slot);
                if (!current.isEmpty() && !ItemStack.isSameItemSameComponents(current, stack)) {
                    continue;
                }
                int limit = Math.min(handler.getSlotLimit(slot), stack.getMaxStackSize());
                int room = limit - current.getCount();
                if (room <= 0) {
                    continue;
                }
                ItemStack attempt = stack.copyWithCount((int) Math.min(room, remaining));
                ItemStack rest = handler.insertItem(slot, attempt, false);
                int moved = attempt.getCount() - rest.getCount();
                if (moved > 0) {
                    accepted += moved;
                    remaining -= moved;
                    progress = true;
                }
            }
        }
        return accepted;
    }

    private static ItemStack extractKey(IItemHandler handler, ItemKey key, long amount,
                                        HolderLookup.Provider registries) {
        long remaining = amount;
        ItemStack result = ItemStack.EMPTY;
        for (int slot = 0; slot < handler.getSlots() && remaining > 0L; slot++) {
            ItemStack item = handler.getStackInSlot(slot);
            if (item.isEmpty() || !key.equals(ItemStacks.keyOf(item, registries))) {
                continue;
            }
            int want = (int) Math.min(remaining, item.getCount());
            ItemStack taken = handler.extractItem(slot, want, false);
            if (taken.isEmpty()) {
                continue;
            }
            if (result.isEmpty()) {
                result = taken.copy();
            } else {
                result.grow(taken.getCount());
            }
            remaining -= taken.getCount();
        }
        return result;
    }
}
