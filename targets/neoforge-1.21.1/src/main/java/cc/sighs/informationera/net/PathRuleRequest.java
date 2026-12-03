package cc.sighs.informationera.net;

import cc.sighs.informationera.api.disk.DiskId;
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
 * <p>客户端与服务端都用这一份编解码，避免两边各自拼参数时把字段位置写反。格式版本 4：
 *
 * <pre>
 * "4", enabled, autoCreateFolders, revision, chipId,
 * rootDiskId, rootDestination, rootPath,
 * specialEnabled, specialMode, specialUseAutoCategorizationFolder, specialDiskId, count,
 * 之后每条用户规则依次是 id, enabled, priority, diskId, destination, path, reservedSpecial, template
 * </pre>
 *
 * <p>根目录兜底规则与特殊规则不在规则列表里：根目标与绑定磁盘单独提交；特殊规则提交启用状态、
 * 分类方式（tag/mod/tab/initial）、分类树基准（是否在磁盘根下追加自动归类文件夹）与绑定磁盘。
 * 版本 3/2 请求仍可解码，此时每条规则与根/特殊规则都按储存卡恢复；版本 3 的分类方式与基准
 * 仍有效，版本 2 传 null，由 {@link PathRuleStore} 保留服务端当前值，避免旧客户端把已配置的
 * 芯片改回默认。
 *
 * <p>这里只做结构与 id 形态校验；字段语义（模板条件、目标文件夹是否存在、优先级范围、磁盘
 * 身份是否已知）与 revision 是否过期仍由 {@link PathRuleStore} 校验。已有规则必须携带服务端
 * 下发的 id，新增规则 id 留空由服务端分配；客户端不能提交 {@code root}、{@code special} 或
 * 重复 id。
 */
public final class PathRuleRequest {

    private static final String VERSION = "4";
    private static final String VERSION_5 = "5";
    private static final int HEADER_5 = 12;
    private static final int RULE_FIELDS_5 = 5;
    private static final String VERSION_3 = "3";
    private static final String VERSION_2 = "2";
    private static final int HEADER = 13;
    private static final int HEADER_3 = 11;
    private static final int HEADER_2 = 9;
    private static final int RULE_FIELDS = 8;
    private static final int LEGACY_RULE_FIELDS = 7;

    private PathRuleRequest() {
    }

    /**
     * 兼容旧调用：根与特殊规则都按储存卡编码，特殊规则从规则列表里读取分类方式与基准。
     */
    public static List<String> encode(boolean enabled, boolean autoCreateFolders, int revision, UUID chipId,
                                      String rootDestination, List<String> rootPath, boolean specialEnabled,
                                      List<PathRule> rules) {
        PathRule special = findSpecial(rules);
        return encode(enabled, autoCreateFolders, revision, chipId, DiskId.CARD.wire(),
                rootDestination, rootPath, specialEnabled,
                special == null || special.special() == null ? "" : special.special().mode(),
                special != null && special.special() != null
                        && special.special().useAutoCategorizationFolder(),
                special == null ? DiskId.CARD.wire() : special.diskId(), rules);
    }

    public static List<String> encode(boolean enabled, boolean autoCreateFolders, int revision, UUID chipId,
                                      String rootDestination, List<String> rootPath, boolean specialEnabled,
                                      String specialMode, boolean specialUseAutoCategorizationFolder,
                                      List<PathRule> rules) {
        PathRule special = findSpecial(rules);
        return encode(enabled, autoCreateFolders, revision, chipId, DiskId.CARD.wire(),
                rootDestination, rootPath, specialEnabled, specialMode,
                specialUseAutoCategorizationFolder,
                special == null ? DiskId.CARD.wire() : special.diskId(), rules);
    }

