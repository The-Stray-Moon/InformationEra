package cc.sighs.informationera.server;

/**
 * 一条自动归类规则：筛选模板快照 + 目标文件夹 + 优先级 + 启用状态。
 *
 * <p>{@code id} 由服务端分配并持久化，客户端只引用既有 id；新增规则提交空 id，由服务端在
 * 接受时生成。{@link #ROOT_ID} 是唯一的根目录兜底规则：永远存在、永远排在最后、模板固定，
 * 客户端只能改它的目标文件夹。
 */
public record PathRule(String id, PathRuleTemplate template, String destination, int priority, boolean enabled) {

    /** 根目录兜底规则的稳定 id；客户端不能新建、删除或改优先级。 */
    public static final String ROOT_ID = "root";
    /** 合法 id 的格式；服务端生成与客户端引用都受此约束。 */
    public static final String ID_PATTERN = "[a-z][a-z0-9]{0,31}";

    public PathRule {
        id = id == null ? "" : id.trim();
        destination = destination == null ? "" : destination.trim();
    }

    public boolean isRoot() {
        return ROOT_ID.equals(id);
    }
}
