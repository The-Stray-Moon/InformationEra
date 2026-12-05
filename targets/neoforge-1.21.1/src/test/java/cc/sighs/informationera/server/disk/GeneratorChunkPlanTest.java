package cc.sighs.informationera.server.disk;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 发生器附加区块的连通性、范围、数量与请求判定。 */
class GeneratorChunkPlanTest {

    @Test
    void chunkKeysRoundTripNegativeCoordinates() {
        long key = GeneratorChunkPlan.chunkKey(-32768, 65535);
        assertEquals(-32768, GeneratorChunkPlan.chunkX(key));
        assertEquals(65535, GeneratorChunkPlan.chunkZ(key));
    }

    @Test
    void faceConnectedPathIsAccepted() {
        Set<Long> extras = keys(1, 0, 2, 0, 2, 1, 2, 2, 1, 2);
        GeneratorChunkPlan.Validation result = GeneratorChunkPlan.validate(0, 0, extras);
        assertTrue(result.ok());
        assertEquals(GeneratorChunkPlan.Reject.NONE, result.reason());
        assertTrue(GeneratorChunkPlan.connected(0, 0, extras));
    }

    @Test
    void chunksSeparatedByOneEmptyCellAreRejected() {
        Set<Long> extras = Set.of(GeneratorChunkPlan.chunkKey(2, 0));
        assertFalse(GeneratorChunkPlan.connected(0, 0, extras));
        assertEquals(GeneratorChunkPlan.Reject.DISCONNECTED,
                GeneratorChunkPlan.validate(0, 0, extras).reason());
    }

    @Test
    void diagonalChunkIsNotFaceConnected() {
        Set<Long> extras = Set.of(GeneratorChunkPlan.chunkKey(1, 1));
        assertFalse(GeneratorChunkPlan.connected(0, 0, extras));
        assertEquals(GeneratorChunkPlan.Reject.DISCONNECTED,
                GeneratorChunkPlan.validate(0, 0, extras).reason());
    }

    @Test
    void removingABridgeDisconnectsTheTail() {
        Set<Long> before = keys(1, 0, 2, 0, 2, 1);
        assertTrue(GeneratorChunkPlan.validate(0, 0, before).ok());
        Set<Long> after = keys(2, 0, 2, 1);
        assertFalse(GeneratorChunkPlan.connected(0, 0, after));
        assertEquals(GeneratorChunkPlan.Reject.DISCONNECTED,
                GeneratorChunkPlan.validate(0, 0, after).reason());
    }

    @Test
    void radiusIsExclusiveOutsideTheMap() {
        Set<Long> edge = Set.of(GeneratorChunkPlan.chunkKey(
                GeneratorChunkPlan.MAP_RADIUS_CHUNKS, 0));
        assertTrue(GeneratorChunkPlan.inRange(0, 0,
                GeneratorChunkPlan.MAP_RADIUS_CHUNKS, 0));
        // 单格边缘自身不连通，但半径校验先通过，连通性才是失败原因。
        assertEquals(GeneratorChunkPlan.Reject.DISCONNECTED,
                GeneratorChunkPlan.validate(0, 0, edge).reason());

        Set<Long> outside = Set.of(GeneratorChunkPlan.chunkKey(
                GeneratorChunkPlan.MAP_RADIUS_CHUNKS + 1, 0));
        assertEquals(GeneratorChunkPlan.Reject.OUT_OF_RANGE,
                GeneratorChunkPlan.validate(0, 0, outside).reason());
    }

    @Test
    void totalForcedChunksAreCapped() {
        Set<Long> twentyFour = block(0, 0, 5, 5);
        assertEquals(GeneratorChunkPlan.MAX_EXTRA_CHUNKS, twentyFour.size());
        assertTrue(GeneratorChunkPlan.validate(0, 0, twentyFour).ok());

        LinkedHashSet<Long> twentyFive = new LinkedHashSet<>(twentyFour);
        twentyFive.add(GeneratorChunkPlan.chunkKey(0, 0));
        assertEquals(GeneratorChunkPlan.MAX_FORCED_CHUNKS, twentyFive.size());
        assertEquals(GeneratorChunkPlan.Reject.TOO_MANY,
                GeneratorChunkPlan.validate(0, 0, twentyFive).reason());
    }

