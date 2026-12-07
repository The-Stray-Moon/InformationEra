package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Storage Drawers 拓扑扫描的纯逻辑：范围、边界、共享 discovered 与失败关闭。 */
class StorageDrawersNetworkAccessTest {

    private static final BlockPos ORIGIN = new BlockPos(0, 64, 0);

    @Test
    void connectedNetworkEnumeratesNodesAndDrawerPositions() {
        BlockPos drawer = ORIGIN.east(2);
        StorageDrawersNetworkAccess.Scan scan = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.NODE,
                drawer, StorageDrawersNetworkAccess.Probe.drawers(4)), 10);

        assertTrue(scan.complete());
        assertEquals(4, scan.drawerCount());
        assertEquals(Set.of(ORIGIN, ORIGIN.east(), drawer), scan.nodes());
        assertEquals(Set.of(drawer), scan.inventories());
    }

    @Test
    void unloadedPositionInsideRangeFailsClosed() {
        StorageDrawersNetworkAccess.Scan scan = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.UNLOADED), 10);

        assertFalse(scan.complete());
    }

    @Test
    void unloadedPositionBeyondControllerRangeIsIgnored() {
        StorageDrawersNetworkAccess.Scan scan = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.UNLOADED), 0);

        assertTrue(scan.complete());
        assertEquals(Set.of(ORIGIN), scan.nodes());
    }

    @Test
    void nonNetworkBlockStopsTraversal() {
        StorageDrawersNetworkAccess.Scan scan = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.NOT_NETWORK,
                ORIGIN.east(2), StorageDrawersNetworkAccess.Probe.drawers(2)), 10);

        assertTrue(scan.complete());
        assertEquals(0, scan.drawerCount());
        assertEquals(Set.of(ORIGIN), scan.nodes());
    }

    @Test
    void foreignControllerStopsTraversal() {
        StorageDrawersNetworkAccess.Scan scan = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.FOREIGN,
                ORIGIN.east(2), StorageDrawersNetworkAccess.Probe.drawers(2)), 10);

        assertTrue(scan.complete());
        assertEquals(0, scan.drawerCount());
        assertEquals(Set.of(ORIGIN), scan.nodes());
    }

    @Test
    void missingBlockEntityFailsClosed() {
        StorageDrawersNetworkAccess.Scan scan = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.MISSING_BLOCK_ENTITY), 10);

        assertFalse(scan.complete());
        assertTrue(scan.nodes().contains(ORIGIN.east()));
    }

    @Test
    void invalidDrawerGroupFailsClosed() {
        StorageDrawersNetworkAccess.Scan scan = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.INVALID_DRAWERS), 10);

        assertFalse(scan.complete());
    }

    @Test
    void secondRootDoesNotDoubleCountAlreadyProcessedDrawers() {
        BlockPos drawer = ORIGIN.east(2);
        StorageDrawersNetworkAccess.Scan scan = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.NODE,
                drawer, StorageDrawersNetworkAccess.Probe.drawers(3)), 10);
        assertEquals(3, scan.drawerCount());

        scan.populateRoot(ORIGIN, drawer, 10, true,
                pos -> probe(Map.of(drawer,
                        StorageDrawersNetworkAccess.Probe.drawers(3)), pos));

        assertTrue(scan.complete());
        assertEquals(3, scan.drawerCount());
        assertEquals(Set.of(drawer), scan.inventories());
    }

    @Test
    void drawerCountsFromMultipleGroupsAreSummed() {
        StorageDrawersNetworkAccess.Scan scan = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.drawers(4),
                ORIGIN.north(), StorageDrawersNetworkAccess.Probe.drawers(2),
                ORIGIN.west(), StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.south(), StorageDrawersNetworkAccess.Probe.NODE), 10);

        assertTrue(scan.complete());
        assertEquals(6, scan.drawerCount());
        assertEquals(Set.of(ORIGIN.east(), ORIGIN.north()), scan.inventories());
    }

    @Test
    void negativeDrawerCountFailsClosed() {
        StorageDrawersNetworkAccess.Scan scan = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), new StorageDrawersNetworkAccess.Probe(
                        StorageDrawersNetworkAccess.NodeKind.NODE, -1)), 10);

        assertFalse(scan.complete());
    }

    @Test
    void confirmedControllerIdsArePinned() {
        assertEquals("storagedrawers:controller",
                StorageDrawersNetworkAccess.CONTROLLER_ID.toString());
        assertEquals("storagedrawers:framed_controller",
                StorageDrawersNetworkAccess.FRAMED_CONTROLLER_ID.toString());
    }

    @Test
    void consistentRequiresCompleteNonEmptyMatchingNetwork() {
        StorageDrawersNetworkAccess.Scan complete = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.drawers(4)), 10);
        StorageDrawersNetworkAccess.Scan incomplete = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE,
                ORIGIN.east(), StorageDrawersNetworkAccess.Probe.UNLOADED), 10);
        StorageDrawersNetworkAccess.Scan empty = scan(Map.of(
                ORIGIN, StorageDrawersNetworkAccess.Probe.NODE), 10);

        assertTrue(StorageDrawersNetworkAccess.consistent(complete, 4, 5));
        assertFalse(StorageDrawersNetworkAccess.consistent(incomplete, 4, 5));
        assertFalse(StorageDrawersNetworkAccess.consistent(complete, 3, 5));
        assertFalse(StorageDrawersNetworkAccess.consistent(complete, 4, 6));
        assertFalse(StorageDrawersNetworkAccess.consistent(empty, 0, 1));
        assertFalse(StorageDrawersNetworkAccess.consistent(null, 0, 1));
    }

    private static StorageDrawersNetworkAccess.Scan scan(
            Map<BlockPos, StorageDrawersNetworkAccess.Probe> probes, int range) {
        StorageDrawersNetworkAccess.Scan scan = new StorageDrawersNetworkAccess.Scan();
        scan.populateRoot(ORIGIN, ORIGIN, range, true, pos -> probe(probes, pos));
        return scan;
    }

    private static StorageDrawersNetworkAccess.Probe probe(
            Map<BlockPos, StorageDrawersNetworkAccess.Probe> probes, BlockPos pos) {
        return probes.getOrDefault(pos, StorageDrawersNetworkAccess.Probe.NOT_NETWORK);
    }
}