    /** 完整编码：根与特殊规则分别带绑定磁盘，用户规则保留各自磁盘。 */
    public static List<String> encode(boolean enabled, boolean autoCreateFolders, int revision, UUID chipId,
                                      String rootDiskId, String rootDestination, List<String> rootPath,
                                      boolean specialEnabled, String specialMode,
                                      boolean specialUseAutoCategorizationFolder, String specialDiskId,
                                      List<PathRule> rules) {
        List<PathRule> list = rules == null ? List.of() : rules;
        List<String> args = new ArrayList<>(HEADER + list.size() * RULE_FIELDS);
        args.add(VERSION);
        args.add(enabled ? "1" : "0");
        args.add(autoCreateFolders ? "1" : "0");
        args.add(String.valueOf(Math.max(0, revision)));
        args.add(chipId == null ? "" : chipId.toString());
        args.add(wireOrCard(rootDiskId));
        args.add(rootDestination == null || rootDestination.isBlank() ? "/" : rootDestination);
        args.add(PathRulePath.encode(rootPath));
        args.add(specialEnabled ? "1" : "0");
        args.add(PathRuleSpecial.normalize(specialMode));
        args.add(specialUseAutoCategorizationFolder ? "1" : "0");
        args.add(wireOrCard(specialDiskId));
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
            args.add(rule.diskId() == null ? "" : rule.diskId());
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
        int ruleFields;
        if (VERSION.equals(version)) {
            header = HEADER;
            ruleFields = RULE_FIELDS;
        } else if (VERSION_3.equals(version)) {
            header = HEADER_3;
            ruleFields = LEGACY_RULE_FIELDS;
        } else if (VERSION_2.equals(version)) {
            header = HEADER_2;
            ruleFields = LEGACY_RULE_FIELDS;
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
        String rootDiskId = DiskId.CARD.wire();
        String rootDestination;
        List<String> rootPath;
        boolean specialEnabled;
        String specialMode = null;
        Boolean specialUseAutoCategorization = null;
        String specialDiskId = DiskId.CARD.wire();
        int count;
        if (header == HEADER) {
            rootDiskId = parseDiskStrict(args.get(5));
            rootDestination = sanitizeDestination(args.get(6));
            rootPath = PathRulePath.decode(args.get(7));
            specialEnabled = "1".equals(args.get(8));
            String rawMode = args.get(9) == null ? "" : args.get(9).trim();
            if (!rawMode.isEmpty()) {
                if (!PathRuleSpecial.isValid(rawMode)) {
                    return null;
                }
                specialMode = PathRuleSpecial.normalize(rawMode);
            }
            specialUseAutoCategorization = parseRequiredBoolean(args.get(10));
            if (specialUseAutoCategorization == null) {
                return null;
            }
            specialDiskId = parseDiskStrict(args.get(11));
            count = parseInt(args.get(12));
        } else {
            rootDestination = sanitizeDestination(args.get(5));
            rootPath = PathRulePath.decode(args.get(6));
            specialEnabled = "1".equals(args.get(7));
            if (header == HEADER_3) {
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
                count = parseInt(args.get(10));
            } else {
                count = parseInt(args.get(8));
            }
        }
        if (revision < 0 || chipId == null || rootDiskId == null || rootDestination == null
                || rootPath == null || specialDiskId == null || count < 0
                || count > PathRuleStore.MAX_RULES
                || args.size() != header + count * ruleFields) {
            return null;
        }
        List<PathRule> rules = new ArrayList<>(count);
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < count; i++) {
            int base = header + i * ruleFields;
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
            String diskId = DiskId.CARD.wire();
            int destinationIndex = base + 3;
            if (ruleFields == RULE_FIELDS) {
                diskId = parseDiskStrict(args.get(base + 3));
                if (diskId == null) {
                    return null;
                }
                destinationIndex = base + 4;
            }
            String destination = sanitizeDestination(args.get(destinationIndex));
            List<String> path = PathRulePath.decode(args.get(destinationIndex + 1));
            String reservedSpecial = args.get(destinationIndex + 2);
            PathRuleTemplate template = PathRuleTemplate.decode(args.get(destinationIndex + 3));
            if (destination == null || destination.isEmpty() || path == null || !reservedSpecial.isEmpty()
                    || template == null || template.name.isBlank() || !template.hasCondition()
                    || template.encode().length() > PathRuleStore.MAX_ENCODED_TEMPLATE
                    || priority < -PathRuleStore.MAX_PRIORITY || priority > PathRuleStore.MAX_PRIORITY) {
                return null;
            }
            rules.add(new PathRule(id, template, destination, priority, ruleEnabled, null, path, diskId));
        }
        return new Parsed(enabled, autoCreateFolders, revision, chipId, rootDiskId, rootDestination,
                rootPath, specialEnabled, specialMode, specialUseAutoCategorization, specialDiskId, rules);
    }


    /** v5：源/目标容器独立，规则只带可移植名称链。 */
    public static List<String> encodeContainer(String sourceKey, String targetKey,
                                               boolean enabled, boolean autoCreateFolders, int revision,
                                               int sourceRevision, List<String> rootPath,
                                               boolean specialEnabled, String specialMode,
                                               boolean specialUseAutoCategorizationFolder,
                                               List<PathRule> rules) {
        List<PathRule> list = rules == null ? List.of() : rules;
        List<String> args = new ArrayList<>(HEADER_5 + list.size() * RULE_FIELDS_5);
        args.add(VERSION_5);
        args.add(sourceKey == null ? "" : sourceKey);
        args.add(targetKey == null ? "" : targetKey);
        args.add(enabled ? "1" : "0");
        args.add(autoCreateFolders ? "1" : "0");
        args.add(String.valueOf(Math.max(0, revision)));
        args.add(String.valueOf(Math.max(0, sourceRevision)));
        args.add(PathRulePath.encode(rootPath));
        args.add(specialEnabled ? "1" : "0");
        args.add(PathRuleSpecial.normalize(specialMode));
        args.add(specialUseAutoCategorizationFolder ? "1" : "0");
        int count = 0;
        for (PathRule rule : list) {
            if (rule != null && !rule.isRoot() && !rule.isSpecial()) {
                count++;
            }
        }
        args.add(String.valueOf(count));
        for (PathRule rule : list) {
            if (rule == null || rule.isRoot() || rule.isSpecial()) {
                continue;
            }
            args.add(rule.id() == null ? "" : rule.id());
            args.add(rule.enabled() ? "1" : "0");
            args.add(String.valueOf(rule.priority()));
            args.add(PathRulePath.encode(rule.destinationPath()));
            args.add(rule.template().encode());
        }
        return args;
    }

