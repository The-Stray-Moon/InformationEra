package cc.sighs.informationera.server.disk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 同一玩家携带多个终端时的稳定选择：每个物理网络只保留一个可用终端。
 *
 * <p>真实终端的可用性、绑定和网络解析在调用方完成；本类只负责去重规则，便于单元测试。
 * 已经由发生器暴露的网络由 {@code blockedIdentities} 排除，避免同一库存出现两块盘。
 */
final class CarriedTerminalSelection {

    private CarriedTerminalSelection() {
    }

    record Candidate(String wireId, String networkKey, String selectionKey,
                     boolean available, Set<String> identities) {
        Candidate {
            identities = identities == null ? Set.of() : Set.copyOf(identities);
        }

        boolean conflictsWith(Set<String> blocked) {
            if (blocked == null || blocked.isEmpty() || identities.isEmpty()) {
                return false;
            }
            for (String identity : identities) {
                if (blocked.contains(identity)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * @return 每个网络键最早的一个可用候选，按网络键、选择键稳定排序
     */
    static List<Candidate> select(List<Candidate> candidates, Set<String> blockedIdentities) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        List<Candidate> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator.comparing(Candidate::networkKey)
                .thenComparing(Candidate::selectionKey)
                .thenComparing(Candidate::wireId));
        Map<String, Candidate> selected = new LinkedHashMap<>();
        for (Candidate candidate : sorted) {
            if (!candidate.available() || candidate.conflictsWith(blockedIdentities)) {
                continue;
            }
            selected.putIfAbsent(candidate.networkKey(), candidate);
        }
        List<Candidate> result = new ArrayList<>(selected.values());
        result.sort(Comparator.comparing(Candidate::networkKey)
                .thenComparing(Candidate::wireId));
        return List.copyOf(result);
    }
}
