package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.ItemDiskProvider;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.server.share.SharedDiskStore;
import cc.sighs.informationera.server.share.SharedEntry;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 槽位型第三方磁盘的通用后端。
 *
 * <p>真实物品只在 provider 返回的完整 {@link IItemHandler} 里；布局（文件夹/文件/数量镜像）
 * 由 {@link PlayerDiskStore} 按稳定 {@link DiskId} 持久化。每次挂载都会重新读取当前玩家仍持有
 * 的物品栈并完整同步布局，读取失败时不创建/不更新布局，也不把它当空库存对账。
 */
final class ItemHandlerDiskBackend implements DiskBackend {

    private final ServerPlayer player;
    private final PlayerDiskStore store;
    private final ItemDiskProvider provider;
    private final ItemStack stack;
    private final DiskId id;
    private final PlayerDisk disk;
    private final IItemHandler handler;
    private final boolean externalNetworkStorage;
    private String displayName;
    private ItemStack icon;

    private ItemHandlerDiskBackend(ServerPlayer player, PlayerDiskStore store,
                                   ItemDiskProvider provider, ItemStack stack, DiskId id,
                                   PlayerDisk disk, IItemHandler handler,
                                   String displayName, ItemStack icon,
                                   boolean externalNetworkStorage) {
        this.player = player;
        this.store = store;
        this.provider = provider;
        this.stack = stack;
        this.id = id;
        this.disk = disk;
        this.handler = handler;
        this.displayName = displayName;
        this.icon = icon;
        this.externalNetworkStorage = externalNetworkStorage;
    }

    static ItemHandlerDiskBackend mount(ServerPlayer player, PlayerDiskStore store,
                                        ItemDiskProvider provider, ItemStack stack, DiskId id) {
        return mount(player, store, provider, stack, id, false);
    }

