package cc.sighs.informationera.disk;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 跨盘真实转移的一次性票据。
 *
 * <p>跨盘不是复制文件别名，而是把真实数量从一块盘移到另一块盘。服务端在预检时签发
 * 一张短时票据，绑定玩家、源/目标磁盘的真实储存身份、源/目标文件夹、点选文件、
 * 库存/别名快照和数量上限；确认时重新解析两盘并逐项比对。票据取用即失效，过期、
 * 换盘、移盘、重放或并发改动都会安全失败且不写入任何一侧。
 *
 * <p>本类不依赖平台类型，可在 common 层直接测试。
 */
public final class CrossDriveTransfer {

    /** 票据有效期：足够玩家拖动滑条，又短到换盘后不会留下可复用的旧票据。 */
    public static final long TICKET_TTL_MILLIS = 45_000L;
    /** 批量选择/枚举上限：确保一次确认的工作量可预测，且不会把请求包撑爆。 */
    public static final int MAX_BATCH_SELECTIONS = 64;
    public static final int MAX_BATCH_LINES = 128;
    public static final int MAX_BATCH_NODES = 4096;

    /** 复制/拆半：每种物品转移 {@code ceil(available/2)}，1 个也转移 1 个。 */
    public static long copyHalf(long available) {
        if (available <= 0L) {
            return 0L;
        }
        return available / 2L + available % 2L;
    }

    /** 确认时对源别名的处理。 */
    public enum Choice {
        /** 保留点选文件（数量显示 0），移除其它别名。 */
        KEEP_SOURCE_FILE,
        /** 完全转移，移除源文件别名。 */
        REMOVE_SOURCE_ALIASES,
        /** 什么都不做。 */
        CANCEL
    }

    private CrossDriveTransfer() {
    }

    /** 一张跨盘转移票据。 */
    public static final class Ticket {
        private final String token;
        private final UUID playerId;
        private final String sourceDrive;
        private final String targetDrive;
        private final String sourceStorageId;
        private final String targetStorageId;
        private final String sourceStorageKey;
        private final String targetStorageKey;
        private final String sourceFolderId;
        private final String targetFolderId;
        private final String sourceFileId;
        private final ItemKey key;
        private final long available;
        private final int aliasCount;
        private final String fingerprint;
        private final boolean transferAll;
        private final long maxQuantity;
        private final long expiresAt;

        private Ticket(String token, UUID playerId, String sourceDrive, String targetDrive,
                       String sourceStorageId, String targetStorageId,
                       String sourceStorageKey, String targetStorageKey,
                       String sourceFolderId, String targetFolderId, String sourceFileId,
                       ItemKey key, long available, int aliasCount, String fingerprint,
                       boolean transferAll, long maxQuantity, long expiresAt) {
            this.token = token;
            this.playerId = playerId;
            this.sourceDrive = sourceDrive;
            this.targetDrive = targetDrive;
            this.sourceStorageId = sourceStorageId;
            this.targetStorageId = targetStorageId;
            this.sourceStorageKey = sourceStorageKey;
            this.targetStorageKey = targetStorageKey;
            this.sourceFolderId = sourceFolderId;
            this.targetFolderId = targetFolderId;
            this.sourceFileId = sourceFileId;
            this.key = key;
            this.available = available;
            this.aliasCount = aliasCount;
            this.fingerprint = fingerprint == null ? "" : fingerprint;
            this.transferAll = transferAll;
            this.maxQuantity = maxQuantity;
            this.expiresAt = expiresAt;
        }

        public String token() {
            return token;
        }

        public UUID playerId() {
            return playerId;
        }

        public String sourceDrive() {
            return sourceDrive;
        }

        public String targetDrive() {
            return targetDrive;
        }

        /** 卡的 UUID 字符串或槽位型磁盘的稳定 drive id，不是字面量 {@code card}。 */
        public String sourceStorageId() {
            return sourceStorageId;
        }

        public String targetStorageId() {
            return targetStorageId;
        }

        /** 源盘真实储存身份集合的稳定键；用于识别同一份底层库存的伪跨盘。 */
        public String sourceStorageKey() {
            return sourceStorageKey;
        }

        public String targetStorageKey() {
            return targetStorageKey;
        }

        public String sourceFolderId() {
            return sourceFolderId;
        }

        public String targetFolderId() {
            return targetFolderId;
        }

        public String sourceFileId() {
            return sourceFileId;
        }

        public ItemKey key() {
            return key;
        }

        public long available() {
            return available;
        }

        public int aliasCount() {
            return aliasCount;
        }

        public String fingerprint() {
            return fingerprint;
        }

        /** true 表示剪切/拖动等“请求全部转移”，确认时忽略客户端数量。 */
        public boolean transferAll() {
            return transferAll;
        }

