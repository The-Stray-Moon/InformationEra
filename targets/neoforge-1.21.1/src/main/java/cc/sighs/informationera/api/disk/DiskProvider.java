package cc.sighs.informationera.api.disk;

/**
 * 第三方磁盘 provider。
 *
 * <p>实现类必须带有 {@link InformationEraDiskProvider}、具有公开无参构造，并且不要监听
 * 启动事件。Information Era 会通过 NeoForge 的模组扫描数据发现所有带注解的类，并在
 * common setup 阶段调用一次 {@link #register(DiskRegistry)}。
 *
 * <pre>{@code
 * @InformationEraDiskProvider
 * public final class ExampleProvider implements DiskProvider {
 *     public ExampleProvider() {
 *     }
 *
 *     @Override
 *     public void register(DiskRegistry registry) {
 *         registry.registerItemDisk(new ExampleDiskItems());
 *     }
 * }
 * }</pre>
 *
 * <p>构造失败、{@code register} 抛异常或类链接失败只会跳过该 provider；其它 provider、
 * 储存卡和 Information Era 本体仍会正常启动。
 */
public interface DiskProvider {

    void register(DiskRegistry registry);
}
