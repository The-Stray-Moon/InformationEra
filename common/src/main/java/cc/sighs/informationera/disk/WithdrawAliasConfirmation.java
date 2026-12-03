package cc.sighs.informationera.disk;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 「取出全部库存会清空多个文件别名」时的服务端确认策略。
 *
 * <p>文件只是库存的别名：同一种物品可以有多个文件，但它们共享一份数量。一次取出把库存
 * 清零时，当前实现会删掉全部别名文件。为了避免玩家在不知情的情况下失去整理好的别名，
 * 服务端先做一次只读预检；只有「本次操作确实会取空库存、别名多于一个、物品栏放得下、
 * 点选文件真实属于该物品」时才签发一次性票据，客户端据此弹出确认。
 *
 * <p>确认请求只带票据与选择，保留文件由票据绑定，客户端不能换成别的文件。票据短时有效、
 * 按玩家单例、取用即失效；提交时服务端重新核对库存数量、别名指纹与保留文件归属，
 * 任何并发变化都会让确认安全失败而不是部分执行。
 *
 * <p>本类不依赖平台类型，可在 common 层直接测试。
 */
public final class WithdrawAliasConfirmation {

    /** 票据有效期：足够玩家读完确认框，又短到换盘/死亡后不会留下可复用的旧票据。 */
    public static final long TICKET_TTL_MILLIS = 30_000L;
    /** 只有多个别名时才有「保留哪一个」的问题。 */
    public static final int MIN_ALIASES_FOR_PROMPT = 2;

    /** 确认框里的三个选择。 */
    public enum Choice {
        /** 取空库存并移除全部别名（当前行为）。 */
        REMOVE_ALL,
        /** 取空库存，保留玩家点选的文件（数量显示 0），移除其它别名。 */
        KEEP_ONE,
        /** 什么都不做。 */
        CANCEL
    }

    /** 票据对应的取出目的地。 */
    public enum Target {
        INVENTORY,
        SLOT
    }

    private WithdrawAliasConfirmation() {
    }

    /**
     * 预检结果。{@link #needsConfirmation()} 为 true 时调用方才可以签发票据；
     * 为 false 时按原有的「能取多少取多少」流程执行。
     */
    public static final class Preflight {
        private final boolean needsConfirmation;
        private final long available;
        private final long planned;
        private final long room;
        private final int aliasCount;
        private final String keepFileId;
        private final String fingerprint;
        private final boolean preserveAllAliases;

        private Preflight(boolean needsConfirmation, long available, long planned, long room,
                          int aliasCount, String keepFileId, String fingerprint,
                          boolean preserveAllAliases) {
            this.needsConfirmation = needsConfirmation;
            this.available = available;
            this.planned = planned;
            this.room = room;
            this.aliasCount = aliasCount;
            this.keepFileId = keepFileId == null ? "" : keepFileId;
            this.fingerprint = fingerprint == null ? "" : fingerprint;
            this.preserveAllAliases = preserveAllAliases;
        }

        public boolean needsConfirmation() {
            return needsConfirmation;
        }

        public long available() {
            return available;
        }

        /** 本次操作原本会取出的数量；确认只在它与 {@link #available()} 相等时出现。 */
        public long planned() {
            return planned;
        }

        public long room() {
            return room;
        }

        public int aliasCount() {
            return aliasCount;
        }

        public String keepFileId() {
            return keepFileId;
        }

        public String fingerprint() {
            return fingerprint;
        }

        /** 磁盘设置要求取空保留全部别名时，别名选择无意义。 */
        public boolean preserveAllAliases() {
            return preserveAllAliases;
        }
    }

    /**
     * 只读预检，不改变磁盘。
     *
     * @param disk        当前磁盘
     * @param key         物品标识
     * @param keepFileId  客户端点选的文件 id；服务端会验证它属于该物品
     * @param takeLimit   本次最多会取出的数量（已按堆叠上限/目标槽位剩余空间夹过）
     * @param room        当前还能放进目标（物品栏或槽位）的数量
     */
    public static Preflight preflight(PlayerDisk disk, ItemKey key, String keepFileId,
                                      long takeLimit, long room) {
        return preflight(disk, key, keepFileId, takeLimit, room, null, false);
    }

