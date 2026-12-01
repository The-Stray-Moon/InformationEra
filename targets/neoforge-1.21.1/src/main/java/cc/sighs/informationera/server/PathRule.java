package cc.sighs.informationera.server;

import java.util.List;

/**
 * 一条自动归类规则：筛选模板快照（或特殊动态分类）+ 目标文件夹 + 优先级 + 启用状态。
 *
 * <p>{@code id} 由服务端分配并持久化，客户端只引用既有 id；新增规则提交空 id，由服务端在
 * 接受时生成。{@link #ROOT_ID} 是唯一的根目录兜底规则：永远存在、永远排在最后、模板固定，
 * 客户端只能改它的目标文件夹。{@link #SPECIAL_ID} 是初始化芯片时产生的特殊规则：没有可编辑
 * 条件，按 {@link PathRuleSpecial} 动态分类；分类方式与分类树基准可随时切换，目标固定为
 * 磁盘根（分类树基准不等于根兜底规则的 destination）。
 *
 * <p>{@code destination} 是文件夹 id；{@code destinationPath} 是从根到目标的显示名链，只在
 * id 因删除失效、且自动建目录开启时用于逐层重建。两者都由服务端在保存时按磁盘现状校准。
 */
public record PathRule(String id, PathRuleTemplate template, String destination, int priority,
                       boolean enabled, PathRuleSpecial special, List<String> destinationPath) {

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
        if (special != null && special.mode().isEmpty()) {
            special = null;
        }
    }

    /** 普通用户规则（无特殊分类、无恢复路径）。 */
    public PathRule(String id, PathRuleTemplate template, String destination, int priority, boolean enabled) {
        this(id, template, destination, priority, enabled, null, List.of());
    }

    /** 普通用户规则 + 恢复路径。 */
    public PathRule(String id, PathRuleTemplate template, String destination, int priority, boolean enabled,
                    List<String> destinationPath) {
        this(id, template, destination, priority, enabled, null, destinationPath);
    }

    public boolean isRoot() {
        return ROOT_ID.equals(id);
    }

    public boolean isSpecial() {
        return special != null;
    }

    public PathRule withDestination(String newDestination, List<String> newPath) {
        return new PathRule(id, template, newDestination, priority, enabled, special, newPath);
    }

    public PathRule withEnabled(boolean newEnabled) {
        return new PathRule(id, template, destination, priority, newEnabled, special, destinationPath);
    }

    public PathRule withPriority(int newPriority) {
        return new PathRule(id, template, destination, newPriority, enabled, special, destinationPath);
    }
}