        /** 预检时目标还能接收的最大数量：数量型盘为来源可用量，槽位型盘同样以 available 为上限。 */
        public long maxQuantity() {
            return maxQuantity;
        }

        public long expiresAt() {
            return expiresAt;
        }

        public boolean isExpired(long now) {
            return now >= expiresAt;
        }
    }

    /**
     * 服务端票据表：每个玩家同时只保留一张跨盘票据。
     *
     * <p>签发新票据会顶掉旧的；取用即删除，因此双击确认或网络重放只有第一次生效。
     */
    public static final class Tickets {
        private final Map<UUID, Ticket> active = new HashMap<>();

        public synchronized Ticket issue(UUID playerId, String sourceDrive, String targetDrive,
                                         String sourceStorageId, String targetStorageId,
                                         String sourceStorageKey, String targetStorageKey,
                                         String sourceFolderId, String targetFolderId,
                                         String sourceFileId, ItemKey key, long available,
                                         int aliasCount, String fingerprint, boolean transferAll,
                                         long maxQuantity, long now) {
            if (playerId == null || key == null || sourceFileId == null || sourceFileId.isEmpty()
                    || sourceDrive == null || sourceDrive.isEmpty()
                    || targetDrive == null || targetDrive.isEmpty()
                    || sourceStorageKey == null || targetStorageKey == null
                    || maxQuantity <= 0L) {
                return null;
            }
            Ticket ticket = new Ticket(UUID.randomUUID().toString(), playerId, sourceDrive,
                    targetDrive, sourceStorageId == null ? "" : sourceStorageId,
                    targetStorageId == null ? "" : targetStorageId, sourceStorageKey,
                    targetStorageKey, sourceFolderId == null ? "" : sourceFolderId,
                    targetFolderId == null ? "" : targetFolderId, sourceFileId, key,
                    Math.max(0L, available), Math.max(0, aliasCount), fingerprint,
                    transferAll, Math.max(0L, maxQuantity), now + TICKET_TTL_MILLIS);
            active.put(playerId, ticket);
            return ticket;
        }

        /** 取走票据；不存在、已过期或不属于该玩家时返回 null。 */
        public synchronized Ticket take(UUID playerId, String token, long now) {
            if (playerId == null || token == null || token.isEmpty()) {
                return null;
            }
            Ticket ticket = active.get(playerId);
            if (ticket == null) {
                return null;
            }
            if (ticket.isExpired(now)) {
                active.remove(playerId);
                return null;
            }
            if (!Objects.equals(ticket.token, token)) {
                return null;
            }
            active.remove(playerId);
            return ticket;
        }

        public synchronized void discard(UUID playerId, String token) {
            Ticket ticket = active.get(playerId);
            if (ticket != null && Objects.equals(ticket.token, token)) {
                active.remove(playerId);
            }
        }

        public synchronized void forget(UUID playerId) {
            if (playerId != null) {
                active.remove(playerId);
            }
        }

        public synchronized void clear() {
            active.clear();
        }

        public synchronized int size() {
            return active.size();
        }
    }

    /** 批量转移中的一种物品；同一源的同一 ItemKey 只出现一次。 */
    public static final class BatchLine {
        private final String sourceFileId;
        private final ItemKey key;
        private final String displayName;
        private final long available;
        private final long planned;
        private final int aliasCount;
        private final String fingerprint;
        private final List<String> targetPath;

        public BatchLine(String sourceFileId, ItemKey key, String displayName, long available,
                         long planned, int aliasCount, String fingerprint, List<String> targetPath) {
            this.sourceFileId = sourceFileId == null ? "" : sourceFileId;
            this.key = key;
            this.displayName = displayName == null ? "" : displayName;
            this.available = Math.max(0L, available);
            this.planned = Math.max(0L, planned);
            this.aliasCount = Math.max(0, aliasCount);
            this.fingerprint = fingerprint == null ? "" : fingerprint;
            this.targetPath = targetPath == null ? List.of() : List.copyOf(targetPath);
        }

        /** 代表文件；用于确认时重新校验源节点仍然存在。 */
        public String sourceFileId() {
            return sourceFileId;
        }

        public ItemKey key() {
            return key;
        }

        public String displayName() {
            return displayName;
        }

        /** 预检时源盘该物品的真实数量。 */
        public long available() {
            return available;
        }

        /** 计划转移数量：复制为 ceil(available/2)，剪切为 available。 */
        public long planned() {
            return planned;
        }

        public int aliasCount() {
            return aliasCount;
        }

        public String fingerprint() {
            return fingerprint;
        }

        /** 目标盘内从目标根开始的相对文件夹名链；空表示目标文件夹本身。 */
        public List<String> targetPath() {
            return targetPath;
        }
    }

