package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskAccess;
import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.DiskInfo;
import cc.sighs.informationera.api.disk.ItemDiskProvider;
import cc.sighs.informationera.disk.DriveKey;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.util.DeviceSlots;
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
        for (ItemDiskCandidate candidate : scanItemDisks(player)) {
            if (!seen.add(candidate.id())) {
                continue;
            }
            DiskInfo info = describe(candidate);
            if (info != null) {
                result.add(info);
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

    /** 按磁盘身份重新挂载；不可用时返回 null。 */
    public static DiskBackend resolve(ServerPlayer player, DiskId id) {
        if (player == null || id == null) {
            return null;
        }
        DiskProviderRegistry.ensureInitialized();
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return null;
        }
        DeviceSlots device = store.deviceOf(player.getUUID());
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
