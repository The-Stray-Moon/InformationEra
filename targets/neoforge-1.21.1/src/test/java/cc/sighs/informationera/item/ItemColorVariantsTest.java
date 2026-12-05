package cc.sighs.informationera.item;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** 颜色变体数量与物品模型 override 数量必须一致，避免换图集后代码与资源脱节。 */
public class ItemColorVariantsTest {

    @Test
    public void modelOverridesMatchVariantCounts() throws Exception {
        assertEquals(ItemColorVariants.STORAGE_CARD_COUNT - 1, overrideCount("storage_card"));
        assertEquals(ItemColorVariants.PATH_RULE_CHIP_COUNT - 1, overrideCount("path_rule_chip"));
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
}
