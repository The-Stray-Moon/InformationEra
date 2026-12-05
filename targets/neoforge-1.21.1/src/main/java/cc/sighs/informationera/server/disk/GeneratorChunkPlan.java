package cc.sighs.informationera.server.disk;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 储存发生器附加强加载区块的纯数据规则。
 *
 * <p>地图以发生器所在区块为中心，最多 {@link #MAP_RADIUS_CHUNKS} 个区块半径。
 * 附加区块必须与发生器区块按 4 邻接面连通：对角线、隔空区块和远方孤岛都不允许。
 * 强加载总数（含发生器区块）最多 {@link #MAX_FORCED_CHUNKS} 个。这里不访问 Minecraft
 * 类型，便于在单元测试中穷举连通性、半径、数量与请求决策。
 */
public final class GeneratorChunkPlan {

    /** 地图半径（区块）；显示为 17×17。 */
    public static final int MAP_RADIUS_CHUNKS = 8;
    /** 地图边长（区块）。 */
    public static final int MAP_SIZE_CHUNKS = MAP_RADIUS_CHUNKS * 2 + 1;
    /** 含发生器区块在内的强加载总额。 */
    public static final int MAX_FORCED_CHUNKS = 25;
    /** 可编辑的附加区块上限（发生器区块始终强加载）。 */
    public static final int MAX_EXTRA_CHUNKS = MAX_FORCED_CHUNKS - 1;

    private static final int[] NEIGHBOR_X = {1, -1, 0, 0};
    private static final int[] NEIGHBOR_Z = {0, 0, 1, -1};

    private GeneratorChunkPlan() {
    }

    /** 无符号打包区块坐标；支持负数且不依赖 Minecraft 的 ChunkPos。 */
    public static long chunkKey(int x, int z) {
        return ((long) x & 0xFFFFFFFFL) | (((long) z & 0xFFFFFFFFL) << 32);
    }

    public static int chunkX(long key) {
        return (int) key;
    }

    public static int chunkZ(long key) {
        return (int) (key >>> 32);
    }

    public static long baseKey(int baseX, int baseZ) {
        return chunkKey(baseX, baseZ);
    }

    public static boolean inRange(int baseX, int baseZ, int x, int z) {
        return Math.abs((long) x - baseX) <= MAP_RADIUS_CHUNKS
                && Math.abs((long) z - baseZ) <= MAP_RADIUS_CHUNKS;
    }

    public static boolean inRange(int baseX, int baseZ, long key) {
        return inRange(baseX, baseZ, chunkX(key), chunkZ(key));
    }

    public enum Reject {
        NONE,
        OUT_OF_RANGE,
        TOO_MANY,
        DISCONNECTED,
        BASE_SELECTED
    }

    public record Validation(boolean ok, Reject reason) {
        public Validation {
            reason = reason == null ? Reject.NONE : reason;
        }

        static Validation accept() {
            return new Validation(true, Reject.NONE);
        }

        static Validation reject(Reject reason) {
            return new Validation(false, reason);
        }
    }

    /**
     * 校验附加区块集合。集合只应包含额外区块；发生器区块本身由票据层始终保留，
     * 因此这里把“包含发生器区块”视为无效请求而不是静默接受。
     */
    public static Validation validate(int baseX, int baseZ, Set<Long> extras) {
        if (extras == null || extras.isEmpty()) {
            return Validation.accept();
        }
        if (extras.size() > MAX_EXTRA_CHUNKS) {
            return Validation.reject(Reject.TOO_MANY);
        }
        long base = baseKey(baseX, baseZ);
        for (Long key : extras) {
            if (key == null) {
                return Validation.reject(Reject.OUT_OF_RANGE);
            }
            if (key == base) {
                return Validation.reject(Reject.BASE_SELECTED);
            }
            if (!inRange(baseX, baseZ, key)) {
                return Validation.reject(Reject.OUT_OF_RANGE);
            }
        }
        if (!connected(baseX, baseZ, extras)) {
            return Validation.reject(Reject.DISCONNECTED);
        }
        return Validation.accept();
    }

    /** 发生器区块与全部附加区块是否构成单一 4 邻接连通集合。 */
    public static boolean connected(int baseX, int baseZ, Set<Long> extras) {
        long base = baseKey(baseX, baseZ);
        if (extras == null || extras.isEmpty()) {
            return true;
        }
        Set<Long> selected = new HashSet<>(extras);
        selected.add(base);
        Set<Long> visited = new HashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        visited.add(base);
        queue.add(base);
        while (!queue.isEmpty()) {
            long current = queue.removeFirst();
            int x = chunkX(current);
            int z = chunkZ(current);
            for (int i = 0; i < NEIGHBOR_X.length; i++) {
                long next = chunkKey(x + NEIGHBOR_X[i], z + NEIGHBOR_Z[i]);
                if (selected.contains(next) && visited.add(next)) {
                    queue.addLast(next);
                }
            }
        }
        return visited.size() == selected.size();
    }

    /**
     * 清理客户端输入：去掉发生器区块与重复项，丢弃半径外的区块。
     *
     * <p>丢弃而不是报错是为了让旧存档或异常请求不会把远方区块带进票据；
     * 调用方仍需对清理后的集合执行 {@link #validate}。
     */
    public static Set<Long> sanitize(int baseX, int baseZ, Collection<Long> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        long base = baseKey(baseX, baseZ);
        LinkedHashSet<Long> result = new LinkedHashSet<>();
        for (Long key : raw) {
            if (key == null || key == base || !inRange(baseX, baseZ, key)) {
                continue;
            }
            result.add(key);
        }
        return Set.copyOf(result);
    }

    public record Diff(Set<Long> add, Set<Long> remove) {
        public Diff {
            add = add == null ? Set.of() : Set.copyOf(add);
            remove = remove == null ? Set.of() : Set.copyOf(remove);
        }
    }

    /** 计算从 {@code previous} 到 {@code next} 的票据增删。 */
    public static Diff diff(Set<Long> previous, Set<Long> next) {
        Set<Long> oldSet = previous == null ? Set.of() : previous;
        Set<Long> newSet = next == null ? Set.of() : next;
        LinkedHashSet<Long> add = new LinkedHashSet<>(newSet);
        add.removeAll(oldSet);
        LinkedHashSet<Long> remove = new LinkedHashSet<>(oldSet);
        remove.removeAll(newSet);
        return new Diff(add, remove);
    }

    public enum Decision {
        APPLY,
        OWNER_DENIED,
        RUNTIME_INVALID,
        REVISION_MISMATCH,
        PLAN_INVALID
    }

    /**
     * 保存请求的权威判定顺序：所有者 → 运行态 → revision → 区块规则。
     * 任一项失败都不得写入票据或索引。
     */
    public static Decision decide(boolean owner, boolean runtimeValid,
                                 int currentRevision, int requestedRevision,
                                 Validation plan) {
        if (!owner) {
            return Decision.OWNER_DENIED;
        }
        if (!runtimeValid) {
            return Decision.RUNTIME_INVALID;
        }
        if (requestedRevision != currentRevision) {
            return Decision.REVISION_MISMATCH;
        }
        if (plan == null || !plan.ok()) {
            return Decision.PLAN_INVALID;
        }
        return Decision.APPLY;
    }
}
