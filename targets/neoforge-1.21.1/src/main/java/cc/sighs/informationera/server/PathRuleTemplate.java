package cc.sighs.informationera.server;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Server-visible immutable snapshot of an explorer filter template. */
public final class PathRuleTemplate {
    public final String name;
    public final String search;
    public final Set<String> tags;
    public final Set<String> mods;
    public final Set<String> tabs;
    public final Set<String> keywords;
    /** 资源管理器的“展开子目录/去重”视图开关；规则匹配物品时忽略这两项。 */
    public final boolean includeSubfolders;
    public final boolean dedupe;

    public PathRuleTemplate(String name, String search, Collection<String> tags, Collection<String> mods,
                            Collection<String> tabs, Collection<String> keywords,
                            boolean includeSubfolders, boolean dedupe) {
        this.name = clean(name, 80);
        this.search = clean(search, 120);
        this.tags = copy(tags);
        this.mods = copy(mods);
        this.tabs = copy(tabs);
        this.keywords = copy(keywords);
        this.includeSubfolders = includeSubfolders;
        this.dedupe = dedupe;
    }

    /** 至少带一个匹配条件；没有任何条件的模板会命中全部物品，不允许作为自动归类规则。 */
    public boolean hasCondition() {
        return !search.isBlank() || !tags.isEmpty() || !mods.isEmpty() || !tabs.isEmpty() || !keywords.isEmpty();
    }

    public String encode() {
        return "pr1|" + text(name) + '|' + text(search) + '|' + (includeSubfolders ? "1" : "0")
                + '|' + (dedupe ? "1" : "0") + '|' + values(tags) + '|' + values(mods)
                + '|' + values(tabs) + '|' + values(keywords);
    }

    public static PathRuleTemplate decode(String encoded) {
        if (encoded == null || encoded.length() > 8192) return null;
        String[] p = encoded.split("\\|", -1);
        if (p.length != 9 || !"pr1".equals(p[0])) return null;
        try {
            return new PathRuleTemplate(untext(p[1]), untext(p[2]), unvalues(p[5]), unvalues(p[6]),
                    unvalues(p[7]), unvalues(p[8]), "1".equals(p[3]), "1".equals(p[4]));
        } catch (IllegalArgumentException ex) { return null; }
    }

    private static Set<String> copy(Collection<String> source) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (source != null) for (String s : source) {
            String v = clean(s, 128);
            if (!v.isEmpty() && out.size() < 32) out.add(v);
        }
        return Set.copyOf(out);
    }
    private static String clean(String s, int max) {
        if (s == null) return "";
        String v = s.trim();
        return v.length() > max ? v.substring(0, max) : v;
    }
    private static String text(String s) { return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8)); }
    private static String untext(String s) { return new String(Base64.getUrlDecoder().decode(s), StandardCharsets.UTF_8); }
    private static String values(Collection<String> s) { return text(String.join("\n", s)); }
    private static List<String> unvalues(String s) {
        String raw = untext(s);
        List<String> out = new ArrayList<>();
        if (!raw.isEmpty()) for (String v : raw.split("\n")) out.add(v);
        return out;
    }
}
