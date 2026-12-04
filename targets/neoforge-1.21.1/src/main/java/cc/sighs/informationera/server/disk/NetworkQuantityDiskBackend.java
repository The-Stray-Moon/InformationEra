package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.block.ModBlocks;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 直接以 Refined Storage 网络库存为真实来源的数量型磁盘。
 *
 * <p>磁盘身份仍由发生器 UUID 派生，布局（文件夹/文件名/回收站）仍由
 * {@link PlayerDiskStore} 持久化。每次操作都通过 {@link RefinedStorageNetworkAccess}
 * 重新解析当前锚点网络，逐次检查控制器、能量和 RS 权限；没有槽位 handler、没有缓存
 * 库存、没有第二份数量。
 *
 * <p>外部扫描只更新数量并为新出现的物品种类建文件，从不因一次同步删除已有分类或别名：
 * 网络断电、失权或拓扑变化导致的不可读/空结果不能被当成“玩家取空”。只有玩家在本磁盘
 * 上明确取空或彻底删除时，才按磁盘的 0 库存设置处理别名。
 */
final class NetworkQuantityDiskBackend implements DiskBackend {

    private final QuantityNetwork network;
    private final ServerPlayer player;
    private final PlayerDiskStore store;
    private final ServerLevel level;
    private final BlockPos controllerPos;
    private final UUID generatorId;
    private final DiskId id;
    private final PlayerDisk disk;
    private final ItemStack icon;
    private String displayName;

    private NetworkQuantityDiskBackend(ServerPlayer player, PlayerDiskStore store,
                                      ServerLevel level, BlockPos controllerPos, UUID generatorId,
                                      DiskId id, PlayerDisk disk, ItemStack icon,
                                      String displayName) {
        this.network = QuantityNetwork.of(level.getBlockState(controllerPos));
        this.player = player;
        this.store = store;
        this.level = level;
        this.controllerPos = controllerPos;
        this.generatorId = generatorId;
        this.id = id;
        this.disk = disk;
        this.icon = icon;
        this.displayName = displayName;
    }