    /**
     * 只读预检，限定参与确认的可见别名集合。
     *
     * <p>共享盘只把 ACL 可见的别名传给这里；隐藏/不可写别名不进入确认计数和指纹，
     * 以免泄露它们的存在。取空时它们由调用方作为受保护别名保留为 0。
     */
    public static Preflight preflight(PlayerDisk disk, ItemKey key, String keepFileId,
                                      long takeLimit, long room, java.util.Set<String> visibleAliasIds) {
        return preflight(disk, key, keepFileId, takeLimit, room, visibleAliasIds, false);
    }

    public static Preflight preflight(PlayerDisk disk, ItemKey key, String keepFileId,
                                      long takeLimit, long room, java.util.Set<String> visibleAliasIds,
                                      boolean preserveAllAliases) {
        long available = disk == null || key == null ? 0L : disk.quantityOf(key);
        long planned = Math.min(Math.max(0L, takeLimit), Math.max(0L, available));
        java.util.List<String> aliases = visibleAliasIds == null
                ? (disk == null || key == null ? java.util.List.of() : disk.aliasFileIds(key))
                : new java.util.ArrayList<>(visibleAliasIds);
        long usableRoom = Math.max(0L, room);
        boolean fullDrain = planned > 0L && planned == available;
        boolean keepValid = disk != null && keepFileBelongsTo(disk, key, keepFileId);
        boolean needs = !preserveAllAliases
                && fullDrain
                && aliases.size() >= MIN_ALIASES_FOR_PROMPT
                && usableRoom >= available
                && keepValid;
        String fingerprint = fingerprintOf(aliases);
        return new Preflight(needs, available, planned, usableRoom, aliases.size(), keepFileId,
                fingerprint, preserveAllAliases);
    }

    private static String fingerprintOf(java.util.List<String> aliases) {
        java.util.List<String> copy = new java.util.ArrayList<>(aliases);
        java.util.Collections.sort(copy);
        return String.join("", copy);
    }

    /** 文件是否存在、是否引用该物品。服务端也只信这个判断，不信客户端自报的归属。 */
    public static boolean keepFileBelongsTo(PlayerDisk disk, ItemKey key, String fileId) {
        if (disk == null || key == null || fileId == null || fileId.isEmpty()) {
            return false;
        }
        DiskFile file = disk.file(fileId);
        return file != null && file.key().equals(key);
    }

    /**
     * 是否属于「必须带一个合法保留文件」的完整取空操作。
     *
     * <p>预检说需要确认、但保留文件无效时，服务端不能退化成静默移除全部别名，
     * 也不能直接执行；调用方应拒绝这次请求，等客户端带上真实条目 id 再来。
     */
    public static boolean requiresKeepFile(Preflight preflight) {
        if (preflight == null) {
            return false;
        }
        return !preflight.preserveAllAliases
                && preflight.planned > 0L
                && preflight.planned == preflight.available
                && preflight.aliasCount >= MIN_ALIASES_FOR_PROMPT
                && preflight.room >= preflight.available;
    }

    /**
     * 票据是否仍与磁盘一致。
     *
     * <p>库存数量、别名数量和别名指纹三者一起校验：数量没变但别名被增删/替换也会失败。
     */
    public static boolean matches(PlayerDisk disk, Ticket ticket) {
        return matches(disk, ticket, null);
    }

    public static boolean matches(PlayerDisk disk, Ticket ticket, java.util.Set<String> visibleAliasIds) {
        if (disk == null || ticket == null) {
            return false;
        }
        java.util.List<String> aliases = visibleAliasIds == null
                ? disk.aliasFileIds(ticket.key()) : new java.util.ArrayList<>(visibleAliasIds);
        return disk.quantityOf(ticket.key()) == ticket.available()
                && aliases.size() == ticket.aliasCount()
                && Objects.equals(fingerprintOf(aliases), ticket.fingerprint())
                && keepFileBelongsTo(disk, ticket.key(), ticket.keepFileId());
    }

