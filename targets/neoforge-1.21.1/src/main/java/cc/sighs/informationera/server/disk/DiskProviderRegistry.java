package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskProvider;
import cc.sighs.informationera.api.disk.InformationEraDiskProvider;
import cc.sighs.informationera.server.backpack.BackpackDrives;
import cc.sighs.informationera.server.backpack.BackpackItemDiskProvider;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.ModFileScanData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.annotation.ElementType;
import java.util.HashSet;
import java.util.Set;

/**
 * 磁盘 provider 的发现、内置注册与冻结。
 *
 * <p>只在 common setup 调用一次 {@link #initialize()}。发现使用 {@link ModFileScanData}
 * 找到带 {@link InformationEraDiskProvider} 的类，再用项目约定的 {@code Class.forName}
 * 加载并构造；不使用反射调用业务方法。每个 provider 单独捕获 {@link Throwable}
 * （包括 {@link LinkageError}），失败只跳过它自己。
 *
 * <p>注册顺序：储存卡内置来源、精妙背包内置解析器（仅当两个可选模组都加载且配置开启）、
 * 然后才是第三方 provider。扫描结束后注册表冻结，之后任何注册都会失败。
 */
public final class DiskProviderRegistry {

    private static final Logger LOGGER = LoggerFactory.getLogger("informationera/disks");
    private static final Object LOCK = new Object();
    private static final Set<String> REPORTED_FAILURES = new HashSet<>();
    private static volatile DiskProviderTable table;

    private DiskProviderRegistry() {
    }

    /** 启动期入口；重复调用无副作用。 */
    public static void initialize() {
        synchronized (LOCK) {
            if (table != null) {
                return;
            }
            DiskProviderTable discovered = new DiskProviderTable();
            // 储存卡是内置的玩家设备磁盘，也走同一张注册表。
            discovered.registerDeviceProvider(new CardDiskBackend.Provider());
            try {
                if (BackpackDrives.available()) {
                    discovered.addProvider(new BackpackItemDiskProvider());
                }
            } catch (Throwable failure) {
                warnOnce("builtin-sophisticated-backpacks", "register built-in backpack disk provider", failure);
            }
            scanExternalProviders(discovered);
            discovered.freeze();
            table = discovered;
            LOGGER.info("Disk providers ready: {} item provider(s), {} device provider(s), frozen",
                    discovered.providers().size(), discovered.deviceProviders().size());
        }
    }

    /** 服务端首次访问时兜底初始化，保证即使启动事件顺序异常也能用。 */
    public static void ensureInitialized() {
        if (table == null) {
            initialize();
        }
    }

    static DiskProviderTable table() {
        ensureInitialized();
        return table;
    }

    public static boolean isFrozen() {
        DiskProviderTable current = table;
        return current != null && current.isFrozen();
    }

    private static void scanExternalProviders(DiskProviderTable discovered) {
        Set<String> visited = new HashSet<>();
        try {
            for (ModFileScanData scan : ModList.get().getAllScanData()) {
                scan.getAnnotatedBy(InformationEraDiskProvider.class, ElementType.TYPE).forEach(data -> {
                    String className = data.clazz().getClassName();
                    if (!visited.add(className)) {
                        return;
                    }
                    registerProviderClass(className, discovered);
                });
            }
        } catch (Throwable failure) {
            // 扫描基础设施本身失败时保留内置 provider，仍然冻结并正常启动。
            warnOnce("scan", "scan mods for disk providers", failure);
        }
    }

    private static void registerProviderClass(String className, DiskProviderTable discovered) {
        Class<?> providerClass;
        try {
            providerClass = Class.forName(className, true, DiskProviderRegistry.class.getClassLoader());
        } catch (Throwable first) {
            try {
                providerClass = Class.forName(className, true, Thread.currentThread().getContextClassLoader());
            } catch (Throwable second) {
                warnOnce(className, "load disk provider class", second);
                return;
            }
        }
        if (!DiskProvider.class.isAssignableFrom(providerClass)) {
            LOGGER.warn("Class {} is annotated with @InformationEraDiskProvider but does not implement DiskProvider",
                    className);
            return;
        }
        DiskProvider provider;
        try {
            @SuppressWarnings("unchecked")
            Class<? extends DiskProvider> typed = (Class<? extends DiskProvider>) providerClass;
            provider = typed.getDeclaredConstructor().newInstance();
        } catch (Throwable failure) {
            warnOnce(className, "instantiate disk provider", failure);
            return;
        }
        discovered.registerProvider(provider);
    }

    private static void warnOnce(String key, String action, Throwable failure) {
        String marker = key + "|" + action;
        if (REPORTED_FAILURES.add(marker)) {
            LOGGER.warn("Failed to {} ({}); this disk provider is ignored", action, key, failure);
        }
    }
}
