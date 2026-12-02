package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.DiskProvider;
import cc.sighs.informationera.api.disk.DiskRegistry;
import cc.sighs.informationera.api.disk.ItemDiskProvider;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * provider 的发现期容器：只在启动扫描阶段接受注册，扫描完成后冻结。
 *
 * <p>每个 provider 的注册都使用独立的收集器；{@code register} 抛异常时整批丢弃，
 * 不会留下半套定义。物品磁盘的稳定 ID 要到真正扫描物品栈时才能确定，因此重复 ID
 * 的规则是「扫描时先命中的 provider 生效」，后来的同 ID 不会覆盖。
 */
final class DiskProviderTable {

    private static final Logger LOGGER = LoggerFactory.getLogger("informationera/disks");

    private final List<ItemDiskProvider> itemProviders = new ArrayList<>();
    private final List<DeviceDiskProvider> deviceProviders = new ArrayList<>();
    private boolean frozen;

    boolean isFrozen() {
        return frozen;
    }

    void freeze() {
        frozen = true;
    }

    /** 注册一个物品磁盘解析器；冻结后拒绝。 */
    void addProvider(ItemDiskProvider provider) {
        if (frozen) {
            throw new IllegalStateException("disk registry is frozen");
        }
        if (provider == null) {
            throw new IllegalArgumentException("provider is required");
        }
        itemProviders.add(provider);
    }

    /** 注册内置的玩家设备磁盘（储存卡）。 */
    void registerDeviceProvider(DeviceDiskProvider provider) {
        if (frozen) {
            throw new IllegalStateException("disk registry is frozen");
        }
        if (provider != null) {
            deviceProviders.add(provider);
        }
    }

    /**
     * 执行一个第三方 provider，成功才提交它的全部注册。
     *
     * @return true 表示 provider 正常完成；构造/register/链接失败时为 false
     */
    boolean registerProvider(DiskProvider provider) {
        if (provider == null) {
            return false;
        }
        DiskRegistryCollector collector = new DiskRegistryCollector();
        try {
            provider.register(collector);
        } catch (Throwable failure) {
            LOGGER.warn("Disk provider {} failed during register; all of its registrations are ignored",
                    provider.getClass().getName(), failure);
            return false;
        }
        try {
            for (ItemDiskProvider itemProvider : collector.itemProviders()) {
                addProvider(itemProvider);
            }
        } catch (RuntimeException failure) {
            LOGGER.warn("Disk provider {} produced an invalid registration; it is ignored",
                    provider.getClass().getName(), failure);
            return false;
        }
        return true;
    }

    List<ItemDiskProvider> providers() {
        return Collections.unmodifiableList(itemProviders);
    }

    List<DeviceDiskProvider> deviceProviders() {
        return Collections.unmodifiableList(deviceProviders);
    }

    /**
     * 找到一个物品栈对应的第一个磁盘；provider 抛异常时只跳过它自己。
     *
     * @return 没有 provider 认领时返回 null
     */
    ItemDiskMatch findFirst(ItemStack stack) {
        for (ItemDiskProvider provider : itemProviders) {
            try {
                DiskId id = provider.identify(stack);
                if (id != null) {
                    return new ItemDiskMatch(id, provider);
                }
            } catch (Throwable failure) {
                LOGGER.warn("Disk provider {} failed to identify an item stack; skipping it for this stack",
                        provider.getClass().getName(), failure);
            }
        }
        return null;
    }

    record ItemDiskMatch(DiskId id, ItemDiskProvider provider) {
    }

    private static final class DiskRegistryCollector implements DiskRegistry {

        private final List<ItemDiskProvider> itemProviders = new ArrayList<>();

        @Override
        public void registerItemDisk(ItemDiskProvider provider) {
            if (provider == null) {
                throw new IllegalArgumentException("item disk provider is required");
            }
            itemProviders.add(provider);
        }

        List<ItemDiskProvider> itemProviders() {
            return itemProviders;
        }
    }
}
