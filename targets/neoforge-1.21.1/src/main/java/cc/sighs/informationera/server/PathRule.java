package cc.sighs.informationera.server;

import cc.sighs.informationera.api.disk.DiskId;

import java.util.List;

/**
 * 一条自动归类规则：筛选模板快照（或特殊动态分类）+ 绑定磁盘 + 目标文件夹 + 优先级 + 启用状态。
 *
 * <p>{@code id} 由服务端分配并持久化，客户端只引用既有 id；新增规则提交空 id，由服务端在
 * 接受时生成。{@link #ROOT_ID} 是唯一的根目录兜底规则：永远存在、永远排在最后、模板固定，
 * 客户端只能改它的绑定磁盘与目标文件夹。{@link #SPECIAL_ID} 是初始化芯片时产生的特殊规则：
 * 没有可编辑条件，按 {@link PathRuleSpecial} 动态分类；分类方式与分类树基准可随时切换，
 * 目标固定为绑定磁盘的根（分类树基准不等于根兜底规则的 destination）。
 *
 * <p>{@code diskId} 是稳定磁盘身份；旧存档/旧协议没有该字段时按储存卡恢复，但新保存的
 * 规则必须显式绑定，切换磁盘时绝不能把旧规则重定向到其它盘。{@code destination} 是绑定
 * 磁盘内的文件夹 id；{@code destinationPath} 是从该磁盘根到目标的显示名链，只在 id 因删除
 * 失效、且自动建目录开启时用于逐层重建。两者都由服务端在保存时按绑定磁盘现状校准。
 */
public record PathRule(String id, PathRuleTemplate template, String destination, int priority,
                       boolean enabled, PathRuleSpecial special, List<String> destinationPath,
                       String diskId) {

    /** 根目录兜底规则的稳定 id；客户端不能新建、删除或改优先级。 */
    public static final String ROOT_ID = "root";
    /** 芯片初始化产生的动态分类规则 id；普通规则不能占用。 */
    public static final String SPECIAL_ID = "special";
    /** 合法 id 的格式；服务端生成与客户端引用都受此约束。 */
    public static final String ID_PATTERN = "[a-z][a-z0-9]{0,31}";

    public PathRule {
        id = id == null ? "" : id.trim();
        destination = destination == null ? "" : destination.trim();
        destinationPath = destinationPath == null ? List.of() : List.copyOf(destinationPath);
        diskId = normalizeDiskId(diskId);
        if (special != null && special.mode().isEmpty()) {
            special = null;
        }
    }

    /** 旧调用：未显式绑定磁盘时按储存卡恢复（兼容旧存档/旧协议）。 */
    public PathRule(String id, PathRuleTemplate template, String destination, int priority,
                    boolean enabled, PathRuleSpecial special, List<String> destinationPath) {
        this(id, template, destination, priority, enabled, special, destinationPath, null);
    }

    /** 普通用户规则（无特殊分类、无恢复路径）。 */
    public PathRule(String id, PathRuleTemplate template, String destination, int priority, boolean enabled) {
        this(id, template, destination, priority, enabled, null, List.of(), null);
    }

    /** 普通用户规则 + 恢复路径。 */
    public PathRule(String id, PathRuleTemplate template, String destination, int priority, boolean enabled,
                    List<String> destinationPath) {
        this(id, template, destination, priority, enabled, null, destinationPath, null);
    }

    /** 普通用户规则 + 恢复路径 + 显式绑定磁盘。 */
    public PathRule(String id, PathRuleTemplate template, String destination, int priority, boolean enabled,
                    List<String> destinationPath, String diskId) {
        this(id, template, destination, priority, enabled, null, destinationPath, diskId);
    }

    public boolean isRoot() {
        return ROOT_ID.equals(id);
    }

    /** 新容器规则不绑定磁盘：目标只由执行磁盘根 + destinationPath 决定。 */
    public boolean isPortable() {
        return diskId.isEmpty();
    }

    public boolean isSpecial() {
        return special != null;
    }

    public PathRule withDestination(String newDestination, List<String> newPath) {
        return new PathRule(id, template, newDestination, priority, enabled, special, newPath, diskId);
    }

    public PathRule withEnabled(boolean newEnabled) {
        return new PathRule(id, template, destination, priority, newEnabled, special, destinationPath, diskId);
    }

    public PathRule withPriority(int newPriority) {
        return new PathRule(id, template, destination, newPriority, enabled, special, destinationPath, diskId);
    }

    public PathRule withDisk(String newDiskId) {
        return new PathRule(id, template, destination, priority, enabled, special, destinationPath, newDiskId);
    }

    /** 显式绑定磁盘 + 目标。 */
    public PathRule withTarget(String newDiskId, String newDestination, List<String> newPath) {
        return new PathRule(id, template, newDestination, priority, enabled, special, newPath, newDiskId);
    }

    private static String normalizeDiskId(String raw) {
        if (raw == null) {
            // 旧规则没有磁盘字段：旧系统只有储存卡，因此按卡恢复，而不是猜当前盘。
            return DiskId.CARD.wire();
        }
        if (raw.isBlank()) {
            // 新规则不绑定磁盘；空串是“便携路径”的显式标记，与旧数据的 null 不同。
            return "";
        }
        DiskId parsed = DiskId.parse(raw);
        return parsed == null ? "" : parsed.wire();
    }
}
