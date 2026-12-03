package cc.sighs.informationera.share;

/**
 * 共享等级。数值只用于比较，不是持久化格式；持久化使用 {@link #wire()}。
 *
 * <p>语义：
 * <ul>
 *   <li>{@link #NONE}：明确拒绝（用于覆盖父目录的允许规则）。</li>
 *   <li>{@link #READ}：可见、可搜索、可预览，但不能取物或改动布局。</li>
 *   <li>{@link #WRITE}：可存入、取出、整理自己可见的目录。</li>
 *   <li>{@link #MANAGE}：在授权范围内管理规则、彻底删除与清空回收站。</li>
 * </ul>
 *
 * <p>所有者永远拥有 {@link #MANAGE}，不需要也不允许写入 ACL 规则。
 */
public enum ShareAccess {
    NONE(0, "none"),
    READ(1, "read"),
    WRITE(2, "write"),
    MANAGE(3, "manage");

    private final int rank;
    private final String wire;

    ShareAccess(int rank, String wire) {
        this.rank = rank;
        this.wire = wire;
    }

    public int rank() {
        return rank;
    }

    public String wire() {
        return wire;
    }

    public boolean atLeast(ShareAccess required) {
        return required != null && rank >= required.rank;
    }

    public boolean canRead() {
        return rank >= READ.rank;
    }

    public boolean canWrite() {
        return rank >= WRITE.rank;
    }

    public boolean canManage() {
        return rank >= MANAGE.rank;
    }

    /** 解析失败返回 {@link #NONE}，调用方不得把损坏的规则当成允许。 */
    public static ShareAccess parse(String raw) {
        if (raw == null) {
            return NONE;
        }
        String value = raw.trim().toLowerCase(java.util.Locale.ROOT);
        for (ShareAccess access : values()) {
            if (access.wire.equals(value)) {
                return access;
            }
        }
        return NONE;
    }

    /** 由权限等级生成；未知等级返回 {@link #NONE}。 */
    public static ShareAccess fromRank(int rank) {
        for (ShareAccess access : values()) {
            if (access.rank == rank) {
                return access;
            }
        }
        return NONE;
    }
}
