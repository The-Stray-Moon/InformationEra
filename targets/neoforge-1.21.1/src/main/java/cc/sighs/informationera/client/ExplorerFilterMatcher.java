package cc.sighs.informationera.client;

import java.util.Set;

/**
 * 筛选条件对单个条目的判定，资源管理器内容区与规则编辑器命中预览共用。
 *
 * <p>四类条件语义见 {@link ExplorerFilterSelection}：同类取并集、不同类取交集；
 * 关键词按物品真实本地化名称判定，与关键词候选使用同一份名称。
 */
final class ExplorerFilterMatcher {

    private ExplorerFilterMatcher() {
    }

    static boolean matches(ExplorerFilterSelection selection, VirtualFileSystem.Entry entry) {
        if (selection == null || entry == null) {
            return false;
        }
        ExplorerFilterCatalog.Facts facts = ExplorerFilterCatalog.facts(entry);
        if (!selection.matches(facts.modId, facts.tags, facts.tabs)) {
            return false;
        }
        Set<String> keywords = selection.values(ExplorerFilterSelection.Kind.KEYWORD);
        if (keywords.isEmpty()) {
            return true;
        }
        String name = ExplorerKeywordIndex.localizedName(entry.itemId);
        return ExplorerKeywordIndex.matchesAny(keywords, name);
    }

    /** 带通配符的搜索匹配，与资源管理器搜索框一致；空查询视为匹配。 */
    static boolean matchesSearch(String text, String query) {
        return query == null || query.isBlank() || ExplorerSearch.matches(text, query.trim());
    }
}