    static ItemHandlerDiskBackend mount(ServerPlayer player, PlayerDiskStore store,
                                        ItemDiskProvider provider, ItemStack stack, DiskId id,
                                        boolean externalNetworkStorage) {
        if (player == null || store == null || provider == null || stack == null
                || stack.isEmpty() || id == null) {
            return null;
        }
        IItemHandler handler;
        try {
            handler = provider.itemHandler(stack);
        } catch (Throwable failure) {
            return null;
        }
        if (handler == null) {
            return null;
        }
        String name = displayNameOf(provider, stack);
        cc.sighs.informationera.server.share.SharedDiskService.reconcileHolder(player,
                cc.sighs.informationera.server.share.SharedEntry.KIND_ITEM, id.wire());
        PlayerDisk disk = store.providerDisk(id.wire(), name);
        Contents contents;
        try {
            contents = read(handler, player.registryAccess());
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
        if (contents == null) {
            return null;
        }
        try {
            // 共享绑定没有单一查看者身份：外部同步只保守保留布局，避免借代理挂载
            // 删除其他接收者不可见/只读的别名。接收者自己的取空仍走 ACL 包装后端。
            boolean sharedBinding;
            try {
                SharedDiskStore shares = SharedDiskStore.get(player.getServer());
                sharedBinding = shares != null && shares.findByBinding(
                        player.getUUID(), SharedEntry.KIND_ITEM, id.wire()) != null;
            } catch (RuntimeException | LinkageError failure) {
                sharedBinding = true;
            }
            DiskSettingsStore settings = DiskSettingsStore.get(player.getServer());
            boolean keepsZero = settings == null
                    || settings.keepZeroStock("drive:" + id.wire());
            disk.syncStock(contents.counts(), contents.names(), DiskFolder.ROOT_ID,
                    !sharedBinding && !keepsZero && !externalNetworkStorage, Map.of());
            String migratedName = disk.diskName();
            try {
                String candidate = provider.migrateName(disk.diskName(), name);
                if (candidate != null && !candidate.isBlank()) {
                    migratedName = candidate;
                }
            } catch (RuntimeException | LinkageError failure) {
                // 迁移失败时保留已有名称，不能因此覆盖玩家自定义名。
            }
            if (!migratedName.equals(disk.diskName())) {
                disk.renameDisk(migratedName);
            }
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
        store.markProviderDirty(id.wire());
        ItemStack icon = iconOf(provider, stack);
        return new ItemHandlerDiskBackend(player, store, provider, stack, id, disk, handler,
                disk.diskName(), icon, externalNetworkStorage);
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
        return displayName;
    }

    @Override
    public ItemStack iconStack() {
        return icon.copy();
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
    public boolean sharesStorageWith(IItemHandler other) {
        if (other == null) {
            return false;
        }
        if (other == handler) {
            return true;
        }
        // 容器槽位常通过 InvWrapper 包装，同一 Container 的不同 wrapper 仍是同一份储存。
        if (handler instanceof net.neoforged.neoforge.items.wrapper.InvWrapper self
                && other instanceof net.neoforged.neoforge.items.wrapper.InvWrapper target) {
            return self.getInv() == target.getInv();
        }
        return false;
    }

    @Override
    public boolean sharesStorageWith(net.minecraft.world.Container other) {
        return other != null
                && handler instanceof net.neoforged.neoforge.items.wrapper.InvWrapper wrapper
                && wrapper.getInv() == other;
    }

    @Override
    public String settingsStorageId() {
        return "drive:" + id.wire();
    }

    @Override
    public boolean keepsZeroStockAliases() {
        DiskSettingsStore settings = DiskSettingsStore.get(player.getServer());
        return settings == null || settings.keepZeroStock(settingsStorageId());
    }

    @Override
    public Set<String> storageIdentities() {
        Set<String> extra;
        try {
            extra = provider.storageIdentities(stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
        if (extra == null) {
            return null;
        }
        LinkedHashSet<String> identities = new LinkedHashSet<>();
        identities.add("drive:" + id.wire());
        identities.addAll(extra);
        return Set.copyOf(identities);
    }

    @Override
    public boolean rename(String name) {
        if (name == null) {
            return false;
        }
        try {
            if (!provider.rename(stack, name)) {
                return false;
            }
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
        String clean = name.trim();
        if (!clean.isEmpty()) {
            disk.renameDisk(clean);
            displayName = disk.diskName();
        }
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
            accepted = insertKey(handler, key, amount, player.registryAccess());
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
        if (accepted > 0L) {
            try {
                disk.deposit(folderId, key, accepted, displayName);
            } catch (RuntimeException | LinkageError ignored) {
                // 真实库存已经接收；下一次扫描会按真实数量重建文件。
            }
            save();
        }
        return accepted;
    }

    @Override
    public ItemStack extract(ItemKey key, long amount) {
        ItemStack taken;
        try {
            taken = extractKey(handler, key, amount, player.registryAccess());
        } catch (RuntimeException | LinkageError failure) {
            return ItemStack.EMPTY;
        }
        if (!taken.isEmpty()) {
            try {
                withdrawStored(key, taken.getCount(), null);
            } catch (RuntimeException | LinkageError ignored) {
                // 物品已经从真实库存取出；下一次扫描会按真实数量修正布局。
            }
            save();
        }
        return taken;
    }

    @Override
    public ItemStack extractRaw(ItemKey key, long amount) {
        try {
            ItemStack taken = extractKey(handler, key, amount, player.registryAccess());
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
            HolderLookup.Provider registries = player.registryAccess();
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                ItemStack item = handler.getStackInSlot(slot);
                if (!item.isEmpty() && key.equals(ItemStacks.keyOf(item, registries))) {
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
            long accepted = insertStack(handler, stack, player.registryAccess());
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
            provider.save(stack);
        } catch (RuntimeException | LinkageError ignored) {
            // 下一次扫描会重新读取真实状态。
        }
        store.markProviderDirty(id.wire());
    }

    @Override
    public boolean allowsDeposit(ServerPlayer player, ItemStack incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return false;
        }
        try {
            return provider.allowsDeposit(player, stack, incoming);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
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

    private static String displayNameOf(ItemDiskProvider provider, ItemStack stack) {
        try {
            Component name = provider.displayName(stack);
            if (name != null && !name.getString().isBlank()) {
                return name.getString();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // 退回物品自己的名称。
        }
        return stack.getHoverName().getString();
    }

    private static ItemStack iconOf(ItemDiskProvider provider, ItemStack stack) {
        try {
            ItemStack icon = provider.icon(stack);
            if (icon != null) {
                ItemStack copy = icon.copy();
                if (!copy.isEmpty()) {
                    copy.setCount(1);
                }
                return copy;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // 退回物品本身。
        }
        ItemStack copy = stack.copy();
        copy.setCount(1);
        return copy;
    }

    @Override
    public String toString() {
        return "ItemHandlerDiskBackend{" + id + "}";
    }
}
