package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskAccess;
import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.DiskInfo;
import cc.sighs.informationera.api.disk.ItemDiskProvider;
import cc.sighs.informationera.api.disk.PersistentItemDiskProvider;
import cc.sighs.informationera.disk.DriveKey;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.util.DeviceSlots;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 玩家当前磁盘的解析入口：储存卡走内置设备 provider，其余磁盘走物品扫描 provider。
 *
 * <p>每次调用都重新扫描玩家当前仍持有的物品，不使用缓存。单个 provider/物品/磁盘失败
 * 只影响它自己；找不到指定磁盘时返回 null，绝不回退到另一块盘。
 */
public final class PlayerDiskService {

    private PlayerDiskService() {
    }

    /** 玩家当前可见的全部磁盘：储存卡（若已插入）排在前面。 */
    public static List<DiskInfo> getPlayerDisks(ServerPlayer player) {
        if (player == null) {
            return List.of();
        }
        DiskProviderRegistry.ensureInitialized();
        List<DiskInfo> result = new ArrayList<>();
        Set<DiskId> seen = new HashSet<>();
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store != null) {
            DeviceSlots device = store.deviceOf(player.getUUID());
            for (DeviceDiskProvider provider : DiskProviderRegistry.table().deviceProviders()) {
                DiskInfo info = describe(provider, player, store, device);
                if (info != null && seen.add(info.id())) {
                    result.add(info);
                }
            }
        }
        // 附加储存卡、背包/第三方槽位盘等所有非主卡本地盘。
        for (DiskBackend backend : extraBackends(player)) {
            if (!seen.add(backend.id())) {
                continue;
            }
            try {
                result.add(new DiskInfo(backend.id(), Component.literal(backend.displayName()),
                        backend.iconStack(), backend.capabilities()));
            } catch (RuntimeException | LinkageError failure) {
                // 单只坏盘跳过。
            }
        }
        for (DiskInfo info : StorageGeneratorDisks.describeAll(player)) {
            if (seen.add(info.id())) {
                result.add(info);
            }
        }
        for (DiskInfo info : CarriedTerminalDisks.describeAll(player)) {
            if (seen.add(info.id())) {
                result.add(info);
            }
        }
        for (ItemDiskCandidate candidate : scanItemDisks(player)) {
            if (!seen.add(candidate.id())) {
                continue;
            }
            DiskInfo info = describe(candidate);
            if (info != null) {
                result.add(info);
            }
        }
        // 共享盘以 ACL 投影身份暴露；真实库存仍是所有者同一份，绝不复制。
        for (cc.sighs.informationera.server.share.SharedDiskBackend backend
                : cc.sighs.informationera.server.share.SharedDiskService.mounts(player)) {
            try {
                if (!seen.add(backend.id())) {
                    continue;
                }
                String owner = backend.entry().ownerName();
                String label = owner == null || owner.isBlank()
                        ? backend.displayName() : owner + " · " + backend.displayName();
                result.add(new DiskInfo(backend.id(), Component.literal(label),
                        backend.iconStack(), backend.capabilities()));
            } catch (RuntimeException | LinkageError failure) {
                // 单条坏共享只跳过自己。
            }
        }
        return List.copyOf(result);
    }

    /** 按稳定身份查找磁盘描述；不存在返回 null。 */
    public static DiskInfo findDisk(ServerPlayer player, DiskId id) {
        if (id == null) {
            return null;
        }
        for (DiskInfo info : getPlayerDisks(player)) {
            if (info.id().equals(id)) {
                return info;
            }
        }
        return null;
    }

    /**
     * 重新解析当前玩家仍持有的磁盘并执行回调。
     *
     * @return 找到并执行了回调返回 true；磁盘不存在/已卸下/能力不可用时返回 false
     */
    public static boolean withDisk(ServerPlayer player, DiskId id, Consumer<DiskAccess> callback) {
        if (callback == null) {
            return false;
        }
        DiskBackend backend = resolve(player, id);
        if (backend == null) {
            return false;
        }
        callback.accept(new CallbackAccess(backend));
        return true;
    }

    /** 按磁盘身份重新挂载；不可用时返回 null。共享盘由 {@link cc.sighs.informationera.server.share.SharedDiskService} 解析。 */
    public static DiskBackend resolve(ServerPlayer player, DiskId id) {
        DiskBackend local = resolveLocal(player, id);
        if (local != null) {
            return local;
        }
        return cc.sighs.informationera.server.share.SharedDiskService.mount(player, id);
    }

    /**
     * 只解析玩家自己持有的本地磁盘，不包含共享盘。
     *
     * <p>路径规则、自动归类、物品栏扫描和跨盘票据的本地一侧必须使用这个入口，
     * 否则共享盘会进入自动路由或被当成自己的盘。
     */
    public static DiskBackend resolveLocal(ServerPlayer player, DiskId id) {
        if (player == null || id == null) {
            return null;
        }
        DiskProviderRegistry.ensureInitialized();
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return null;
        }
        DeviceSlots device = store.deviceOf(player.getUUID());
        if (StorageGeneratorDisks.isGeneratorDisk(id)) {
            return StorageGeneratorDisks.resolve(player, id);
        }
        if (CarriedTerminalDisks.isTerminalDisk(id)) {
            return CarriedTerminalDisks.resolve(player, id);
        }
        if (id.isCard()) {
            for (DeviceDiskProvider provider : DiskProviderRegistry.table().deviceProviders()) {
                try {
                    if (id.equals(provider.identify(player, store, device))) {
                        return provider.mount(player, store, device);
                    }
                } catch (Throwable failure) {
                    return null;
                }
            }
            return null;
        }
        if (id.isCardDisk()) {
            return resolveCardDisk(player, store, device, id);
        }
        for (ItemDiskCandidate candidate : scanItemDisks(player)) {
            if (!id.equals(candidate.id())) {
                continue;
            }
            try {
                return ItemHandlerDiskBackend.mount(player, store, candidate.provider(),
                        candidate.stack(), candidate.id());
            } catch (Throwable failure) {
                return null;
            }
        }
        return null;
    }

    /**
     * 按卡 UUID 解析附加储存卡。卡被拔出/换卡后立即返回 null，不清空磁盘数据。
     */
    private static DiskBackend resolveCardDisk(ServerPlayer player, PlayerDiskStore store,
                                               DeviceSlots device, DiskId id) {
        if (player == null || store == null || device == null || id == null) {
            return null;
        }
        for (CardDiskBackend.Installed installed : CardDiskBackend.installed(player, store, device)) {
            if (id.equals(installed.diskId()) || id.cardUuid().equals(installed.cardId())) {
                try {
                    return CardDiskBackend.mountAt(player, store, device, installed.index(), id);
                } catch (Throwable failure) {
                    return null;
                }
            }
        }
        return null;
    }

    /**
     * 当前设备里所有真实安装的储存卡磁盘（第一张 + 附加卡），按槽位顺序。
     * 单张坏卡只跳过自己，不影响其它卡。
     */
    public static List<DiskBackend> cardBackends(ServerPlayer player) {
        if (player == null) {
            return List.of();
        }
        DiskProviderRegistry.ensureInitialized();
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return List.of();
        }
        DeviceSlots device = store.deviceOf(player.getUUID());
        List<DiskBackend> result = new ArrayList<>();
        for (CardDiskBackend.Installed installed : CardDiskBackend.installed(player, store, device)) {
            try {
                DiskBackend backend = CardDiskBackend.mountAt(player, store, device,
                        installed.index(), installed.diskId());
                if (backend != null) {
                    result.add(backend);
                }
            } catch (Throwable failure) {
                // 单张卡坏数据不影响其它卡。
            }
        }
        return List.copyOf(result);
    }

    /** 解析客户端传来的磁盘身份或节点 key；无法识别时返回 null，不回退到别的盘。 */
    public static DiskBackend resolveByDriveKey(ServerPlayer player, String driveOrKey) {
        String driveId = normalizeDriveId(driveOrKey);
        if (driveId == null) {
            return null;
        }
        DiskId id = DiskId.parse(driveId);
        return id == null ? null : resolve(player, id);
    }

    /** 全部非储存卡磁盘的服务端后端；单只坏盘只跳过自己。 */
    public static List<DiskBackend> extraBackends(ServerPlayer player) {
        if (player == null) {
            return List.of();
        }
        DiskProviderRegistry.ensureInitialized();
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return List.of();
        }
        List<DiskBackend> result = new ArrayList<>();
        Set<DiskId> seen = new HashSet<>();
        for (DiskBackend backend : StorageGeneratorDisks.extraBackends(player)) {
            if (seen.add(backend.id())) {
                result.add(backend);
            }
        }
        for (DiskBackend backend : CarriedTerminalDisks.extraBackends(player)) {
            if (seen.add(backend.id())) {
                result.add(backend);
            }
        }
        // 第二张及以后的储存卡也是独立磁盘；第一张走旧的 card 主镜像，不在 extras 里重复。
        DeviceSlots device = store.deviceOf(player.getUUID());
        for (CardDiskBackend.Installed installed : CardDiskBackend.installed(player, store, device)) {
            if (installed.index() == 0 || !seen.add(installed.diskId())) {
                continue;
            }
            try {
                DiskBackend backend = CardDiskBackend.mountAt(player, store, device,
                        installed.index(), installed.diskId());
                if (backend != null) {
                    result.add(backend);
                }
            } catch (Throwable failure) {
                // 单张附加卡失败不影响其它盘。
            }
        }
        for (ItemDiskCandidate candidate : scanItemDisks(player)) {
            if (!seen.add(candidate.id())) {
                continue;
            }
            try {
                DiskBackend backend = ItemHandlerDiskBackend.mount(player, store,
                        candidate.provider(), candidate.stack(), candidate.id());
                if (backend != null) {
                    result.add(backend);
                }
            } catch (Throwable failure) {
                // 单只 provider/盘失败不影响其它盘。
            }
        }
        return List.copyOf(result);
    }

    /**
     * 把客户端/节点 key 规范成协议里的磁盘身份。
     *
     * <p>裸节点 key 属于储存卡；{@code bp:<uuid>} 与 {@code namespace:path} 保持原样；
     * 无法识别的带冒号值返回 null，绝不默认落到储存卡。
     */
    public static String normalizeDriveId(String raw) {
        if (raw == null || raw.isEmpty() || DriveKey.CARD.equals(raw)) {
            return DriveKey.CARD;
        }
        if (DriveKey.isBackpack(raw)
                && raw.indexOf(':', DriveKey.BACKPACK.length()) < 0) {
            return raw;
        }
        String drive = DriveKey.driveIdOf(raw);
        if (!DriveKey.CARD.equals(drive)) {
            return drive;
        }
        if (raw.indexOf(':') >= 0) {
            DiskId parsed = DiskId.parse(raw);
            if (parsed != null && !parsed.isCard()) {
                return parsed.wire();
            }
            return null;
        }
        return DriveKey.CARD;
    }

    /** 当前玩家携带的、对应指定身份的原始物品栈；没有返回 null。 */
    public static ItemStack carriedStack(ServerPlayer player, DiskId id) {
        if (player == null || id == null) {
            return null;
        }
        DiskProviderRegistry.ensureInitialized();
        DiskProviderTable table = DiskProviderRegistry.table();
        for (ItemStack stack : CarriedItems.visible(player)) {
            try {
                DiskProviderTable.ItemDiskMatch match = table.findFirst(stack);
                if (match != null && id.equals(match.id())) {
                    return stack;
                }
            } catch (Throwable failure) {
                // 单个物品解析失败不阻断其它候选。
            }
        }
        return null;
    }

    /** 该磁盘对应的持久离线 provider；未实现或不在身上时返回 null。 */
    public static PersistentItemDiskProvider persistentProvider(ServerPlayer player, DiskId id) {
        ItemStack stack = carriedStack(player, id);
        if (stack == null) {
            return null;
        }
        DiskProviderTable.ItemDiskMatch match;
        try {
            match = DiskProviderRegistry.table().findFirst(stack);
        } catch (Throwable failure) {
            return null;
        }
        return match != null && match.provider() instanceof PersistentItemDiskProvider persistent
                ? persistent : null;
    }

    /** 离线 provider 与重建出的真实 handler。 */
    public record OfflineAccess(PersistentItemDiskProvider provider, IItemHandler handler) {
    }

    /** 由持久描述数据重建真实 handler；没有匹配 provider/重建失败返回 null。 */
    public static OfflineAccess offlineAccess(DiskId id, CompoundTag data,
                                              HolderLookup.Provider registries) {
        if (id == null || data == null || data.isEmpty()) {
            return null;
        }
        DiskProviderRegistry.ensureInitialized();
        for (ItemDiskProvider provider : DiskProviderRegistry.table().providers()) {
            if (!(provider instanceof PersistentItemDiskProvider persistent)) {
                continue;
            }
            try {
                DiskId persisted = persistent.persistId(data);
                if (id.equals(persisted)) {
                    IItemHandler handler = persistent.itemHandler(data, registries);
                    return handler == null ? null : new OfflineAccess(persistent, handler);
                }
            } catch (Throwable failure) {
                // 该 provider 无法解析这份描述，继续尝试其它 provider。
            }
        }
        return null;
    }

    public static IItemHandler offlineItemHandler(DiskId id, CompoundTag data,
                                                  HolderLookup.Provider registries) {
        OfflineAccess access = offlineAccess(id, data, registries);
        return access == null ? null : access.handler();
    }

    private static List<ItemDiskCandidate> scanItemDisks(ServerPlayer player) {
        DiskProviderTable table = DiskProviderRegistry.table();
        List<ItemDiskCandidate> result = new ArrayList<>();
        Set<DiskId> seen = new HashSet<>();
        for (ItemStack stack : CarriedItems.visible(player)) {
            DiskProviderTable.ItemDiskMatch match;
            try {
                match = table.findFirst(stack);
            } catch (Throwable failure) {
                continue;
            }
            if (match == null || !seen.add(match.id())) {
                continue;
            }
            result.add(new ItemDiskCandidate(match.id(), match.provider(), stack));
        }
        return result;
    }

    private static DiskInfo describe(DeviceDiskProvider provider, ServerPlayer player,
                                     PlayerDiskStore store, DeviceSlots device) {
        try {
            return provider.describe(player, store, device);
        } catch (Throwable failure) {
            return null;
        }
    }

    private static DiskInfo describe(ItemDiskCandidate candidate) {
        ItemStack stack = candidate.stack();
        ItemStack icon = stack.copy();
        if (!icon.isEmpty()) {
            icon.setCount(1);
        }
        try {
            ItemStack provided = candidate.provider().icon(stack);
            if (provided != null) {
                icon = provided.copy();
                if (!icon.isEmpty()) {
                    icon.setCount(1);
                }
            }
        } catch (Throwable ignored) {
            // 退回物品本身作为图标。
        }
        Component name;
        try {
            name = candidate.provider().displayName(stack);
        } catch (Throwable failure) {
            name = null;
        }
        if (name == null || name.getString().isBlank()) {
            name = stack.getHoverName();
        }
        return new DiskInfo(candidate.id(), name, icon, Set.of(DiskCapability.ITEM_HANDLER));
    }

    private record ItemDiskCandidate(DiskId id, ItemDiskProvider provider, ItemStack stack) {
    }

    private static final class CallbackAccess implements DiskAccess {
        private final DiskBackend backend;

        private CallbackAccess(DiskBackend backend) {
            this.backend = backend;
        }

        @Override
        public DiskInfo info() {
            return new DiskInfo(backend.id(), Component.literal(backend.displayName()),
                    backend.iconStack(), backend.capabilities());
        }

        @Override
        public IItemHandler itemHandler() {
            return backend.hasItemHandler() ? backend.itemHandler() : null;
        }

        @Override
        public long quantity(ItemKey key) {
            return backend.count(key);
        }
    }
}
