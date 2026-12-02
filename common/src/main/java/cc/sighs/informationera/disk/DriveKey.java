package cc.sighs.informationera.disk;

import java.util.UUID;

/**
 * 资源管理器里的「磁盘」与节点 id 之间的稳定命名规则。
 *
 * <p>资源管理器可以同时挂载多块磁盘：储存卡磁盘沿用过去的裸节点 id（{@code r_root}、
 * {@code recyclebin} …），保证旧配置与旧请求完全兼容；每一只精妙背包则用自己的稳定身份
 * 作为前缀（{@code bp:<uuid>:r_root}）。前缀只改变界面和网络里的节点 id，不改变磁盘内部
 * 的父子关系，也不会把名称或槽位当成身份。
 *
 * <p>本类不依赖平台类型，供 common 层测试与客户端/服务端共用。
 */
public final class DriveKey {

    /** 储存卡磁盘的身份。裸节点 id 全部属于这块盘。 */
    public static final String CARD = "card";
    /** 背包磁盘身份的前缀。 */
    public static final String BACKPACK = "bp:";

    private DriveKey() {
    }

    /** 由背包稳定 UUID 生成磁盘身份。 */
    public static String backpack(UUID id) {
        return id == null ? BACKPACK : BACKPACK + id;
    }

    /** 是否是背包磁盘身份。 */
    public static boolean isBackpack(String driveId) {
        return driveId != null && driveId.startsWith(BACKPACK) && driveId.length() > BACKPACK.length();
    }

    /** 从节点 id 反查磁盘身份；裸 id 一律属于储存卡磁盘。 */
    public static String driveIdOf(String nodeKey) {
        if (nodeKey == null) {
            return CARD;
        }
        if (nodeKey.startsWith(BACKPACK)) {
            int end = nodeKey.indexOf(':', BACKPACK.length());
            if (end > BACKPACK.length()) {
                return nodeKey.substring(0, end);
            }
            if (end < 0) {
                try {
                    UUID.fromString(nodeKey.substring(BACKPACK.length()));
                    return nodeKey;
                } catch (IllegalArgumentException ignored) {
                    // 不是合法的裸背包身份，按普通节点处理。
                }
            }
        }
        // 第三方磁盘使用稳定命名空间身份（namespace:path），节点 key 变成
        // namespace:path:<nodeId>。节点的生成 id 不含冒号，因此第二个冒号之前就是磁盘身份。
        int first = nodeKey.indexOf(':');
        if (first > 0) {
            int second = nodeKey.indexOf(':', first + 1);
            if (second > first) {
                return nodeKey.substring(0, second);
            }
            if (isNamespaceToken(nodeKey.substring(0, first))
                    && isPathToken(nodeKey.substring(first + 1))) {
                // 只有一个冒号：这本身就是磁盘身份，而不是某个节点 key。
                return nodeKey;
            }
        }
        return CARD;
    }

    private static boolean isNamespaceToken(String value) {
        return !value.isEmpty() && value.matches("[a-z0-9_.-]+");
    }

    private static boolean isPathToken(String value) {
        return !value.isEmpty() && !value.contains(":") && value.matches("[a-z0-9_.\\-/]+");
    }

    /** 去掉背包前缀，得到磁盘内部的节点 id；储存卡节点原样返回。 */
    public static String strip(String nodeKey) {
        if (nodeKey == null) {
            return "";
        }
        String drive = driveIdOf(nodeKey);
        if (CARD.equals(drive)) {
            return nodeKey;
        }
        return nodeKey.length() <= drive.length() ? "" : nodeKey.substring(drive.length() + 1);
    }

    /** 给磁盘内部节点 id 加上磁盘前缀。储存卡磁盘不加前缀。 */
    public static String key(String driveId, String nodeId) {
        if (driveId == null || CARD.equals(driveId)) {
            return nodeId;
        }
        return driveId + ":" + nodeId;
    }

    /** 磁盘根节点在界面上的 key。 */
    public static String rootKey(String driveId) {
        return key(driveId, DiskFolder.ROOT_ID);
    }

    /** 磁盘回收站在界面上的 key。 */
    public static String recycleKey(String driveId) {
        return key(driveId, DiskFolder.RECYCLE_ID);
    }

    /** 节点 key 是否就是某块磁盘的根。 */
    public static boolean isRootKey(String nodeKey) {
        return DiskFolder.ROOT_ID.equals(strip(nodeKey));
    }

    /** 节点 key 是否就是某块磁盘的回收站。 */
    public static boolean isRecycleKey(String nodeKey) {
        return DiskFolder.RECYCLE_ID.equals(strip(nodeKey));
    }

    /** 节点 key 是否属于背包磁盘。 */
    public static boolean isBackpackKey(String nodeKey) {
        return isBackpack(driveIdOf(nodeKey));
    }
}
