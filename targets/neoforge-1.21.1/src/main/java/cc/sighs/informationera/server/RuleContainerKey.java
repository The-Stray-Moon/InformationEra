package cc.sighs.informationera.server;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.server.disk.DiskBackend;

import java.util.UUID;

/**
 * 规则容器的稳定键：芯片按 UUID，储存卡按卡的真实 UUID，其它磁盘按 {@link DiskId}。
 *
 * <p>储存卡不能使用通用 {@code card} 别名作为容器身份：换一张卡必须换一整套规则，
 * 不能把上一张卡的规则静默加载到新卡上。背包/第三方盘使用 {@link DiskId} 的稳定实例身份；
 * 显示名、槽位和物品栏位置都不参与键。
 */
public final class RuleContainerKey {

    public static final String CHIP_PREFIX = "chip:";
    public static final String CARD_PREFIX = "card:";
    public static final String DISK_PREFIX = "disk:";

    public enum Kind {
        CHIP, CARD, DISK
    }

    public record Parsed(Kind kind, String key, UUID uuid, DiskId diskId) {
    }

    private RuleContainerKey() {
    }

    public static String chip(UUID chipId) {
        return chipId == null ? "" : CHIP_PREFIX + chipId;
    }

    public static String card(UUID cardId) {
        return cardId == null ? "" : CARD_PREFIX + cardId;
    }

    public static String disk(DiskId diskId) {
        return diskId == null || diskId.isCard() ? "" : DISK_PREFIX + diskId.canonical();
    }

    public static Parsed parse(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.startsWith(CHIP_PREFIX)) {
            UUID id = parseUuid(value.substring(CHIP_PREFIX.length()));
            return id == null ? null : new Parsed(Kind.CHIP, chip(id), id, null);
        }
        if (value.startsWith(CARD_PREFIX)) {
            UUID id = parseUuid(value.substring(CARD_PREFIX.length()));
            return id == null ? null : new Parsed(Kind.CARD, card(id), id, null);
        }
        if (value.startsWith(DISK_PREFIX)) {
            DiskId id = DiskId.parse(value.substring(DISK_PREFIX.length()));
            if (id == null || id.isCard()) {
                return null;
            }
            return new Parsed(Kind.DISK, disk(id), null, id);
        }
        return null;
    }

    /** 一块已解析磁盘的容器键；卡需要真实 UUID，无法证明身份时返回 null。 */
    public static String ofBackend(DiskBackend backend) {
        if (backend == null) {
            return null;
        }
        String cardKey = card(backend);
        if (cardKey != null) {
            return cardKey;
        }
        return disk(backend.id());
    }

    public static String card(DiskBackend backend) {
        if (backend == null || backend.storageIdentities() == null) {
            return null;
        }
        for (String identity : backend.storageIdentities()) {
            if (identity != null && identity.startsWith("card:")) {
                UUID id = parseUuid(identity.substring("card:".length()));
                if (id != null) {
                    return card(id);
                }
            }
        }
        return null;
    }

    /** 该键是否是当前磁盘的稳定实例身份；不能仅凭显示名或槽位判定。 */
    public static boolean matchesBackend(String key, DiskBackend backend) {
        if (key == null || backend == null) {
            return false;
        }
        Parsed parsed = parse(key);
        if (parsed == null) {
            return false;
        }
        if (parsed.kind() == Kind.CARD) {
            return parsed.key().equals(card(backend));
        }
        if (parsed.kind() == Kind.DISK) {
            return backend.id().equals(parsed.diskId());
        }
        return false;
    }

    private static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw == null ? "" : raw.trim());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }
}
