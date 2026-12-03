package cc.sighs.informationera.share;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * 一块真实磁盘的共享 ACL。
 *
 * <p>所有者只作为 ACL 元数据保存，不参与库存存储位置：磁盘内容仍由原来的
 * {@code PlayerDiskStore}（储存卡 UUID）或第三方 provider 保存。所有者始终拥有
 * {@link ShareAccess#MANAGE}，且不能被规则降权或删除。
 *
 * <p>规则按文件夹保存。求值从根到目标逐层进行，每层内从上到下匹配，最后命中的规则
 * 覆盖继承值；因此子目录可以显式拒绝父目录的允许，也可以重新开放。
 */
public final class ShareAcl {

    public static final int MAX_FOLDERS = 512;
    public static final int MAX_RULES_PER_FOLDER = 64;

    private UUID owner;
    private final Map<String, List<ShareRule>> rulesByFolder;
    private int revision;

    public ShareAcl(UUID owner) {
        this(owner, new LinkedHashMap<>(), 0);
    }

    public ShareAcl(UUID owner, Map<String, List<ShareRule>> rules, int revision) {
        if (owner == null) {
            throw new IllegalArgumentException("owner is required");
        }
        this.owner = owner;
        this.rulesByFolder = new LinkedHashMap<>();
        if (rules != null) {
            for (Map.Entry<String, List<ShareRule>> entry : rules.entrySet()) {
                if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) {
                    continue;
                }
                List<ShareRule> clean = cleanRules(entry.getValue());
                if (!clean.isEmpty()) {
                    this.rulesByFolder.put(entry.getKey(), clean);
                }
                if (this.rulesByFolder.size() >= MAX_FOLDERS) {
                    break;
                }
            }
        }
        this.revision = Math.max(0, revision);
    }

    private static List<ShareRule> cleanRules(List<ShareRule> source) {
        List<ShareRule> clean = new ArrayList<>();
        for (ShareRule rule : source) {
            if (rule == null) {
                continue;
            }
            if (clean.size() >= MAX_RULES_PER_FOLDER) {
                break;
            }
            if (rule.subjects().size() > ShareRule.MAX_SUBJECTS) {
                continue;
            }
            clean.add(rule);
        }
        return List.copyOf(clean);
    }

    public UUID owner() {
        return owner;
    }

    public void setOwner(UUID owner) {
        if (owner != null) {
            this.owner = owner;
        }
    }

    public int revision() {
        return revision;
    }

    public void setRevision(int revision) {
        this.revision = Math.max(0, revision);
    }

    public boolean isOwner(UUID viewer) {
        return viewer != null && viewer.equals(owner);
    }

    public Map<String, List<ShareRule>> folders() {
        Map<String, List<ShareRule>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, List<ShareRule>> entry : rulesByFolder.entrySet()) {
            copy.put(entry.getKey(), entry.getValue());
        }
        return Collections.unmodifiableMap(copy);
    }

    public List<ShareRule> rules(String folderId) {
        return rulesByFolder.getOrDefault(folderId, List.of());
    }

    public boolean hasRules(String folderId) {
        return !rules(folderId).isEmpty();
    }

    public boolean isEmpty() {
        return rulesByFolder.isEmpty();
    }

    public int ruleCount() {
        int total = 0;
        for (List<ShareRule> rules : rulesByFolder.values()) {
            total += rules.size();
        }
        return total;
    }

    /** 设置某文件夹的规则；空列表等价于删除该层显式规则。 */
    public void setRules(String folderId, List<ShareRule> rules) {
        if (folderId == null || folderId.isBlank()) {
            return;
        }
        if (rules == null || rules.isEmpty()) {
            rulesByFolder.remove(folderId);
            return;
        }
        if (!rulesByFolder.containsKey(folderId) && rulesByFolder.size() >= MAX_FOLDERS) {
            return;
        }
        List<ShareRule> clean = cleanRules(rules);
        if (clean.isEmpty()) {
            rulesByFolder.remove(folderId);
        } else {
            rulesByFolder.put(folderId, clean);
        }
    }

    public void clearFolder(String folderId) {
        if (folderId != null) {
            rulesByFolder.remove(folderId);
        }
    }

    /**
     * 求一条真实磁盘路径上的有效权限。
     *
     * @param path   从磁盘根到目标文件夹的文件夹 id（包含根和目标本身）；目标为文件时传其父目录路径
     * @param viewer 查看者；null 仅 ALL 规则命中
     * @param teams  查看者当前 scoreboard 队伍；每次实时读取
     */
    public ShareAccess evaluate(List<String> path, UUID viewer, Set<String> teams) {
        if (isOwner(viewer)) {
            return ShareAccess.MANAGE;
        }
        ShareAccess current = ShareAccess.NONE;
        if (path == null) {
            return current;
        }
        for (String folderId : path) {
            if (folderId == null) {
                continue;
            }
            for (ShareRule rule : rules(folderId)) {
                if (rule.matches(viewer, teams)) {
                    current = rule.access();
                }
            }
        }
        return current;
    }

    /**
     * 从任意文件夹向上回溯出根路径后求值。
     *
     * @param parentOf 文件夹 id -> 父文件夹 id；根返回 null。遇到循环/缺失立即停止，
     *                 不把残缺路径当成允许
     */
    public ShareAccess evaluateFolder(String folderId, Function<String, String> parentOf,
                                      UUID viewer, Set<String> teams) {
        return evaluate(pathTo(folderId, parentOf), viewer, teams);
    }

    /** 文件夹 id 到根的可移植路径；根包含在第一个元素。 */
    public static List<String> pathTo(String folderId, Function<String, String> parentOf) {
        if (folderId == null || folderId.isBlank()) {
            return List.of();
        }
        List<String> path = new ArrayList<>();
        Set<String> seen = new java.util.LinkedHashSet<>();
        String current = folderId;
        while (current != null && seen.add(current) && path.size() <= 128) {
            path.add(current);
            current = parentOf == null ? null : parentOf.apply(current);
        }
        Collections.reverse(path);
        return path;
    }

    /** 所有出现过的允许规则中的主体，用于客户端选择器；不包含所有玩家标记。 */
    public List<ShareSubject> subjects() {
        List<ShareSubject> result = new ArrayList<>();
        for (List<ShareRule> rules : rulesByFolder.values()) {
            for (ShareRule rule : rules) {
                for (ShareSubject subject : rule.subjects()) {
                    if (!subject.isAll() && !result.contains(subject)) {
                        result.add(subject);
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    public ShareAcl copy() {
        return new ShareAcl(owner, rulesByFolder, revision);
    }

    @Override
    public String toString() {
        return "ShareAcl{" + owner + ", folders=" + rulesByFolder.size()
                + ", rules=" + ruleCount() + ", revision=" + revision + '}';
    }
}
