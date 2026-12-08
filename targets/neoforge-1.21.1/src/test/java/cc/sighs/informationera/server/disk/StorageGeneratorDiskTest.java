package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskId;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 世界方块磁盘的稳定身份、控制器唯一性与索引持久化。 */
class StorageGeneratorDiskTest {

    private static final UUID GENERATOR_A = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID GENERATOR_B = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa");
    private static final UUID OWNER = UUID.fromString("bbbbbbbb-cccc-dddd-eeee-ffffffffffff");
    private static final String DIMENSION = "minecraft:overworld";
    private static final BlockPos CONTROLLER = new BlockPos(10, 64, -4);
    private static final BlockPos GENERATOR_POS = CONTROLLER.above();

    @Test
    void diskIdIsStableAndRoundTrips() {
        DiskId id = StorageGeneratorDisks.diskId(GENERATOR_A);
        assertEquals("informationera:storage_generator/" + GENERATOR_A, id.canonical());
        assertEquals(id.canonical(), id.wire());
        assertFalse(id.isCard());
        assertFalse(id.isBackpack());
        assertTrue(StorageGeneratorDisks.isGeneratorDisk(id));
        assertEquals(GENERATOR_A, StorageGeneratorDisks.generatorIdOf(id));
        assertEquals(id, DiskId.parse(id.canonical()));
        assertNotEquals(id, StorageGeneratorDisks.diskId(GENERATOR_B));
    }

    @Test
    void rejectsMalformedGeneratorDiskIds() {
        assertFalse(StorageGeneratorDisks.isGeneratorDisk(DiskId.CARD));
        assertNull(StorageGeneratorDisks.generatorIdOf(DiskId.of("informationera",
                "storage_generator/not-a-uuid")));
        assertNull(StorageGeneratorDisks.generatorIdOf(DiskId.of("informationera", "other/x")));
    }

    @Test
    void oneControllerAcceptsOnlyOneLiveGenerator() {
        StorageGeneratorIndex index = new StorageGeneratorIndex();
        StorageGeneratorIndex.Entry first = entry(GENERATOR_A, GENERATOR_POS);
        StorageGeneratorIndex.Entry second = entry(GENERATOR_B, GENERATOR_POS.offset(1, 0, 1));
        assertTrue(index.claim(first, entry -> true));
        assertFalse(index.claim(second, entry -> true));
        assertEquals(GENERATOR_A, index.findByController(DIMENSION, CONTROLLER).generatorId());
        assertNull(index.find(GENERATOR_B));
    }

    @Test
    void staleControllerRecordCanBeReplaced() {
        StorageGeneratorIndex index = new StorageGeneratorIndex();
        assertTrue(index.claim(entry(GENERATOR_A, GENERATOR_POS), entry -> true));
        StorageGeneratorIndex.Entry replacement = entry(GENERATOR_B, GENERATOR_POS);
        assertTrue(index.claim(replacement, entry -> false));
        assertNull(index.find(GENERATOR_A));
        assertEquals(GENERATOR_B, index.findByController(DIMENSION, CONTROLLER).generatorId());
        assertEquals(1, index.entries().size());
    }

    @Test
    void duplicateGeneratorPositionIsRejected() {
        StorageGeneratorIndex index = new StorageGeneratorIndex();
        assertTrue(index.claim(entry(GENERATOR_A, GENERATOR_POS), entry -> true));
        StorageGeneratorIndex.Entry otherController = new StorageGeneratorIndex.Entry(
                GENERATOR_B, OWNER, DIMENSION, GENERATOR_POS, CONTROLLER.offset(0, 0, 8));
        assertFalse(index.claim(otherController, entry -> true));
    }

    @Test
    void indexSurvivesNbtRoundTripWithOwner() {
        StorageGeneratorIndex index = new StorageGeneratorIndex();
        assertTrue(index.claim(entry(GENERATOR_A, GENERATOR_POS), entry -> true));
        CompoundTag saved = index.writeTag();
        StorageGeneratorIndex loaded = StorageGeneratorIndex.read(saved);
        StorageGeneratorIndex.Entry entry = loaded.find(GENERATOR_A);
        assertEquals(OWNER, entry.owner());
        assertEquals(CONTROLLER, entry.controllerPos());
        assertEquals(GENERATOR_POS, entry.pos());
        assertEquals(DIMENSION, entry.dimension());
    }

