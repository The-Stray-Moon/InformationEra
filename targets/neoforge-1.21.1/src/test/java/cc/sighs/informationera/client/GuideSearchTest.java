package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 使用手册搜索的纯逻辑测试：中文/英文、子序列、标题优先、摘要与稳定排序。 */
public class GuideSearchTest {

    private static GuidePage page(String title, String text) {
        return new GuidePage("00", title, "", text);
    }

    @Test
    public void emptyOrBlankQueryReturnsNoResults() {
        List<GuidePage> pages = List.of(page("手册", "物品库存组织成磁盘"));
        assertTrue(GuideSearch.search(pages, "", 10).isEmpty());
        assertTrue(GuideSearch.search(pages, "   ", 10).isEmpty());
        assertTrue(GuideSearch.search(pages, null, 10).isEmpty());
        assertTrue(GuideSearch.search(List.of(), "磁盘", 10).isEmpty());
        assertTrue(GuideSearch.search(pages, "磁盘", 0).isEmpty());
    }

    @Test
    public void chineseSubstringMatchesBody() {
        List<GuidePage> pages = List.of(
                page("手册与版本", "本模组把物品库存组织成可以浏览的磁盘。"),
                page("故障排查", "检查网络供电与权限。"));
        List<GuideSearch.Result> results = GuideSearch.search(pages, "库存组织", 10);
        assertEquals(1, results.size());
        assertEquals(0, results.get(0).pageIndex());
        assertTrue(results.get(0).snippet().contains("库存组织"));
    }

    @Test
    public void englishMatchingIgnoresCase() {
        List<GuidePage> pages = List.of(
                page("AE2 网络终端", "ME Controller and wireless terminal."));
        assertEquals(1, GuideSearch.search(pages, "me controller", 10).size());
        assertEquals(1, GuideSearch.search(pages, "AE2", 10).size());
        assertEquals(1, GuideSearch.search(pages, "WIRELESS", 10).size());
    }

    @Test
    public void orderedSubsequenceMatchesFuzzyQuery() {
        List<GuidePage> pages = List.of(page("量子坍缩反应炉", "提供物品与信息转换资格。"));
        List<GuideSearch.Result> results = GuideSearch.search(pages, "量子炉", 10);
        assertEquals(1, results.size());
        assertEquals(0, results.get(0).pageIndex());
        assertFalse(GuideSearch.containsSubsequence("abc", "cba"));
        assertTrue(GuideSearch.containsSubsequence("user guide", "userguide"));
    }

    @Test
    public void titleMatchRanksAboveBodyMatch() {
        List<GuidePage> pages = List.of(
                page("概览", "共享磁盘会提供受控视图。"),
                page("共享磁盘与访问权限", "设置玩家与团队规则。"));
        List<GuideSearch.Result> results = GuideSearch.search(pages, "共享磁盘", 10);
        assertEquals(2, results.size());
        assertEquals(1, results.get(0).pageIndex());
        assertEquals(0, results.get(1).pageIndex());
        assertTrue(results.get(0).score() > results.get(1).score());
    }

    @Test
    public void anyTitleMatchRanksAboveBodyMatches() {
        List<GuidePage> pages = List.of(
                page("概览", "正文连续提到量子炉。"),
                page("量子坍缩反应炉", "标题只是按顺序命中。"));
        List<GuideSearch.Result> results = GuideSearch.search(pages, "量子炉", 10);
        assertEquals(2, results.size());
        assertEquals(1, results.get(0).pageIndex());
        assertTrue(results.get(0).score() > results.get(1).score());
    }

    @Test
    public void equalScoresKeepPageOrderStable() {
        List<GuidePage> pages = List.of(
                page("甲", "自动整理会把物品移动到匹配磁盘。"),
                page("乙", "自动整理需要开启磁盘开关。"),
                page("丙", "路径规则保存在芯片中。"));
        List<GuideSearch.Result> results = GuideSearch.search(pages, "自动整理", 10);
        assertEquals(2, results.size());
        assertEquals(0, results.get(0).pageIndex());
        assertEquals(1, results.get(1).pageIndex());
    }

    @Test
    public void snippetIsShortAndKeepsContext() {
        String text = ("前缀内容 ".repeat(30)) + "自动归类会把物品移动到匹配磁盘。" + ("后缀内容 ".repeat(30));
        GuideSearch.Result result = GuideSearch.search(List.of(page("自动归类", text)),
                "自动归类", 10).get(0);
        assertTrue(result.snippet().contains("自动归类"));
        assertTrue(result.snippet().length() <= 200, result.snippet());
        assertTrue(result.snippet().startsWith("…"));
        assertTrue(result.snippet().endsWith("…"));
    }

    @Test
    public void snippetPreservesOriginalCasing() {
        GuideSearch.Result result = GuideSearch.search(
                List.of(page("网络", "AE2 ME Controller 需要网络供电。")), "controller", 10).get(0);
        assertTrue(result.snippet().contains("Controller"));
    }

    @Test
    public void limitCapsResultCount() {
        List<GuidePage> pages = List.of(
                page("一", "共享磁盘"), page("二", "共享磁盘"),
                page("三", "共享磁盘"), page("四", "共享磁盘"));
        assertEquals(2, GuideSearch.search(pages, "共享磁盘", 2).size());
        assertEquals(4, GuideSearch.search(pages, "共享磁盘", 100).size());
    }

    @Test
    public void htmlToTextStripsMarkupScriptsAndEntities() {
        String html = "<article data-guide-title=\"A &amp; B\">"
                + "<h1>标题</h1><p>甲 &amp; 乙</p><pre><code>x &lt; y</code></pre>"
                + "<ul><li>项目</li></ul><script>bad()</script><style>.x{color:red}</style></article>";
        String text = GuideSearch.htmlToText(html);
        assertTrue(text.contains("甲 & 乙"));
        assertTrue(text.contains("x < y"));
        assertTrue(text.contains("项目"));
        assertFalse(text.contains("bad()"));
        assertFalse(text.contains("<p>"));
        assertEquals("A & B", GuideSearch.extractTitle(html));
    }

    @Test
    public void extractTitleFallsBackToFirstHeading() {
        String html = "<h1>标题 &amp; 说明</h1><p>正文</p>";
        assertEquals("标题 & 说明", GuideSearch.extractTitle(html));
        assertEquals("", GuideSearch.extractTitle(""));
    }

    @Test
    public void escapeHtmlCoversDynamicText() {
        assertEquals("&lt;b&gt; &amp; &quot;x&quot; &#39;y&#39;",
                GuideSearch.escapeHtml("<b> & \"x\" 'y'"));
    }
}
