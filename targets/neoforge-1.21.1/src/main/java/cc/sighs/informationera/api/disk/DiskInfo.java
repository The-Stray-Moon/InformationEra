package cc.sighs.informationera.api.disk;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * 对外暴露的磁盘描述：稳定身份、名称、图标副本与能力。
 *
 * <p>这里刻意不包含任何精妙背包/第三方库存类型，也不包含可长期持有的 handler。
 * 图标是当前物品栈的副本（数量固定为 1），调用方修改它不会影响真实磁盘物品。
 */
public final class DiskInfo {

    private final DiskId id;
    private final Component name;
    private final ItemStack icon;
    private final Set<DiskCapability> capabilities;

    /**
     * @param id           稳定命名空间身份
     * @param name         当前显示名
     * @param icon         图标物品；构造时复制并把数量固定为 1
     * @param capabilities 该磁盘支持的外部交互能力
     */
    public DiskInfo(DiskId id, Component name, ItemStack icon, Set<DiskCapability> capabilities) {
        this(id, name, Objects.requireNonNull(icon, "icon"), capabilities, true);
    }

    /** 测试用：只验证身份/名称/能力，不触碰 Minecraft 物品注册表。 */
    DiskInfo(DiskId id, Component name, Set<DiskCapability> capabilities) {
        this(id, name, null, capabilities, false);
    }

    private DiskInfo(DiskId id, Component name, ItemStack icon, Set<DiskCapability> capabilities,
                     boolean requireIcon) {
        this.id = Objects.requireNonNull(id, "id");
        this.name = Objects.requireNonNull(name, "name");
        if (icon == null) {
            if (requireIcon) {
                throw new NullPointerException("icon");
            }
            this.icon = null;
        } else {
            ItemStack copy = icon.copy();
            if (!copy.isEmpty()) {
                copy.setCount(1);
            }
            this.icon = copy;
        }
        this.capabilities = capabilities == null || capabilities.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(capabilities));
    }

    public DiskId id() {
        return id;
    }

    public Component name() {
        return name;
    }

    /** 返回图标副本，调用方可以安全修改。 */
    public ItemStack icon() {
        return icon == null ? null : icon.copy();
    }

    public Set<DiskCapability> capabilities() {
        return capabilities;
    }

    public boolean has(DiskCapability capability) {
        return capability != null && capabilities.contains(capability);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof DiskInfo info)) {
            return false;
        }
        return id.equals(info.id) && name.equals(info.name)
                && capabilities.equals(info.capabilities);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, capabilities);
    }

    @Override
    public String toString() {
        return "DiskInfo{" + id + ", " + name.getString() + ", " + capabilities + '}';
    }
}
