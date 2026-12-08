package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 手册目录必须有中英文各 17 页，且每一页的静态 HTML 都随主资源集打包。 */
public class GuideCatalogTest {

    private static final List<String> LANGUAGES = List.of(
            GuideCatalog.LANGUAGE_ZH_CN, GuideCatalog.LANGUAGE_EN_US);

    @Test
    public void catalogHasSeventeenOrderedUniquePagesPerLanguage() {
        for (String language : LANGUAGES) {
            List<GuideCatalog.Entry> entries = GuideCatalog.entries(language);
            assertEquals(17, entries.size(), language);
            Set<String> resources = new HashSet<>();
            for (int index = 0; index < entries.size(); index++) {
                GuideCatalog.Entry entry = entries.get(index);
                assertEquals(String.format("%02d", index + 1), entry.id(), language);
                assertEquals(language, entry.language(), language);
                assertTrue(entry.resource().startsWith("guide/" + language + "/"), entry.resource());
                assertTrue(entry.resource().endsWith(".html"), entry.resource());
                assertTrue(resources.add(entry.resource()), "duplicate " + entry.resource());
            }
        }
    }

    @Test
    public void pageFileNamesCorrespondAcrossLanguages() {
        List<GuideCatalog.Entry> chinese = GuideCatalog.entries(GuideCatalog.LANGUAGE_ZH_CN);
        List<GuideCatalog.Entry> english = GuideCatalog.entries(GuideCatalog.LANGUAGE_EN_US);
        assertEquals(chinese.size(), english.size());
        for (int index = 0; index < chinese.size(); index++) {
            GuideCatalog.Entry zh = chinese.get(index);
            GuideCatalog.Entry en = english.get(index);
            assertEquals(zh.id(), en.id());
            assertEquals(fileName(zh.resource()), fileName(en.resource()));
        }
    }

    @Test
    public void languageSelectionHasExplicitEnglishFallback() {
        assertEquals(GuideCatalog.LANGUAGE_ZH_CN, GuideCatalog.resolveLanguage("zh_cn"));
        assertEquals(GuideCatalog.LANGUAGE_ZH_CN, GuideCatalog.resolveLanguage(" ZH_CN "));
        assertEquals(GuideCatalog.LANGUAGE_EN_US, GuideCatalog.resolveLanguage("en_us"));
        assertEquals(GuideCatalog.LANGUAGE_EN_US, GuideCatalog.resolveLanguage("en_gb"));
        assertEquals(GuideCatalog.LANGUAGE_EN_US, GuideCatalog.resolveLanguage("fr_fr"));
        assertEquals(GuideCatalog.LANGUAGE_EN_US, GuideCatalog.resolveLanguage("zh_tw"));
        assertEquals(GuideCatalog.LANGUAGE_EN_US, GuideCatalog.resolveLanguage(""));
        assertEquals(GuideCatalog.LANGUAGE_EN_US, GuideCatalog.resolveLanguage(null));
        assertEquals(GuideCatalog.entries("en_us"), GuideCatalog.entries("fr_fr"));
        assertEquals(GuideCatalog.entries("en_us"), GuideCatalog.entries(null));
    }

    @Test
    public void everyGuidePageIsPackagedAndHasATitle() throws Exception {
        for (String language : LANGUAGES) {
            for (GuideCatalog.Entry entry : GuideCatalog.entries(language)) {
                String classpath = "assets/apricityui/apricity/" + entry.resource();
                String html = readResource(classpath);
                assertNotNull(html, "missing resource " + classpath);
                String title = GuideSearch.extractTitle(html);
                assertFalse(title.isBlank(), "blank title in " + classpath);
                assertTrue(title.startsWith(entry.id()), title);
                assertFalse(html.toLowerCase(Locale.ROOT).contains("<script"),
                        "guide pages must stay script-free: " + classpath);
                String text = GuideSearch.htmlToText(html);
                assertFalse(text.isBlank(), classpath);
                if (GuideCatalog.LANGUAGE_EN_US.equals(language)) {
                    assertFalse(containsHan(html), "English page contains Chinese text: " + classpath);
                } else {
                    assertTrue(containsHan(text), "Chinese page has no Chinese text: " + classpath);
                }
            }
        }
    }

    @Test
    public void englishGuideSupportsExactAndFuzzySearch() throws Exception {
        List<GuidePage> pages = loadPages(GuideCatalog.LANGUAGE_EN_US);

        List<GuideSearch.Result> wireless = GuideSearch.search(pages, "WIRELESS TERMINAL", 20);
        assertFalse(wireless.isEmpty());
        assertEquals(10, wireless.get(0).pageIndex(), "Wireless Terminals should rank first");
        assertTrue(wireless.get(0).title().contains("Storage Networks"));

        List<GuideSearch.Result> consecutive = GuideSearch.search(pages, "force-loaded region", 20);
        assertTrue(consecutive.stream().anyMatch(result -> result.pageIndex() == 9),
                "expected chunk-loading page in " + consecutive);

        List<GuideSearch.Result> fuzzy = GuideSearch.search(pages, "qntm chrnc gnrt", 20);
        assertFalse(fuzzy.isEmpty(), "ordered fuzzy query should match English text");
        assertEquals(9, fuzzy.get(0).pageIndex(), "Quantum Coherence Generator should rank first");
        assertTrue(fuzzy.get(0).score() > 700);
    }

    @Test
    public void chineseGuideStillSupportsSearch() throws Exception {
        List<GuidePage> pages = loadPages(GuideCatalog.LANGUAGE_ZH_CN);
        List<GuideSearch.Result> results = GuideSearch.search(pages, "量子坍缩反应炉", 20);
        assertFalse(results.isEmpty());
        assertTrue(results.stream().anyMatch(result -> result.pageIndex() == 3));
        assertTrue(results.stream().allMatch(result -> containsHan(result.title())));
        assertTrue(GuideSearch.search(pages, "qntm", 20).isEmpty(),
                "Chinese pages must not accidentally match English fuzzy queries");
    }

    @Test
    public void guideTemplateAndStylesheetArePackaged() throws Exception {
        for (String path : List.of("screens/guide.html", "styles/guide.css")) {
            String classpath = "assets/apricityui/apricity/" + path;
            assertNotNull(readResource(classpath), "missing resource " + classpath);
        }
    }

    private static List<GuidePage> loadPages(String language) throws Exception {
        List<GuidePage> pages = new ArrayList<>();
        for (GuideCatalog.Entry entry : GuideCatalog.entries(language)) {
            String classpath = "assets/apricityui/apricity/" + entry.resource();
            String html = readResource(classpath);
            assertNotNull(html, "missing resource " + classpath);
            String title = GuideSearch.extractTitle(html);
            String text = GuideSearch.htmlToText(GuideSearch.withoutFirstHeading(html));
            pages.add(new GuidePage(entry.id(), title, html, text));
        }
        return pages;
    }

    private static String readResource(String classpath) throws Exception {
        try (InputStream stream = GuideCatalogTest.class.getClassLoader().getResourceAsStream(classpath)) {
            return stream == null ? null : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String fileName(String resource) {
        return resource.substring(resource.lastIndexOf('/') + 1);
    }

    private static boolean containsHan(String value) {
        return value.codePoints().anyMatch(codePoint ->
                Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN);
    }
}
