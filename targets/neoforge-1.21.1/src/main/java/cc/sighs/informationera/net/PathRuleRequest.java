package cc.sighs.informationera.net;

import cc.sighs.informationera.server.PathRule;
import cc.sighs.informationera.server.PathRuleStore;
import cc.sighs.informationera.server.PathRuleTemplate;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * {@link RequestType#PATH_RULES} 的唯一线上格式。
 *
 * <p>客户端与服务端都用这一份编解码，避免两边各自拼参数时把字段位置写反。格式：
 * {@code enabled}, {@code revision}, {@code rootDestination}, {@code count}，
 * 之后每条用户规则依次是 {@code id}, {@code enabled}, {@code template}, {@code destination},
 * {@code priority}。根目录兜底规则不在这里提交，只提交它的目标文件夹。
 *
 * <p>这里只做结构与 id 形态校验；字段语义（模板条件、目标文件夹是否存在、优先级范围）与
 * revision 是否过期仍由 {@link PathRuleStore} 校验。已有规则必须携带服务端下发的 id，
 * 新增规则 id 留空由服务端分配；客户端不能提交 {@code root} 或重复 id。
 */
public final class PathRuleRequest {

    private PathRuleRequest() { }

    public static List<String> encode(boolean enabled, int revision, String rootDestination, List<PathRule> rules) {
        List<PathRule> list = rules == null ? List.of() : rules;
        List<String> args = new ArrayList<>(4 + list.size() * 5);
        args.add(enabled ? "1" : "0");
        args.add(String.valueOf(Math.max(0, revision)));
        args.add(rootDestination == null || rootDestination.isBlank() ? "/" : rootDestination);
        int count = 0;
        for (PathRule rule : list) {
            if (rule == null || rule.isRoot()) {
                continue;
            }
            count++;
        }
        args.add(String.valueOf(count));
        for (PathRule rule : list) {
            if (rule == null || rule.isRoot()) {
                continue;
            }
            args.add(rule.id() == null ? "" : rule.id());
            args.add(rule.enabled() ? "1" : "0");
            args.add(rule.template().encode());
            args.add(rule.destination() == null ? "" : rule.destination());
            args.add(String.valueOf(rule.priority()));
        }
        return args;
    }

    public static Parsed decode(List<String> args) {
        if (args == null || args.size() < 4) {
            return null;
        }
        boolean enabled = "1".equals(args.get(0));
        int revision = parseInt(args.get(1));
        String rootDestination = PathRuleStore.sanitizePath(args.get(2));
        int count = parseInt(args.get(3));
        if (revision < 0 || rootDestination == null || count < 0 || count > PathRuleStore.MAX_RULES
                || args.size() != 4 + count * 5) {
            return null;
        }
        List<PathRule> rules = new ArrayList<>(count);
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < count; i++) {
            int base = 4 + i * 5;
            String id = args.get(base) == null ? "" : args.get(base).trim();
            if (!id.isEmpty()) {
                // 已删除/伪造的 id 交给存储层按“未知 id”拒绝，这里只挡明显非法的形态与重复。
                if (!id.matches(PathRule.ID_PATTERN) || PathRule.ROOT_ID.equals(id) || !ids.add(id)) {
                    return null;
                }
            }
            boolean ruleEnabled = "1".equals(args.get(base + 1));
            PathRuleTemplate template = PathRuleTemplate.decode(args.get(base + 2));
            String destination = PathRuleStore.sanitizePath(args.get(base + 3));
            int priority = parseInt(args.get(base + 4));
            if (template == null || destination == null
                    || priority < -PathRuleStore.MAX_PRIORITY || priority > PathRuleStore.MAX_PRIORITY) {
                return null;
            }
            rules.add(new PathRule(id, template, destination, priority, ruleEnabled));
        }
        return new Parsed(enabled, revision, rootDestination, rules);
    }

    private static int parseInt(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException malformed) {
            return Integer.MIN_VALUE;
        }
    }

    public record Parsed(boolean enabled, int revision, String rootDestination, List<PathRule> rules) { }
}
