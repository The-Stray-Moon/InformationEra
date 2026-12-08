package cc.sighs.informationera.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** GuideTopic 必须映射到双语真实页和小节，菜单/标题栏语言键也必须成对存在。 */
public class GuideTopicTest {

    private static final List<String> LANGUAGES = List.of(
            GuideCatalog.LANGUAGE_ZH_CN, GuideCatalog.LANGUAGE_EN_US);

    @Test
    public void everyTopicHasARealPageAndSectionInBothLanguages() throws Exception {
        for (GuideTopic topic : GuideTopic.values()) {
            for (String language : LANGUAGES) {
                GuideCatalog.Entry page = GuideCatalog.entries(language).stream()
                        .filter(entry -> entry.id().equals(topic.pageId()))
                        .findFirst()
                        .orElse(null);
                assertNotNull(page, topic + " has no page in " + language);
                String html = readResource("assets/apricityui/apricity/" + page.resource());
                assertNotNull(html, page.resource());
                if (topic.sectionId() != null) {
                    String marker = "data-guide-section=\"" + topic.sectionId() + "\"";
                    assertTrue(html.contains(marker),
                            topic + " section missing in " + page.resource());
                    assertEquals(1, count(html, marker), topic + " section duplicated");
                }
            }
        }
    }

    @Test
    public void tokensRoundTripAndUnknownValuesAreRejected() {
        for (GuideTopic topic : GuideTopic.values()) {
            assertEquals(topic, GuideTopic.byToken(topic.token()));
            assertEquals(topic, GuideTopic.byToken(" " + topic.token().toUpperCase() + " "));
        }
        assertNull(GuideTopic.byToken(null));
        assertNull(GuideTopic.byToken(""));
        assertNull(GuideTopic.byToken("99"));
        assertNull(GuideTopic.byToken("08:not-a-section"));
    }

    @Test
    public void everyHelpLabelExistsInBothLanguages() throws Exception {
        JsonObject zh = lang("zh_cn");
        JsonObject en = lang("en_us");
        for (GuideTopic topic : GuideTopic.values()) {
            String key = topic.labelKey();
            assertTrue(zh.has(key), "missing zh key " + key);
            assertTrue(en.has(key), "missing en key " + key);
            assertFalse(zh.get(key).getAsString().isBlank(), key);
            assertFalse(en.get(key).getAsString().isBlank(), key);
        }
    }

    @Test
    public void staticHelpButtonsUseKnownTopicsAndLabelKeys() throws Exception {
        String diskSettings = readResource("assets/apricityui/apricity/screens/disk-settings.html");
        assertNotNull(diskSettings);
        assertTrue(diskSettings.contains("data-guide-topic=\"14:disk-settings\""));
        assertTrue(diskSettings.contains("data-guide-label-key=\"informationera.guide.help.disk_settings\""));
        assertTrue(diskSettings.contains("data-guide-topic=\"05:zero-stock\""));

        String pathRules = readResource("assets/apricityui/apricity/screens/path-rules.html");
        assertNotNull(pathRules);
        assertTrue(pathRules.contains("data-guide-topic=\"09\""));

        String settings = readResource("assets/apricityui/apricity/screens/settings.html");
        assertNotNull(settings);
        assertTrue(settings.contains("data-guide-topic=\"14\""));
        assertTrue(settings.contains("data-guide-label-key=\"informationera.guide.help.settings\""));

        String start = readResource("assets/apricityui/apricity/screens/start-menu.html");
        assertNotNull(start);
        assertTrue(start.contains("data-guide-topic=\"03:start-menu\""));

        String share = readResource("assets/apricityui/apricity/screens/share.html");
        assertNotNull(share);
        assertTrue(share.contains("data-guide-topic=\"13\""));
        assertTrue(share.contains("data-guide-label-key=\"informationera.guide.help.sharing\""));
    }

    private static JsonObject lang(String language) throws Exception {
        String json = readResource("assets/informationera/lang/" + language + ".json");
        assertNotNull(json, language);
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static int count(String text, String needle) {
        int count = 0;
        int at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            count++;
            at += needle.length();
        }
        return count;
    }

    private static String readResource(String classpath) throws Exception {
        try (InputStream stream = GuideTopicTest.class.getClassLoader().getResourceAsStream(classpath)) {
            return stream == null ? null : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
