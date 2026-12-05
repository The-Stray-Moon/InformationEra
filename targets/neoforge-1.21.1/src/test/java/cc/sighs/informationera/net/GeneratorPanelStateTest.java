package cc.sighs.informationera.net;

import cc.sighs.informationera.server.disk.GeneratorChunkPlan;
import cc.sighs.informationera.server.disk.GeneratorTerrainMap;
import cc.sighs.informationera.server.disk.StorageGeneratorPanel;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 面板状态中的压缩地形段必须可往返，且保存响应可以不带地形。 */
class GeneratorPanelStateTest {

    @Test
    void terrainSectionRoundTrips() {
        int chunkX = 2;
        int chunkZ = 22;
        int originX = -6;
        int originZ = 14;
        int samplesPerChunk = 2;
        int width = GeneratorChunkPlan.MAP_SIZE_CHUNKS * samplesPerChunk;
        int[] palette = {0x112233, 0x445566, 0x778899, 0xAABBCC};
        byte[] samples = new byte[width * width];
        int sampleX = (chunkX - originX) * samplesPerChunk + 1;
        int sampleZ = (chunkZ - originZ) * samplesPerChunk + 1;
        samples[sampleZ * width + sampleX] = 3;
        GeneratorTerrainMap.Result terrain = new GeneratorTerrainMap.Result(samplesPerChunk,
                originX, originZ, palette, samples);
        GeneratorPanelState parsed = GeneratorPanelState.parse(
                GeneratorPanelState.encode(status(terrain)));
        assertNotNull(parsed);
        assertNotNull(parsed.terrain());
        assertEquals(samplesPerChunk, parsed.terrain().samplesPerChunk());
        assertEquals(originX, parsed.terrain().originChunkX());
        assertEquals(originZ, parsed.terrain().originChunkZ());
        assertTrue(parsed.terrain().hasChunk(chunkX, chunkZ));
        assertEquals(0xAABBCC, parsed.terrain().colorAt(chunkX, chunkZ, 1, 1));
        assertEquals(-1, parsed.terrain().colorAt(chunkX, chunkZ, 0, 0));
        assertFalse(parsed.terrain().hasChunk(chunkX + 1, chunkZ));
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

    @Test
    void malformedTerrainIsIgnoredInsteadOfCorruptingState() {
        GeneratorPanelState parsed = GeneratorPanelState.parse(
                GeneratorPanelState.encode(status(null))
                        + "@terrain\n2\n-6\n14\nzzzzzz\nnot-base64\n");
        assertNotNull(parsed);
        assertNull(parsed.terrain());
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
