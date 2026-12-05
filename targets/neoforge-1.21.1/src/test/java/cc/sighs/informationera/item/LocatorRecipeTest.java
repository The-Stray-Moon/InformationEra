package cc.sighs.informationera.item;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 新增物品与发生器配方的资源级约束。 */
public class LocatorRecipeTest {

    @Test
    public void anchorRecipeProducesRealItem() throws Exception {
        JsonObject recipe = recipe("locator_anchor");
        assertEquals("informationera:locator_anchor",
                recipe.getAsJsonObject("result").get("id").getAsString());
    }

    @Test
    public void generatorRecipeRequiresAnchorAndReactor() throws Exception {
        JsonObject recipe = recipe("storage_generator");
        assertEquals("informationera:storage_generator",
                recipe.getAsJsonObject("result").get("id").getAsString());
        String keys = recipe.getAsJsonObject("key").toString();
        assertTrue(keys.contains("informationera:locator_anchor"), keys);
        assertTrue(keys.contains("informationera:quantum_collapse_reactor"), keys);
    }

    private static JsonObject recipe(String name) throws Exception {
        String path = "/data/informationera/recipe/" + name + ".json";
        try (InputStream stream = LocatorRecipeTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            JsonElement parsed = JsonParser.parseReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8));
            return parsed.getAsJsonObject();
        }
    }
}
