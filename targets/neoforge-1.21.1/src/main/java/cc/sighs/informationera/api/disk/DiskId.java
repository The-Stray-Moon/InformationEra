package cc.sighs.informationera.api.disk;

import java.util.Objects;
import java.util.UUID;

/**
 * 一块磁盘的稳定命名空间身份。
 *
 * <p>身份只能来自磁盘自身的稳定数据（储存卡 UUID、物品自定义数据里的 UUID、
 * 第三方自己持久化的 UUID），绝不能来自显示名、物品栏槽位或菜单位置。同名磁盘、
 * 换槽、改名、掉落再拾取都不会改变 {@code DiskId}。
 *
 * <p>规范形式是 {@code namespace:path}。为了协议与旧存档兼容，储存卡在网络上仍然写
 * {@link #CARD} 的 {@code card}，精妙背包磁盘仍然写 {@code bp:<uuid>}；这两种旧形式都能被
 * {@link #parse(String)} 读回，{@link #wire()} 也会继续输出旧形式。第三方磁盘使用自己的
 * 命名空间，例如 {@code example:machine/7f3c...}。
 *
 * <p>本类不依赖精妙背包或任何可选模组类型，可在物品栏扫描、网络路由和公开 API 之间直接传递。
 */
public final class DiskId {

    /** Information Era 自己的命名空间。 */
    public static final String NAMESPACE = "informationera";
    /** 储存卡磁盘的路径。 */
    public static final String CARD_PATH = "card";
    /** 第二张及以后储存卡的路径前缀；第一张仍用 {@link #CARD} 兼容旧协议。 */
    public static final String CARD_DISK_PATH_PREFIX = "card/";
    /** 精妙背包磁盘路径前缀（规范形式）。 */
    public static final String BACKPACK_PATH_PREFIX = "backpack/";
    /** 旧协议里背包磁盘的前缀。 */
    public static final String LEGACY_BACKPACK_PREFIX = "bp:";

    /** 储存卡磁盘。 */
    public static final DiskId CARD = new DiskId(NAMESPACE, CARD_PATH);

    private static final int MAX_NAMESPACE_LENGTH = 64;
    private static final int MAX_PATH_LENGTH = 160;

    private final String namespace;
    private final String path;
    private final String canonical;
    private final String wire;
    private final boolean backpack;
    private final UUID backpackUuid;

    private DiskId(String namespace, String path) {
        this.namespace = namespace;
        this.path = path;
        this.canonical = namespace + ":" + path;
        this.backpack = NAMESPACE.equals(namespace) && path.startsWith(BACKPACK_PATH_PREFIX);
        this.backpackUuid = backpack ? parseBackpackUuid(path) : null;
        if (backpack && backpackUuid == null) {
            throw new IllegalArgumentException("invalid backpack disk id path: " + path);
        }
        this.wire = backpack
                ? LEGACY_BACKPACK_PREFIX + backpackUuid
                : (NAMESPACE.equals(namespace) && CARD_PATH.equals(path) ? CARD_PATH : canonical);
    }

    /** 由命名空间与路径构造；路径使用小写字母、数字、{@code _ . - /}。 */
    public static DiskId of(String namespace, String path) {
        String cleanNamespace = normalizeNamespace(namespace);
        String cleanPath = normalizePath(path);
        if (NAMESPACE.equals(cleanNamespace) && CARD_PATH.equals(cleanPath)) {
            return CARD;
        }
        return new DiskId(cleanNamespace, cleanPath);
    }

    /** 精妙背包磁盘的规范身份；{@code wire()} 仍输出旧协议需要的 {@code bp:<uuid>}。 */
    public static DiskId backpack(UUID id) {
        if (id == null) {
            throw new IllegalArgumentException("backpack id is required");
        }
        return new DiskId(NAMESPACE, BACKPACK_PATH_PREFIX + id);
    }

    /**
     * 第二张及以后储存卡的稳定身份。
     *
     * <p>第一张卡继续使用 {@link #CARD} 以便旧协议/旧存档直接工作；附加卡必须按真实
     * 卡 UUID 派生唯一身份，绝不能按槽位或顺序。卡被拔出后再插回，同一 UUID 仍是同一块盘。
     */
    public static DiskId cardDisk(UUID id) {
        if (id == null) {
            throw new IllegalArgumentException("card id is required");
        }
        return new DiskId(NAMESPACE, CARD_DISK_PATH_PREFIX + id);
    }

