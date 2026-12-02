package cc.sighs.informationera.api.disk;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记第三方磁盘 provider，由 Information Era 在启动时自动发现。
 *
 * <p>被标记的类必须实现 {@link DiskProvider} 并提供公开无参构造。第三方不需要监听任何
 * 启动事件，也不应该把 provider 注册写进自己的事件处理器。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface InformationEraDiskProvider {
}