    /** 解析 v5；结构非法返回 null，语义与容器授权由服务端继续校验。 */
    public static Parsed5 decodeContainer(List<String> args) {
        if (args == null || args.size() < HEADER_5 || !VERSION_5.equals(args.get(0))) {
            return null;
        }
        String sourceKey = args.get(1) == null ? "" : args.get(1).trim();
        String targetKey = args.get(2) == null ? "" : args.get(2).trim();
        boolean enabled = "1".equals(args.get(3));
        boolean autoCreate = "1".equals(args.get(4));
        int revision = parseInt(args.get(5));
        int sourceRevision = parseInt(args.get(6));
        List<String> rootPath = PathRulePath.decode(args.get(7));
        boolean specialEnabled = "1".equals(args.get(8));
        String rawMode = args.get(9) == null ? "" : args.get(9).trim();
        String specialMode = "";
        if (!rawMode.isEmpty()) {
            if (!PathRuleSpecial.isValid(rawMode)) {
                return null;
            }
            specialMode = PathRuleSpecial.normalize(rawMode);
        }
        Boolean specialAuto = parseRequiredBoolean(args.get(10));
        int count = parseInt(args.get(11));
        if (sourceKey.isEmpty() || targetKey.isEmpty() || revision < 0 || sourceRevision < 0
                || rootPath == null || specialAuto == null || count < 0 || count > PathRuleStore.MAX_RULES
                || args.size() != HEADER_5 + count * RULE_FIELDS_5) {
            return null;
        }
        List<PathRule> rules = new ArrayList<>(count);
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < count; i++) {
            int base = HEADER_5 + i * RULE_FIELDS_5;
            String id = args.get(base) == null ? "" : args.get(base).trim();
            if (!id.isEmpty() && (!id.matches(PathRule.ID_PATTERN) || PathRule.ROOT_ID.equals(id)
                    || PathRule.SPECIAL_ID.equals(id) || !ids.add(id))) {
                return null;
            }
            boolean ruleEnabled = "1".equals(args.get(base + 1));
            int priority = parseInt(args.get(base + 2));
            List<String> path = PathRulePath.decode(args.get(base + 3));
            PathRuleTemplate template = PathRuleTemplate.decode(args.get(base + 4));
            if (path == null || template == null || template.name.isBlank()
                    || !template.hasCondition()
                    || template.encode().length() > PathRuleStore.MAX_ENCODED_TEMPLATE
                    || priority < -PathRuleStore.MAX_PRIORITY || priority > PathRuleStore.MAX_PRIORITY) {
                return null;
            }
            rules.add(PathRuleStore.portableUserRule(id, template, path, priority, ruleEnabled));
        }
        return new Parsed5(sourceKey, targetKey, enabled, autoCreate, revision, sourceRevision,
                rootPath, specialEnabled, specialMode, specialAuto, rules);
    }

    private static PathRule findSpecial(List<PathRule> rules) {
        if (rules == null) {
            return null;
        }
        for (PathRule rule : rules) {
            if (rule != null && rule.isSpecial()) {
                return rule;
            }
        }
        return null;
    }

    /** v4 磁盘身份必须显式且可解析；空值/非法值都拒绝，不能悄悄回落到储存卡。 */
    private static String parseDiskStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        DiskId parsed = DiskId.parse(raw.trim());
        return parsed == null ? null : parsed.wire();
    }

    private static String wireOrCard(String raw) {
        if (raw == null || raw.isBlank()) {
            return DiskId.CARD.wire();
        }
        DiskId parsed = DiskId.parse(raw.trim());
        return parsed == null ? "" : parsed.wire();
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
                         String rootDiskId, String rootDestination, List<String> rootPath,
                         boolean specialEnabled, String specialMode,
                         Boolean specialUseAutoCategorizationFolder, String specialDiskId,
                         List<PathRule> rules) { }

    public record Parsed5(String sourceKey, String targetKey, boolean enabled,
                          boolean autoCreateFolders, int revision, int sourceRevision,
                          List<String> rootPath,
                          boolean specialEnabled, String specialMode,
                          Boolean specialUseAutoCategorizationFolder, List<PathRule> rules) { }
}
