package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 手册目录必须有 17 页，且每一页的静态 HTML 都随主资源集打包。 */
public class GuideCatalogTest {

    @Test
    public void catalogHasSeventeenOrderedUniquePages() {
        List<GuideCatalog.Entry> entries = GuideCatalog.entries();
        assertEquals(17, entries.size());
        Set<String> resources = new HashSet<>();
        for (int index = 0; index < entries.size(); index++) {
            GuideCatalog.Entry entry = entries.get(index);
            assertEquals(String.format("%02d", index + 1), entry.id());
            assertTrue(entry.resource().startsWith("guide/zh_cn/"), entry.resource());
            assertTrue(entry.resource().endsWith(".html"), entry.resource());
            assertTrue(resources.add(entry.resource()), "duplicate " + entry.resource());
        }
    }

    @Test
    public void everyGuidePageIsPackagedAndHasATitle() throws Exception {
        ClassLoader loader = GuideCatalogTest.class.getClassLoader();
        for (GuideCatalog.Entry entry : GuideCatalog.entries()) {
            String classpath = "assets/apricityui/apricity/" + entry.resource();
            try (InputStream stream = loader.getResourceAsStream(classpath)) {
                assertNotNull(stream, "missing resource " + classpath);
                String html = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                String title = GuideSearch.extractTitle(html);
                assertFalse(title.isBlank(), "blank title in " + classpath);
                assertTrue(title.startsWith(entry.id()), title);
                assertFalse(html.contains("<script"), classpath);
                assertFalse(GuideSearch.htmlToText(html).isBlank(), classpath);
            }
        }
    }

    @Test
    public void guideTemplateAndStylesheetArePackaged() throws Exception {
        ClassLoader loader = GuideCatalogTest.class.getClassLoader();
        for (String path : List.of("screens/guide.html", "styles/guide.css")) {
            String classpath = "assets/apricityui/apricity/" + path;
            try (InputStream stream = loader.getResourceAsStream(classpath)) {
                assertNotNull(stream, "missing resource " + classpath);
            }
        }
    }
}