    @Test
    void baseChunkMustNotBeSubmittedAsExtra() {
        Set<Long> extras = Set.of(GeneratorChunkPlan.chunkKey(0, 0));
        assertEquals(GeneratorChunkPlan.Reject.BASE_SELECTED,
                GeneratorChunkPlan.validate(0, 0, extras).reason());
    }

    @Test
    void sanitizeDropsDuplicatesBaseAndOutOfRange() {
        List<Long> raw = new ArrayList<>();
        raw.add(GeneratorChunkPlan.chunkKey(1, 0));
        raw.add(GeneratorChunkPlan.chunkKey(1, 0));
        raw.add(GeneratorChunkPlan.chunkKey(0, 0));
        raw.add(GeneratorChunkPlan.chunkKey(99, 0));
        raw.add(null);
        Set<Long> sanitized = GeneratorChunkPlan.sanitize(0, 0, raw);
        assertEquals(Set.of(GeneratorChunkPlan.chunkKey(1, 0)), sanitized);
    }

    @Test
    void ticketDiffOnlyTouchesChangedChunks() {
        Set<Long> previous = keys(1, 0, 2, 0, 2, 1);
        Set<Long> next = keys(1, 0, 1, 1, 1, 2);
        GeneratorChunkPlan.Diff diff = GeneratorChunkPlan.diff(previous, next);
        assertEquals(keys(1, 1, 1, 2), diff.add());
        assertEquals(keys(2, 0, 2, 1), diff.remove());
    }

    @Test
    void decisionOrderRejectsBeforeWriting() {
        GeneratorChunkPlan.Validation good = GeneratorChunkPlan.Validation.accept();
        assertEquals(GeneratorChunkPlan.Decision.OWNER_DENIED,
                GeneratorChunkPlan.decide(false, false, 3, 2, good));
        assertEquals(GeneratorChunkPlan.Decision.RUNTIME_INVALID,
                GeneratorChunkPlan.decide(true, false, 3, 2, good));
        assertEquals(GeneratorChunkPlan.Decision.REVISION_MISMATCH,
                GeneratorChunkPlan.decide(true, true, 3, 2, good));
        assertEquals(GeneratorChunkPlan.Decision.PLAN_INVALID,
                GeneratorChunkPlan.decide(true, true, 3, 3,
                        GeneratorChunkPlan.validate(0, 0, Set.of(GeneratorChunkPlan.chunkKey(2, 0)))));
        assertEquals(GeneratorChunkPlan.Decision.APPLY,
                GeneratorChunkPlan.decide(true, true, 3, 3, good));
    }

    @Test
    void emptySelectionIsAlwaysConnectedAndAccepted() {
        assertTrue(GeneratorChunkPlan.connected(0, 0, Set.of()));
        assertTrue(GeneratorChunkPlan.validate(0, 0, Set.of()).ok());
    }

    private static Set<Long> keys(int... coordinates) {
        LinkedHashSet<Long> result = new LinkedHashSet<>();
        for (int i = 0; i < coordinates.length; i += 2) {
            result.add(GeneratorChunkPlan.chunkKey(coordinates[i], coordinates[i + 1]));
        }
        return result;
    }

    /** 以 (baseX, baseZ) 为左上角填充 width×height，且保留发生器区块。 */
    private static Set<Long> block(int baseX, int baseZ, int width, int height) {
        LinkedHashSet<Long> result = new LinkedHashSet<>();
        for (int x = baseX; x < baseX + width; x++) {
            for (int z = baseZ; z < baseZ + height; z++) {
                long key = GeneratorChunkPlan.chunkKey(x, z);
                if (key != GeneratorChunkPlan.chunkKey(baseX, baseZ)) {
                    result.add(key);
                }
            }
        }
        return result;
    }
}
