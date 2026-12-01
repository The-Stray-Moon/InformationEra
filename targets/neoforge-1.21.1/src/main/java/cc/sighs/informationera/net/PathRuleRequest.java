package cc.sighs.informationera.net;

import cc.sighs.informationera.server.PathRule;
import cc.sighs.informationera.server.PathRulePath;
import cc.sighs.informationera.server.PathRuleSpecial;
import cc.sighs.informationera.server.PathRuleStore;
import cc.sighs.informationera.server.PathRuleTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * {@link RequestType#PATH_RULES} 的唯一线上格式。
 *
 * <p>客户端与服务端都用这一份编解码，避免两边各自拼参数时把字段位置写反。格式版本 3：
 *
 * <pre>
 * "3", enabled, autoCreateFolders, revision, chipId, rootDestination, rootPath, specialEnabled,
 * specialMode, specialUseAutoCategorizationFolder, count,
 * 之后每条用户规则依次是 id, enabled, priority, destination, path, reservedSpecial, template
 * </pre>
 *
 * <p>根目录兜底规则与特殊规则不在规则列表里：根目标单独提交；特殊规则提交启用状态、分类方式
 * （tag/mod/tab/initial）和分类树基准（是否在磁盘根下追加自动归类文件夹）。版本 2 请求仍可
 * 解码，此时分类方式与基准传 null，由 {@link PathRuleStore} 保留服务端当前值，避免旧客户端
 * 把已配置的芯片改回默认。
 *
 * <p>这里只做结构与 id 形态校验；字段语义（模板条件、目标文件夹是否存在、优先级范围）与
 * revision 是否过期仍由 {@link PathRuleStore} 校验。已有规则必须携带服务端下发的 id，
 * 新增规则 id 留空由服务端分配；客户端不能提交 {@code root}、{@code special} 或重复 id。
 */
public final class PathRuleRequest {

    private static final String VERSION = "3";
    private static final String LEGACY_VERSION = "2";
    private static final int HEADER = 11;
    private static final int LEGACY_HEADER = 9;
    private static final int RULE_FIELDS = 7;

    private PathRuleRequest() {
    }

    /**
     * 兼容旧调用：从规则列表里的特殊规则读取分类方式与分类树基准。
     */
    public static List<String> encode(boolean enabled, boolean autoCreateFolders, int revision, UUID chipId,
                                      String rootDestination, List<String> rootPath, boolean specialEnabled,
                                      List<PathRule> rules) {
        PathRule special = null;
        if (rules != null) {
            for (PathRule rule : rules) {
                if (rule != null && rule.isSpecial()) {
                    special = rule;
                    break;
                }
            }
        }
        return encode(enabled, autoCreateFolders, revision, chipId, rootDestination, rootPath,
                specialEnabled,
                special == null || special.special() == null ? "" : special.special().mode(),
                special != null && special.special() != null
                        && special.special().useAutoCategorizationFolder(),
                rules);
    }

    public static List<String> encode(boolean enabled, boolean autoCreateFolders, int revision, UUID chipId,
                                      String rootDestination, List<String> rootPath, boolean specialEnabled,
                                      String specialMode, boolean specialUseAutoCategorizationFolder,
                                      List<PathRule> rules) {
        List<PathRule> list = rules == null ? List.of() : rules;
        List<String> args = new ArrayList<>(HEADER + list.size() * RULE_FIELDS);
        args.add(VERSION);
        args.add(enabled ? "1" : "0");
        args.add(autoCreateFolders ? "1" : "0");
        args.add(String.valueOf(Math.max(0, revision)));
        args.add(chipId == null ? "" : chipId.toString());
        args.add(rootDestination == null || rootDestination.isBlank() ? "/" : rootDestination);
        args.add(PathRulePath.encode(rootPath));
        args.add(specialEnabled ? "1" : "0");
        args.add(PathRuleSpecial.normalize(specialMode));
        args.add(specialUseAutoCategorizationFolder ? "1" : "0");
        int count = 0;
        for (PathRule rule : list) {
            if (rule == null || rule.isRoot() || rule.isSpecial()) {
                continue;
            }
            count++;
        }
        args.add(String.valueOf(count));
        for (PathRule rule : list) {
            if (rule == null || rule.isRoot() || rule.isSpecial()) {
                continue;
            }
            args.add(rule.id() == null ? "" : rule.id());
            args.add(rule.enabled() ? "1" : "0");
            args.add(String.valueOf(rule.priority()));
            args.add(rule.destination() == null ? "" : rule.destination());
            args.add(PathRulePath.encode(rule.destinationPath()));
            args.add("");
            args.add(rule.template().encode());
        }
        return args;
    }

    public static Parsed decode(List<String> args) {
        if (args == null || args.isEmpty()) {
            return null;
        }
        String version = args.get(0);
        int header;
        if (VERSION.equals(version)) {
            header = HEADER;
        } else if (LEGACY_VERSION.equals(version)) {
            header = LEGACY_HEADER;
        } else {
            return null;
        }
        if (args.size() < header) {
            return null;
        }
        boolean enabled = "1".equals(args.get(1));
        boolean autoCreateFolders = "1".equals(args.get(2));
        int revision = parseInt(args.get(3));
        UUID chipId = parseUuid(args.get(4));
        String rootDestination = sanitizeDestination(args.get(5));
        List<String> rootPath = PathRulePath.decode(args.get(6));
        boolean specialEnabled = "1".equals(args.get(7));
        String specialMode = null;
        Boolean specialUseAutoCategorization = null;
        if (header == HEADER) {
            String rawMode = args.get(8) == null ? "" : args.get(8).trim();
            if (!rawMode.isEmpty()) {
                if (!PathRuleSpecial.isValid(rawMode)) {
                    return null;
                }
                specialMode = PathRuleSpecial.normalize(rawMode);
            }
            specialUseAutoCategorization = parseRequiredBoolean(args.get(9));
            if (specialUseAutoCategorization == null) {
                return null;
            }
        }
        int count = parseInt(args.get(header - 1));
        if (revision < 0 || chipId == null || rootDestination == null || rootPath == null
                || count < 0 || count > PathRuleStore.MAX_RULES
                || args.size() != header + count * RULE_FIELDS) {
            return null;
        }
        List<PathRule> rules = new ArrayList<>(count);
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < count; i++) {
            int base = header + i * RULE_FIELDS;
            String id = args.get(base) == null ? "" : args.get(base).trim();
            if (!id.isEmpty()) {
                // 已删除/伪造的 id 交给存储层按“未知 id”拒绝，这里只挡明显非法的形态与重复。
                if (!id.matches(PathRule.ID_PATTERN) || PathRule.ROOT_ID.equals(id)
                        || PathRule.SPECIAL_ID.equals(id) || !ids.add(id)) {
                    return null;
                }
            }
            boolean ruleEnabled = "1".equals(args.get(base + 1));
            int priority = parseInt(args.get(base + 2));
            String destination = sanitizeDestination(args.get(base + 3));
            List<String> path = PathRulePath.decode(args.get(base + 4));
            String reservedSpecial = args.get(base + 5);
            PathRuleTemplate template = PathRuleTemplate.decode(args.get(base + 6));
            if (destination == null || destination.isEmpty() || path == null || !reservedSpecial.isEmpty()
                    || template == null || template.name.isBlank() || !template.hasCondition()
                    || template.encode().length() > PathRuleStore.MAX_ENCODED_TEMPLATE
                    || priority < -PathRuleStore.MAX_PRIORITY || priority > PathRuleStore.MAX_PRIORITY) {
                return null;
            }
            rules.add(new PathRule(id, template, destination, priority, ruleEnabled, null, path));
        }
        return new Parsed(enabled, autoCreateFolders, revision, chipId, rootDestination, rootPath,
                specialEnabled, specialMode, specialUseAutoCategorization, rules);
    }

    private static Boolean parseRequiredBoolean(String raw) {
        if ("1".equals(raw)) {
            return Boolean.TRUE;
        }
        if ("0".equals(raw)) {
            return Boolean.FALSE;
        }
        return null;
    }

    private static String sanitizeDestination(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return PathRuleStore.sanitizePath(raw);
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static int parseInt(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException malformed) {
            return Integer.MIN_VALUE;
        }
    }

    public record Parsed(boolean enabled, boolean autoCreateFolders, int revision, UUID chipId,
                         String rootDestination, List<String> rootPath, boolean specialEnabled,
                         String specialMode, Boolean specialUseAutoCategorizationFolder,
                         List<PathRule> rules) { }
}
