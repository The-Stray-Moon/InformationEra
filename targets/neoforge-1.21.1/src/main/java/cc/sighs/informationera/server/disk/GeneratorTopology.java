package cc.sighs.informationera.server.disk;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 发生器网络拓扑的纯数据比较。
 *
 * <p>位置用 {@code BlockPos.asLong()} 编码。一次扫描只包含当前已加载、可访问的节点和库存；
 * {@code boundaryComplete} 表示扫描没有在未加载区块处中断，因此可以安全地把它当作完整拓扑。
 * 已保存的基线只有在当前扫描与它完全一致时才算证明成功；否则必须在边界完整时重建。
 */
final class GeneratorTopology {

    private GeneratorTopology() {
    }

    record Scan(Set<Long> nodes, Set<Long> inventories, boolean boundaryComplete) {
        Scan {
            nodes = nodes == null ? Set.of() : Set.copyOf(nodes);
            inventories = inventories == null ? Set.of() : Set.copyOf(inventories);
        }

        Set<Long> all() {
            if (nodes.isEmpty()) {
                return inventories;
            }
            if (inventories.isEmpty()) {
                return nodes;
            }
            LinkedHashSet<Long> merged = new LinkedHashSet<>(nodes);
            merged.addAll(inventories);
            return Set.copyOf(merged);
        }
    }

    record Baseline(Set<Long> nodes, Set<Long> inventories) {
        Baseline {
            nodes = nodes == null ? Set.of() : Set.copyOf(nodes);
            inventories = inventories == null ? Set.of() : Set.copyOf(inventories);
        }

        Set<Long> all() {
            if (nodes.isEmpty()) {
                return inventories;
            }
            LinkedHashSet<Long> merged = new LinkedHashSet<>(nodes);
            merged.addAll(inventories);
            return Set.copyOf(merged);
        }

        static Baseline of(Scan scan) {
            return scan == null ? null : new Baseline(scan.nodes(), scan.inventories());
        }
    }

    enum Verdict {
        /** 当前拓扑与已证明的基线完全一致。 */
        PROVEN,
        /** 拓扑变化或首次挂载，且边界完整，可以安全地写入新基线。 */
        REBUILD,
        /** 拓扑不完整，不能挂载也不能改写布局。 */
        INCOMPLETE
    }

    static Verdict evaluate(Scan scan, Baseline baseline) {
        if (scan == null) {
            return Verdict.INCOMPLETE;
        }
        if (baseline == null) {
            return scan.boundaryComplete() ? Verdict.REBUILD : Verdict.INCOMPLETE;
        }
        if (scan.nodes().equals(baseline.nodes())
                && scan.inventories().equals(baseline.inventories())) {
            return Verdict.PROVEN;
        }
        return scan.boundaryComplete() ? Verdict.REBUILD : Verdict.INCOMPLETE;
    }

    static boolean intersects(Set<Long> first, Set<Long> second) {
        if (first == null || second == null || first.isEmpty() || second.isEmpty()) {
            return false;
        }
        if (first.size() > second.size()) {
            Set<Long> swap = first;
            first = second;
            second = swap;
        }
        for (Long value : first) {
            if (second.contains(value)) {
                return true;
            }
        }
        return false;
    }
}