    /**
     * 在物品已经成功放入目标之后，按选择结算磁盘。
     *
     * <p>整个过程包在 {@link PlayerDisk.Snapshot} 里：保留文件归属不符、库存被并发改动或
     * 任何运行时异常都会回滚到调用前的磁盘状态，不会留下「物品已放进物品栏、别名却清了一半」
     * 的中间态。
     *
     * @param keepFileId 客户端提交的保留文件；必须与票据绑定的文件完全一致
     * @return 被移除的别名数量（保留的那一个不计入）；失败返回 {@code -1}，取消返回 {@code 0}
     */
    public static int settle(PlayerDisk disk, Ticket ticket, Choice choice, String keepFileId) {
        return settle(disk, ticket, choice, keepFileId, null, null);
    }

    /**
     * 结算确认，取空时保留受保护别名。
     *
     * @param visibleAliasIds  票据签名时的可见别名集合；null 表示全部
     * @param protectedAliasIds 取空时必须保留（显示 0）的隐藏/不可写别名；null 表示没有
     */
    public static int settle(PlayerDisk disk, Ticket ticket, Choice choice, String keepFileId,
                             java.util.Set<String> visibleAliasIds,
                             java.util.Set<String> protectedAliasIds) {
        if (disk == null || ticket == null || choice == null) {
            return -1;
        }
        // 取消永远无状态变化，即使票据已经过期，也不需要报错。
        if (choice == Choice.CANCEL) {
            return 0;
        }
        if (!matches(disk, ticket, visibleAliasIds)) {
            return -1;
        }
        PlayerDisk.Snapshot snapshot = disk.snapshot();
        try {
            java.util.Set<String> protect = protectedAliasIds == null
                    ? java.util.Set.of() : protectedAliasIds;
            // 别名去留只由磁盘设置与 ACL 决定。即使旧客户端提交 KEEP_ONE（或换了保留文件），
            // 这里也不能额外保留任何可写别名。
            int removed = disk.withdrawAllPreservingAliases(ticket.key(), protect,
                    java.util.Set.of());
            if (removed < 0) {
                disk.restore(snapshot);
                return -1;
            }
            return choice == Choice.KEEP_ONE ? removed : ticket.aliasCount();
        } catch (RuntimeException e) {
            disk.restore(snapshot);
            return -1;
        }
    }

    /**
     * 只取出一部分，并保证不会把库存取空。
     *
     * <p>确认提交时物品栏可能已经被别的动作占满；此时只能放进一部分。部分放入不能清别名，
     * 因此先假设「最多只能取 available-1」，让 {@link PlayerDisk#withdraw} 永远走不到清别名
     * 的分支。
     */
    public static long withdrawPartial(PlayerDisk disk, ItemKey key, long amount) {
        if (disk == null || key == null) {
            return 0L;
        }
        long available = disk.quantityOf(key);
        long take = Math.min(Math.max(0L, amount), Math.max(0L, available - 1L));
        if (take <= 0L) {
            return 0L;
        }
        return disk.withdraw(key, take);
    }

    /**
     * 一张确认票据：绑定玩家、储存卡、物品、点选文件、签名时的库存/别名快照与目的地。
     */
    public static final class Ticket {
        private final String token;
        private final UUID playerId;
        private final UUID cardId;
        /** 目标储存身份：卡 uuid 或背包磁盘 id；确认时重新校验它仍属于该玩家。 */
        private final String storageId;
        private final ItemKey key;
        private final String keepFileId;
        private final long available;
        private final int aliasCount;
        private final String fingerprint;
        private final Target target;
        private final int slotIndex;
        private final int containerId;
        private final long expiresAt;

        private Ticket(String token, UUID playerId, UUID cardId, String storageId, ItemKey key,
                       String keepFileId, long available, int aliasCount, String fingerprint,
                       Target target, int slotIndex, int containerId, long expiresAt) {
            this.token = token;
            this.playerId = playerId;
            this.cardId = cardId;
            this.storageId = storageId == null ? "" : storageId;
            this.key = key;
            this.keepFileId = keepFileId == null ? "" : keepFileId;
            this.available = available;
            this.aliasCount = aliasCount;
            this.fingerprint = fingerprint == null ? "" : fingerprint;
            this.target = target == null ? Target.INVENTORY : target;
            this.slotIndex = slotIndex;
            this.containerId = containerId;
            this.expiresAt = expiresAt;
        }