    @Test
    void storageNetworkFailsClosedWhenAnyPositionIsNotLoaded() {
        Set<BlockPos> positions = Set.of(CONTROLLER, GENERATOR_POS);
        assertTrue(ControllerNetworkAccess.allStoragePositionsLoaded(positions, pos -> true));
        assertFalse(ControllerNetworkAccess.allStoragePositionsLoaded(positions,
                pos -> !pos.equals(GENERATOR_POS)));
        assertFalse(ControllerNetworkAccess.allStoragePositionsLoaded(Set.of(), pos -> true));
        assertFalse(ControllerNetworkAccess.allStoragePositionsLoaded(null, pos -> true));
    }

    @Test
    void firstCompleteScanNeedsRebuildAndIncompleteScanFailsClosed() {
        GeneratorTopology.Scan complete = scan(Set.of(1L, 2L), Set.of(3L), true);
        GeneratorTopology.Scan incomplete = scan(Set.of(1L, 2L), Set.of(3L), false);
        assertEquals(GeneratorTopology.Verdict.REBUILD,
                GeneratorTopology.evaluate(complete, null));
        assertEquals(GeneratorTopology.Verdict.INCOMPLETE,
                GeneratorTopology.evaluate(incomplete, null));
        assertEquals(GeneratorTopology.Verdict.INCOMPLETE,
                GeneratorTopology.evaluate(null, null));
    }

    @Test
    void matchingBaselineProvesEvenWhenChunksBoundaryIsNoLongerVisible() {
        GeneratorTopology.Scan complete = scan(Set.of(1L, 2L), Set.of(3L), true);
        GeneratorTopology.Baseline baseline = GeneratorTopology.Baseline.of(complete);
        assertEquals(GeneratorTopology.Verdict.PROVEN,
                GeneratorTopology.evaluate(scan(Set.of(1L, 2L), Set.of(3L), false), baseline));
    }

    @Test
    void changedTopologyRequiresCompleteBoundaryBeforeRebuild() {
        GeneratorTopology.Baseline baseline = GeneratorTopology.Baseline.of(
                scan(Set.of(1L, 2L), Set.of(3L), true));
        assertEquals(GeneratorTopology.Verdict.INCOMPLETE,
                GeneratorTopology.evaluate(scan(Set.of(1L), Set.of(), false), baseline));
        assertEquals(GeneratorTopology.Verdict.REBUILD,
                GeneratorTopology.evaluate(scan(Set.of(1L), Set.of(), true), baseline));
    }

    @Test
    void overlappingMemberOrNodeSetsAreDetected() {
        GeneratorTopology.Scan first = scan(Set.of(1L, 2L), Set.of(10L, 11L), true);
        GeneratorTopology.Scan sharedInventory = scan(Set.of(1L, 7L), Set.of(11L), true);
        GeneratorTopology.Scan separate = scan(Set.of(8L, 9L), Set.of(12L), true);
        assertTrue(GeneratorTopology.intersects(first.all(), sharedInventory.all()));
        assertFalse(GeneratorTopology.intersects(first.all(), separate.all()));
        assertFalse(GeneratorTopology.intersects(first.all(), Set.of()));
    }

    @Test
    void baselineSurvivesNbtRoundTripAndIsClearedOnRelease() {
        StorageGeneratorIndex index = new StorageGeneratorIndex();
        assertTrue(index.claim(entry(GENERATOR_A, GENERATOR_POS), entry -> true));
        index.setBaseline(GENERATOR_A, GeneratorTopology.Baseline.of(
                scan(Set.of(1L, 2L), Set.of(3L), true)));

        StorageGeneratorIndex loaded = StorageGeneratorIndex.read(index.writeTag());
        GeneratorTopology.Baseline baseline = loaded.baseline(GENERATOR_A);
        assertEquals(Set.of(1L, 2L), baseline.nodes());
        assertEquals(Set.of(3L), baseline.inventories());
        assertTrue(loaded.anchorCoveredByOther(DIMENSION, BlockPos.of(2L), GENERATOR_B));

        assertTrue(loaded.release(GENERATOR_A));
        assertNull(loaded.baseline(GENERATOR_A));
        assertFalse(loaded.anchorCoveredByOther(DIMENSION, BlockPos.of(2L), GENERATOR_B));
    }

