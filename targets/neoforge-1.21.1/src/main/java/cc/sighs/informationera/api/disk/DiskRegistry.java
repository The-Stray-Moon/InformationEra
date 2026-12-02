package cc.sighs.informationera.api.disk;

/**
 * provider 注册入口。只在 {@link DiskProvider#register(DiskRegistry)} 执行期间有效；
 * 注册表发现完成后会自动冻结，之后的调用会抛出 {@link IllegalStateException}。
 */
public interface DiskRegistry {

    /**
     * 注册一个物品磁盘解析器。重复的稳定 {@link DiskId} 不会覆盖先注册的磁盘：
     * 扫描时先命中的 provider 生效，后来的同 ID 磁盘被安全忽略。
     */
    void registerItemDisk(ItemDiskProvider provider);
}