        public String token() {
            return token;
        }

        public UUID playerId() {
            return playerId;
        }

        public UUID cardId() {
            return cardId;
        }

        /** 卡 uuid 或背包磁盘 id；服务端用它重新挂载同一块盘。 */
        public String storageId() {
            return storageId;
        }

        public ItemKey key() {
            return key;
        }

        public String keepFileId() {
            return keepFileId;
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

        public Target target() {
            return target;
        }

        public int slotIndex() {
            return slotIndex;
        }

        /** 槽位所属容器菜单 id；物品栏目标为 -1。防止确认期间换了容器后放到错误槽位。 */
        public int containerId() {
            return containerId;
        }

        public long expiresAt() {
            return expiresAt;
        }

        public boolean isExpired(long now) {
            return now >= expiresAt;
        }
    }

    /**
     * 服务端票据表：每个玩家只保留一张票据，签发新票据会顶掉旧的。
     *
     * <p>取用即删除，因此双击确认、网络重放或重复提交都只有第一次生效。
     */
    public static final class Tickets {
        private final Map<UUID, Ticket> active = new HashMap<>();

        public synchronized Ticket issue(UUID playerId, UUID cardId, ItemKey key, String keepFileId,
                                         long available, int aliasCount, String fingerprint,
                                         Target target, int slotIndex, int containerId, long now) {
            return issue(playerId, cardId, cardId == null ? "" : cardId.toString(), key, keepFileId,
                    available, aliasCount, fingerprint, target, slotIndex, containerId, now);
        }

        /** 背包磁盘没有卡 uuid：用稳定磁盘身份做票据校验。 */
        public synchronized Ticket issue(UUID playerId, String storageId, ItemKey key, String keepFileId,
                                         long available, int aliasCount, String fingerprint,
                                         Target target, int slotIndex, int containerId, long now) {
            return issue(playerId, null, storageId, key, keepFileId, available, aliasCount,
                    fingerprint, target, slotIndex, containerId, now);
        }

        private synchronized Ticket issue(UUID playerId, UUID cardId, String storageId, ItemKey key,
                                          String keepFileId, long available, int aliasCount,
                                          String fingerprint, Target target, int slotIndex,
                                          int containerId, long now) {
            if (playerId == null || storageId == null || storageId.isEmpty() || key == null) {
                return null;
            }
            Ticket ticket = new Ticket(UUID.randomUUID().toString(), playerId, cardId, storageId, key,
                    keepFileId, available, aliasCount, fingerprint, target, slotIndex, containerId,
                    now + TICKET_TTL_MILLIS);
            active.put(playerId, ticket);
            return ticket;
        }

        public synchronized Ticket issue(UUID playerId, UUID cardId, ItemKey key, String keepFileId,
                                         long available, int aliasCount, String fingerprint,
                                         Target target, int slotIndex, long now) {
            return issue(playerId, cardId, key, keepFileId, available, aliasCount, fingerprint,
                    target, slotIndex, -1, now);
        }

        public synchronized Ticket issue(UUID playerId, UUID cardId, ItemKey key, String keepFileId,
                                         long available, int aliasCount, String fingerprint, long now) {
            return issue(playerId, cardId, key, keepFileId, available, aliasCount, fingerprint,
                    Target.INVENTORY, -1, -1, now);
        }

        /**
         * 取走票据；不存在、已过期或不属于该玩家时返回 null。
         *
         * <p>取走即删除，保证一次性使用。
         */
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
            if (!ticket.token.equals(token)) {
                return null;
            }
            active.remove(playerId);
            return ticket;
        }

        /** 主动丢弃票据（取消确认时用）；token 不匹配则什么也不做。 */
        public synchronized void discard(UUID playerId, String token) {
            Ticket ticket = active.get(playerId);
            if (ticket != null && ticket.token.equals(token)) {
                active.remove(playerId);
            }
        }

        /** 死亡重生、退出登录时清掉该玩家的票据。 */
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