    @Test
    void chunkSelectionAndRevisionSurviveNbtRoundTrip() {
        StorageGeneratorIndex index = new StorageGeneratorIndex();
        assertTrue(index.claim(entry(GENERATOR_A, GENERATOR_POS), entry -> true));
        Set<Long> selection = Set.of(GeneratorChunkPlan.chunkKey(1, 0),
                GeneratorChunkPlan.chunkKey(2, 0));
        assertTrue(index.setChunkState(GENERATOR_A, 4, selection));
        assertEquals(4, index.chunkRevision(GENERATOR_A));
        assertEquals(selection, index.chunkSelection(GENERATOR_A));

        StorageGeneratorIndex loaded = StorageGeneratorIndex.read(index.writeTag());
        assertEquals(4, loaded.chunkRevision(GENERATOR_A));
        assertEquals(selection, loaded.chunkSelection(GENERATOR_A));
        assertEquals(Set.of(), loaded.chunkSelection(GENERATOR_B));
        assertEquals(0, loaded.chunkRevision(GENERATOR_B));

        assertTrue(loaded.release(GENERATOR_A));
        assertEquals(Set.of(), loaded.chunkSelection(GENERATOR_A));
        assertEquals(0, loaded.chunkRevision(GENERATOR_A));
    }

    @Test
    void chunkStateRequiresAKnownGenerator() {
        StorageGeneratorIndex index = new StorageGeneratorIndex();
        assertFalse(index.setChunkState(GENERATOR_A, 1, Set.of()));
        assertEquals(0, index.chunkRevision(GENERATOR_A));
        assertEquals(Set.of(), index.chunkSelection(GENERATOR_A));
    }

    @Test
    void generatorOrderIsStableForDuplicateNetworkResolution() {
        StorageGeneratorIndex index = new StorageGeneratorIndex();
        assertTrue(index.claim(entry(GENERATOR_A, GENERATOR_POS), entry -> true));
        assertTrue(index.claim(new StorageGeneratorIndex.Entry(GENERATOR_B, OWNER, DIMENSION,
                GENERATOR_POS.offset(0, 0, 6), CONTROLLER.offset(0, 0, 6)), entry -> true));
        assertTrue(index.isEarlier(GENERATOR_A, GENERATOR_B));
        assertFalse(index.isEarlier(GENERATOR_B, GENERATOR_A));
        assertFalse(index.isEarlier(GENERATOR_A, GENERATOR_A));
    }

    @Test
    void generatorNameMigrationOnlyReplacesLegacyDefault() {
        assertEquals("ME Controller", StorageGeneratorDisks.migrateGeneratorName(
                "Quantum Coherence Generator", "ME Controller", "Quantum Coherence Generator"));
        assertEquals("My Custom Disk", StorageGeneratorDisks.migrateGeneratorName(
                "My Custom Disk", "ME Controller", "Quantum Coherence Generator"));
        assertEquals("ME Controller", StorageGeneratorDisks.migrateGeneratorName(
                null, "ME Controller", "Quantum Coherence Generator"));
        assertEquals("ME Controller", StorageGeneratorDisks.migrateGeneratorName(
                "  ", "ME Controller", "Quantum Coherence Generator"));
        assertEquals("Quantum Coherence Generator",
                StorageGeneratorDisks.migrateGeneratorName(
                        "Quantum Coherence Generator", "ME Controller", null));
        assertEquals("Same", StorageGeneratorDisks.migrateGeneratorName(
                "Same", "Same", "Quantum Coherence Generator"));
        assertEquals("Custom", StorageGeneratorDisks.migrateGeneratorName(
                "Custom", "", "Quantum Coherence Generator"));
        assertEquals("Custom", StorageGeneratorDisks.migrateGeneratorName(
                "Custom", "  ", "Quantum Coherence Generator"));
    }

    private static GeneratorTopology.Scan scan(Set<Long> nodes, Set<Long> inventories,
                                               boolean boundaryComplete) {
        return new GeneratorTopology.Scan(nodes, inventories, boundaryComplete);
    }

    private static StorageGeneratorIndex.Entry entry(UUID generatorId, BlockPos pos) {
        return new StorageGeneratorIndex.Entry(generatorId, OWNER, DIMENSION, pos, CONTROLLER);
    }
}
