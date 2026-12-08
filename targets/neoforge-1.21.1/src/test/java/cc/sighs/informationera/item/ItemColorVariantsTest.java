package cc.sighs.informationera.item;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 颜色变体数量与物品模型 override 数量必须一致，避免换图集后代码与资源脱节。 */
public class ItemColorVariantsTest {

    @Test
    public void modelOverridesMatchVariantCounts() throws Exception {
        assertEquals(ItemColorVariants.STORAGE_CARD_COUNT - 1, overrideCount("storage_card"));
        assertEquals(ItemColorVariants.PATH_RULE_CHIP_COUNT - 1, overrideCount("path_rule_chip"));
    }

    @Test
    public void everyStorageCardVariantHasAnExplicitDistinctColor() {
        assertEquals(ItemColorVariants.STORAGE_CARD_COUNT,
                ItemColorVariants.storageCardColorCount());
        Set<String> keys = new HashSet<>();
        Set<Integer> colors = new HashSet<>();
        for (int variant = 0; variant < ItemColorVariants.STORAGE_CARD_COUNT; variant++) {
            ItemColorVariants.CardColor color = ItemColorVariants.storageCardColor(variant);
            assertNotNull(color);
            assertTrue(color.nameKey().startsWith("informationera.disk_settings.card_color."),
                    color.nameKey());
            assertTrue(keys.add(color.nameKey()), "duplicate color key: " + color.nameKey());
            assertTrue(colors.add(color.rgb()), "duplicate rgb for variant " + variant);
        }
        assertEquals(ItemColorVariants.STORAGE_CARD_COUNT, keys.size());
        // 越界/损坏变体按取模夹回，与 variantOf 的容错一致。
        assertEquals(ItemColorVariants.storageCardColor(0),
                ItemColorVariants.storageCardColor(ItemColorVariants.STORAGE_CARD_COUNT));
        assertEquals(ItemColorVariants.storageCardColor(1),
                ItemColorVariants.storageCardColor(-ItemColorVariants.STORAGE_CARD_COUNT + 1));
    }

    @Test
    public void colorNamesExistInBothLanguages() throws Exception {
        JsonObject en = lang("en_us");
        JsonObject zh = lang("zh_cn");
        for (int variant = 0; variant < ItemColorVariants.STORAGE_CARD_COUNT; variant++) {
            String key = ItemColorVariants.storageCardColor(variant).nameKey();
            assertTrue(en.has(key), "missing en_us key " + key);
            assertFalse(en.get(key).getAsString().isBlank(), "blank en_us key " + key);
            assertTrue(zh.has(key), "missing zh_cn key " + key);
            assertFalse(zh.get(key).getAsString().isBlank(), "blank zh_cn key " + key);
        }
    }

    private static int overrideCount(String item) throws Exception {
        String path = "/assets/informationera/models/item/" + item + ".json";
        try (InputStream stream = ItemColorVariantsTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            JsonObject model = JsonParser.parseReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            assertNotNull(model.getAsJsonArray("overrides"), path);
            return model.getAsJsonArray("overrides").size();
        }
    }

    private static JsonObject lang(String language) throws Exception {
        String path = "/assets/informationera/lang/" + language + ".json";
        try (InputStream stream = ItemColorVariantsTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return JsonParser.parseReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }
}
