package cc.sighs.informationera.net;

import cc.sighs.informationera.server.disk.GeneratorChunkPlan;
import cc.sighs.informationera.server.disk.GeneratorTerrainMap;
import cc.sighs.informationera.server.disk.StorageGeneratorPanel;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 面板状态中的地形段必须可往返，且保存响应可以不带地形。 */
class GeneratorPanelStateTest {

    @Test
    void terrainSectionRoundTrips() {
        int chunkX = -3;
        int chunkZ = 4;
        long key = GeneratorChunkPlan.chunkKey(chunkX, chunkZ);
        GeneratorTerrainMap.Result terrain = new GeneratorTerrainMap.Result(2,
                new int[]{0x112233, 0x445566, 0x778899, 0xAABBCC},
                Map.of(key, "ABCD"));
        StorageGeneratorPanel.Status status = status(terrain);
        GeneratorPanelState parsed = GeneratorPanelState.parse(GeneratorPanelState.encode(status));
        assertNotNull(parsed);
        assertNotNull(parsed.terrain());
        assertEquals(2, parsed.terrain().samplesPerChunk());
        assertEquals(0xAABBCC, parsed.terrain().colorAt(chunkX, chunkZ, 1, 1));
        assertEquals(-1, parsed.terrain().colorAt(chunkX + 1, chunkZ, 0, 0));
    }

    @Test
    void saveResponseCanOmitTerrain() {
        GeneratorPanelState parsed = GeneratorPanelState.parse(
                GeneratorPanelState.encode(status(null)));
        assertNotNull(parsed);
        assertNull(parsed.terrain());
        assertEquals(GeneratorChunkPlan.chunkKey(2, 0),
                parsed.selection().iterator().next());
    }

    private static StorageGeneratorPanel.Status status(GeneratorTerrainMap.Result terrain) {
        UUID generator = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        return new StorageGeneratorPanel.Status(generator, owner, "owner", "minecraft:overworld",
                new BlockPos(32, 64, 64), new BlockPos(32, 63, 64),
                "informationera.generator.anchor.unknown", true, "", 5,
                Set.of(GeneratorChunkPlan.chunkKey(2, 0)), true, 2, true, terrain);
    }
}