    /** 多选/文件夹整批预检票据。确认时一次性执行，不做逐项弹窗。 */
    public static final class BatchTicket {
        private final String token;
        private final UUID playerId;
        private final String sourceDrive;
        private final String targetDrive;
        private final String sourceStorageId;
        private final String targetStorageId;
        private final String sourceStorageKey;
        private final String targetStorageKey;
        private final String targetFolderId;
        private final boolean copy;
        private final List<String> selectedKeys;
        private final String sourceTreeFingerprint;
        private final List<BatchLine> lines;
        private final long expiresAt;

        private BatchTicket(String token, UUID playerId, String sourceDrive, String targetDrive,
                            String sourceStorageId, String targetStorageId,
                            String sourceStorageKey, String targetStorageKey,
                            String targetFolderId, boolean copy, List<String> selectedKeys,
                            String sourceTreeFingerprint, List<BatchLine> lines, long expiresAt) {
            this.token = token;
            this.playerId = playerId;
            this.sourceDrive = sourceDrive;
            this.targetDrive = targetDrive;
            this.sourceStorageId = sourceStorageId == null ? "" : sourceStorageId;
            this.targetStorageId = targetStorageId == null ? "" : targetStorageId;
            this.sourceStorageKey = sourceStorageKey;
            this.targetStorageKey = targetStorageKey;
            this.targetFolderId = targetFolderId == null ? "" : targetFolderId;
            this.copy = copy;
            this.selectedKeys = selectedKeys == null ? List.of() : List.copyOf(selectedKeys);
            this.sourceTreeFingerprint = sourceTreeFingerprint == null ? "" : sourceTreeFingerprint;
            this.lines = lines == null ? List.of() : List.copyOf(lines);
            this.expiresAt = expiresAt;
        }

        public String token() {
            return token;
        }

        public UUID playerId() {
            return playerId;
        }

        public String sourceDrive() {
            return sourceDrive;
        }

        public String targetDrive() {
            return targetDrive;
        }

        public String sourceStorageId() {
            return sourceStorageId;
        }

        public String targetStorageId() {
            return targetStorageId;
        }

        public String sourceStorageKey() {
            return sourceStorageKey;
        }

        public String targetStorageKey() {
            return targetStorageKey;
        }

        public String targetFolderId() {
            return targetFolderId;
        }

        public boolean copy() {
            return copy;
        }

        public List<String> selectedKeys() {
            return selectedKeys;
        }

        public String sourceTreeFingerprint() {
            return sourceTreeFingerprint;
        }

        public List<BatchLine> lines() {
            return lines;
        }

        public long expiresAt() {
            return expiresAt;
        }

        public boolean isExpired(long now) {
            return now >= expiresAt;
        }
    }

    /** 批量票据表；和单项票据一样每个玩家同时只保留一张。 */
    public static final class BatchTickets {
        private final Map<UUID, BatchTicket> active = new HashMap<>();

        public synchronized BatchTicket issue(UUID playerId, String sourceDrive, String targetDrive,
                                               String sourceStorageId, String targetStorageId,
                                               String sourceStorageKey, String targetStorageKey,
                                               String targetFolderId, boolean copy,
                                               List<String> selectedKeys, String sourceTreeFingerprint,
                                               List<BatchLine> lines, long now) {
            if (playerId == null || sourceDrive == null || sourceDrive.isEmpty()
                    || targetDrive == null || targetDrive.isEmpty()
                    || sourceStorageKey == null || targetStorageKey == null
                    || targetFolderId == null || targetFolderId.isEmpty()
                    || selectedKeys == null || selectedKeys.isEmpty()
                    || selectedKeys.size() > MAX_BATCH_SELECTIONS
                    || lines == null || lines.size() > MAX_BATCH_LINES) {
                return null;
            }
            BatchTicket ticket = new BatchTicket(UUID.randomUUID().toString(), playerId,
                    sourceDrive, targetDrive, sourceStorageId, targetStorageId, sourceStorageKey,
                    targetStorageKey, targetFolderId, copy, selectedKeys, sourceTreeFingerprint,
                    lines, now + TICKET_TTL_MILLIS);
            active.put(playerId, ticket);
            return ticket;
        }

        public synchronized BatchTicket take(UUID playerId, String token, long now) {
            if (playerId == null || token == null || token.isEmpty()) {
                return null;
            }
            BatchTicket ticket = active.get(playerId);
            if (ticket == null) {
                return null;
            }
            if (ticket.isExpired(now)) {
                active.remove(playerId);
                return null;
            }
            if (!Objects.equals(ticket.token, token)) {
                return null;
            }
            active.remove(playerId);
            return ticket;
        }

        public synchronized void forget(UUID playerId) {
            if (playerId != null) {
                active.remove(playerId);
            }
        }

        public synchronized void clear() {
            active.clear();
        }

        public synchronized int size() {
            return active.size();
        }
    }
}
