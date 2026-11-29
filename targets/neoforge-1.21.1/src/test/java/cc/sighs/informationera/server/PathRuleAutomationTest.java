package cc.sighs.informationera.server;

import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleAutomationTest {

    @Test
    void onlyIncreasesCountAsArrivals() {
        ItemKey stone = new ItemKey("minecraft:stone", "");
        ItemKey dirt = new ItemKey("minecraft:dirt", "");
        Map<ItemKey, Long> previous = new LinkedHashMap<>();
        previous.put(stone, 10L);
        previous.put(dirt, 5L);
        Map<ItemKey, Long> current = new LinkedHashMap<>();
        current.put(stone, 13L);
        current.put(dirt, 2L);

        Map<ItemKey, Long> delta = PathRuleAutomation.positiveDelta(previous, current);

        assertEquals(1, delta.size());
        assertEquals(3L, delta.get(stone));
        assertFalse(delta.containsKey(dirt), "taking items out is not an arrival");
    }

    @Test
    void firstScanIsATotalBaseline() {
        ItemKey stone = new ItemKey("minecraft:stone", "");
        Map<ItemKey, Long> current = Map.of(stone, 64L);
        assertTrue(PathRuleAutomation.positiveDelta(null, current).isEmpty(),
                "without a baseline everything present is pre-existing");
    }

    @Test
    void searchFollowsExplorerWildcards() {
        String text = "minecraft:redstone redstone";
        assertTrue(PathRuleMatcher.searchMatches(text, "red"));
        assertTrue(PathRuleMatcher.searchMatches(text, "*red*"));
        assertFalse(PathRuleMatcher.searchMatches(text, "red*"), "wildcards anchor at the start like the explorer");
        assertTrue(PathRuleMatcher.searchMatches("minecraft:redstone", "minecraft:red?tone"));
        assertFalse(PathRuleMatcher.searchMatches(text, "stone_x"));
        assertFalse(PathRuleMatcher.searchMatches(text, "coal"));
    }

    @Test
    void englishKeywordsNeedWholeWordsButChineseStaySubstrings() {
        assertTrue(PathRuleMatcher.keywordMatches("minecraft:stone Stone", "Stone", "stone"));
        assertFalse(PathRuleMatcher.keywordMatches("minecraft:redstone Redstone", "Redstone", "stone"));
        assertTrue(PathRuleMatcher.keywordMatches("minecraft:stone 石头", "石头", "石"));
    }

    @Test
    void slotIncreaseOnlyCountsRealArrivals() {
        ItemKey stone = new ItemKey("minecraft:stone", "");
        ItemKey dirt = new ItemKey("minecraft:dirt", "");
        assertEquals(16L, PathRuleAutomation.increase(stone, 64, stone, 80));
        assertEquals(0L, PathRuleAutomation.increase(stone, 64, stone, 48),
                "taking items out of a slot is not an arrival");
        assertEquals(5L, PathRuleAutomation.increase(stone, 64, dirt, 5),
                "a slot that changed item type counts its whole content as new");
        assertEquals(0L, PathRuleAutomation.increase(null, 0, null, 0));
        assertEquals(1L, PathRuleAutomation.increase(null, 0, dirt, 1),
                "an empty slot gaining an item is an arrival");
    }

    @Test
    void highWaterBaselineIgnoresTransientDecreases() {
        ItemKey stone = new ItemKey("minecraft:stone", "");
        Map<ItemKey, Long> baseline = Map.of(stone, 64L);
        Map<ItemKey, Long> whileItemIsInAContainerSlot = Map.of();
        Map<ItemKey, Long> merged = PathRuleAutomation.highWater(baseline, whileItemIsInAContainerSlot);
        assertEquals(64L, merged.get(stone));
        assertTrue(PathRuleAutomation.positiveDelta(merged, Map.of(stone, 64L)).isEmpty(),
                "putting the same stack back must not look like an arrival");
        assertEquals(80L, PathRuleAutomation.highWater(merged, Map.of(stone, 80L)).get(stone));
    }

    @Test
    void diskSnapshotRollbackRemovesDepositedFilesAndInventory() {
        PlayerDisk disk = new PlayerDisk("Rollback Disk");
        ItemKey stone = new ItemKey("minecraft:stone", "");
        int childrenBefore = disk.childrenOf("r_root").size();
        PlayerDisk.Snapshot before = disk.snapshot();

        assertTrue(disk.deposit("r_root", stone, 5, "Stone").isOk());
        assertEquals(5L, disk.totalQuantity());
        assertEquals(childrenBefore + 1, disk.childrenOf("r_root").size());

        disk.restore(before);

        assertEquals(0L, disk.totalQuantity(), "rollback must undo the shared disk inventory");
        assertTrue(disk.files().isEmpty(), "rollback must undo newly created files");
        assertEquals(childrenBefore, disk.childrenOf("r_root").size(),
                "rollback must undo folder children");
    }
}