    static NetworkQuantityDiskBackend mount(ServerPlayer player, PlayerDiskStore store,
                                           ServerLevel level, BlockPos controllerPos,
                                           UUID generatorId, DiskId id, String defaultName) {
        if (player == null || store == null || level == null || controllerPos == null
                || generatorId == null || id == null) {
            return null;
        }
        QuantityNetwork network = QuantityNetwork.of(level.getBlockState(controllerPos));
        if (network == null) return null;
        var contents = network.snapshot(level, controllerPos, player);
        if (contents == null) {
            return null;
        }
        PlayerDisk disk = store.providerDisk(id.wire(), defaultName);
        Map<ItemKey, Long> counts = new LinkedHashMap<>();
        Map<ItemKey, String> names = new LinkedHashMap<>();
        for (var entry : contents) {
            if (entry == null || entry.stack().isEmpty() || entry.amount() <= 0L) {
                continue;
            }
            ItemKey key = ItemStacks.keyOf(entry.stack(), player.registryAccess());
            if (key == null) {
                continue;
            }
            counts.merge(key, entry.amount(), NetworkQuantityDiskBackend::saturatingAdd);
            names.putIfAbsent(key, entry.stack().getHoverName().getString());
        }
        try {
            // 外部同步永不清除 0 库存别名：同步失败/网络消失时保留分类，玩家明确的取出或
            // 彻底删除才会走对应的真实操作与设置策略。
            OpResult synced = disk.syncStock(counts, names, DiskFolder.ROOT_ID, false, Map.of());
            if (!synced.isOk()) {
                return null;
            }
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
        store.markProviderDirty(id.wire());
        ItemStack icon = new ItemStack(ModBlocks.STORAGE_GENERATOR.get());
        icon.setCount(1);
        return new NetworkQuantityDiskBackend(player, store, level, controllerPos.immutable(),
                generatorId, id, disk, icon, disk.diskName());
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
        return Set.of(DiskCapability.QUANTITY);
    }

    @Override
    public boolean hasRealStorage() {
        return true;
    }

    @Override
    public IItemHandler itemHandler() {
        return null;
    }

    @Override
    public Set<String> storageIdentities() {
        String dimension = level.dimension().location().toString();
        return Set.of(
                "drive:" + id.wire(),
                "generator:" + generatorId,
                network.identityPrefix + dimension + ":" + controllerPos.asLong());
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
    public boolean rename(String name) {
        OpResult result = disk.renameDisk(name);
        if (!result.isOk()) {
            return false;
        }
        displayName = disk.diskName();
        save();
        return true;
    }

    @Override
    public long insert(ItemKey key, long amount, String displayName, String folderId) {
        if (key == null || amount <= 0L) {
            return 0L;
        }
        ItemStack probe = probe(key);
        if (probe.isEmpty()) {
            return 0L;
        }
        long accepted = network.insert(level, controllerPos, player, probe, amount);
        if (accepted <= 0L) {
            return 0L;
        }
        try {
            disk.deposit(folderId, key, accepted, displayName);
        } catch (RuntimeException | LinkageError ignored) {
            // 真实网络已经接收；下一次同步会按真实数量修正布局。
        }
        save();
        return accepted;
    }

    @Override
    public ItemStack extract(ItemKey key, long amount) {
        if (key == null || amount <= 0L) {
            return ItemStack.EMPTY;
        }
        long actual = extractAndSync(key, Math.min(amount, Integer.MAX_VALUE));
        if (actual <= 0L) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = probe(key);
        if (stack.isEmpty()) {
            return ItemStack.EMPTY;
        }
        stack.setCount((int) actual);
        return stack;
    }

    @Override
    public ItemStack extractRaw(ItemKey key, long amount) {
        if (key == null || amount <= 0L) {
            return ItemStack.EMPTY;
        }
        ItemStack probe = probe(key);
        if (probe.isEmpty()) {
            return ItemStack.EMPTY;
        }
        long actual = network.extract(level, controllerPos, player, probe,
                Math.min(amount, Integer.MAX_VALUE));
        if (actual <= 0L) {
            return ItemStack.EMPTY;
        }
        probe.setCount((int) actual);
        return probe;
    }

    @Override
    public long extractRawAmount(ItemKey key, long amount) {
        if (key == null || amount <= 0L) {
            return 0L;
        }
        ItemStack probe = probe(key);
        if (probe.isEmpty()) {
            return 0L;
        }
        return network.extract(level, controllerPos, player, probe, amount);
    }

    @Override
    public long count(ItemKey key) {
        if (key == null) {
            return -1L;
        }
        ItemStack probe = probe(key);
        if (probe.isEmpty()) {
            return -1L;
        }
        return network.count(level, controllerPos, player, probe);
    }

    @Override
    public long transferableAmount(ItemKey key, long amount) {
        ItemStack stack = probe(key);
        if (stack.isEmpty() || amount <= 0) return 0;
        return network == QuantityNetwork.AE2
                ? Ae2NetworkAccess.simulateExtraction(level, controllerPos, player, stack, amount)
                : RefinedStorageNetworkAccess.simulateExtraction(level, controllerPos, player, stack, amount);
    }

    @Override
    public long discard(ItemKey key, long amount) {
        return extractRawAmount(key, amount);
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
        return reinsertAmount(key, stack.getCount(), player.registryAccess());
    }

    @Override
    public long reinsertAmount(ItemKey key, long amount, HolderLookup.Provider registries) {
        if (key == null || amount <= 0L) {
            return 0L;
        }
        ItemStack probe = ItemStacks.stackOf(key, 1L, registries);
        if (probe.isEmpty()) {
            return 0L;
        }
        return network.insert(level, controllerPos, player, probe, amount);
    }

    @Override
    public void save() {
        store.markProviderDirty(id.wire());
    }

    @Override
    public boolean allowsDeposit(ServerPlayer player, ItemStack incoming) {
        return incoming != null && !incoming.isEmpty();
    }

    @Override
    public String ticketStorageId() {
        return id.wire();
    }

    @Override
    public boolean matchesTicketStorage(String storageId) {
        return id.wire().equals(storageId);
    }

    @Override
    public OpResult purge(List<String> nodeIds) {
        PlayerDisk.Snapshot snapshot = disk.snapshot();
        Map<ItemKey, Long> before = new HashMap<>(disk.inventory());
        OpResult result = disk.purge(nodeIds);
        if (!result.isOk()) {
            return result;
        }
        Map<ItemKey, Long> removed = new LinkedHashMap<>();
        Map<ItemKey, Long> after = disk.inventory();
        for (Map.Entry<ItemKey, Long> entry : before.entrySet()) {
            long remaining = after.getOrDefault(entry.getKey(), 0L);
            long amount = entry.getValue() - remaining;
            if (amount > 0L) {
                removed.put(entry.getKey(), amount);
            }
        }
        if (removed.isEmpty()) {
            save();
            return result;
        }

        List<Map.Entry<ItemKey, Long>> extracted = new ArrayList<>();
        for (Map.Entry<ItemKey, Long> entry : removed.entrySet()) {
            if (transferableAmount(entry.getKey(), entry.getValue()) < entry.getValue()) {
                reinsertAll(extracted);
                // Restore classification even when powered compensation is partial.
                // The next mount reconciles stock from the real network.
                disk.restore(snapshot);
                save();
                return OpResult.fail("informationera.msg.disk_unstable");
            }
            long actual = extractRawAmount(entry.getKey(), entry.getValue());
            if (actual > 0L) {
                extracted.add(Map.entry(entry.getKey(), actual));
            }
            if (actual != entry.getValue()) {
                reinsertAll(extracted);
                // Restore classification even when powered compensation is partial.
                // The next mount reconciles stock from the real network.
                disk.restore(snapshot);
                save();
                return OpResult.fail("informationera.msg.disk_unstable");
            }
        }
        // 布局已经由 purge 删除；真实库存也已按实际数量取出，保持两者一致。
        save();
        return result;
    }

    private long extractAndSync(ItemKey key, long amount) {
        long actual = extractRawAmount(key, amount);
        if (actual <= 0L) {
            return 0L;
        }
        long available = disk.quantityOf(key);
        long take = Math.min(available, actual);
        if (take > 0L) {
            if (take >= available) {
                Set<String> preserved = preservedAliases(key);
                if (!preserved.isEmpty()) {
                    disk.withdrawAllPreservingAliases(key, preserved, Set.of());
                } else {
                    disk.withdraw(key, take);
                }
            } else {
                disk.withdraw(key, take);
            }
        }
        save();
        return actual;
    }

    private boolean reinsertAll(List<Map.Entry<ItemKey, Long>> extracted) {
        boolean all = true;
        for (Map.Entry<ItemKey, Long> entry : extracted) {
            if (reinsertAmount(entry.getKey(), entry.getValue(), player.registryAccess())
                    != entry.getValue()) {
                all = false;
            }
        }
        return all;
    }

    private ItemStack probe(ItemKey key) {
        return ItemStacks.stackOf(key, 1L, player.registryAccess());
    }

    private static long saturatingAdd(long first, long second) {
        if (second <= 0L) {
            return first;
        }
        return first > Long.MAX_VALUE - second ? Long.MAX_VALUE : first + second;
    }

    @Override
    public String toString() {
        return "NetworkQuantityDiskBackend{" + id + '}';
    }
}