    /**
     * 解析磁盘身份，兼容旧协议与规范形式。
     *
     * @return 无法解析时返回 {@code null}，调用方必须安全拒绝，不能回退到别的盘
     */
    public static DiskId parse(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (CARD_PATH.equals(value) || canonicalOf(NAMESPACE, CARD_PATH).equals(value)) {
            return CARD;
        }
        if (value.startsWith(LEGACY_BACKPACK_PREFIX)) {
            String uuidText = value.substring(LEGACY_BACKPACK_PREFIX.length());
            try {
                return backpack(UUID.fromString(uuidText));
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
        int colon = value.indexOf(':');
        if (colon <= 0 || colon == value.length() - 1) {
            return null;
        }
        try {
            return of(value.substring(0, colon), value.substring(colon + 1));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /** 由节点 key 反推磁盘身份；裸储存卡节点返回 {@link #CARD}。 */
    public static DiskId driveIdOf(String nodeKey) {
        return parse(cc.sighs.informationera.disk.DriveKey.driveIdOf(nodeKey));
    }

    public String namespace() {
        return namespace;
    }

    public String path() {
        return path;
    }

    /** 规范形式 {@code namespace:path}，用于持久化我们自己的数据。 */
    public String canonical() {
        return canonical;
    }

    /**
     * 网络与节点 key 使用的兼容形式：储存卡 {@code card}，背包 {@code bp:<uuid>}，
     * 第三方磁盘 {@code namespace:path}。
     */
    public String wire() {
        return wire;
    }

    public boolean isCard() {
        return CARD.equals(this);
    }

    /**
     * 卡磁盘的 UUID；第一张卡的旧身份 {@link #CARD} 返回 null（它由设备槽位解析），
     * 附加卡返回路径里的真实 UUID。
     */
    public UUID cardUuid() {
        if (!NAMESPACE.equals(namespace) || !path.startsWith(CARD_DISK_PATH_PREFIX)) {
            return null;
        }
        try {
            return UUID.fromString(path.substring(CARD_DISK_PATH_PREFIX.length()));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /** 是否是按 UUID 标识的附加储存卡磁盘。 */
    public boolean isCardDisk() {
        return cardUuid() != null;
    }

    /** 是否是任何形式的储存卡磁盘（第一张旧身份或附加 UUID 身份）。 */
    public boolean isCardLike() {
        return isCard() || isCardDisk();
    }

    public boolean isBackpack() {
        return backpack;
    }

    /** 背包磁盘的自定义 UUID；不是背包磁盘时返回 null。 */
    public UUID backpackUuid() {
        return backpackUuid;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof DiskId diskId)) {
            return false;
        }
        return namespace.equals(diskId.namespace) && path.equals(diskId.path);
    }

    @Override
    public int hashCode() {
        return Objects.hash(namespace, path);
    }

    @Override
    public String toString() {
        return canonical;
    }

    private static String normalizeNamespace(String namespace) {
        if (namespace == null) {
            throw new IllegalArgumentException("namespace is required");
        }
        String value = namespace.trim().toLowerCase(java.util.Locale.ROOT);
        if (value.isEmpty() || value.length() > MAX_NAMESPACE_LENGTH
                || !value.matches("[a-z0-9_.-]+")) {
            throw new IllegalArgumentException("invalid disk namespace: " + namespace);
        }
        return value;
    }

    private static String normalizePath(String path) {
        if (path == null) {
            throw new IllegalArgumentException("path is required");
        }
        String value = path.trim().toLowerCase(java.util.Locale.ROOT);
        if (value.isEmpty() || value.length() > MAX_PATH_LENGTH
                || value.startsWith("/") || value.endsWith("/")
                || value.contains("//") || value.contains(":")
                || !value.matches("[a-z0-9_.\\-/]+")) {
            throw new IllegalArgumentException("invalid disk path: " + path);
        }
        for (String segment : value.split("/")) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("invalid disk path segment: " + path);
            }
        }
        return value;
    }

    private static UUID parseBackpackUuid(String path) {
        String uuidText = path.substring(BACKPACK_PATH_PREFIX.length());
        try {
            return UUID.fromString(uuidText);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String canonicalOf(String namespace, String path) {
        return namespace + ":" + path;
    }
}
