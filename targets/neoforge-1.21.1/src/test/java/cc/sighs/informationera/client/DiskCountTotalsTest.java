package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 物品提示合计：跨盘相加、同储存去重、饱和溢出。 */
class DiskCountTotalsTest {

    private static final ItemKey IRON = new ItemKey("minecraft:iron_ingot", "");

    @Test
    void sumsEveryVisibleDisk() {
        PlayerDisk first = diskWith(3L);
        PlayerDisk second = diskWith(9L);
        long total = DiskCountTotals.sum(List.of(
                new DiskCountTotals.Source("card", first),
                new DiskCountTotals.Source("bp:1", second)), IRON);
        assertEquals(12L, total);
    }

    @Test
    void countsTheSameStorageOnlyOnceEvenUnderDifferentIds() {
        PlayerDisk first = diskWith(3L);
        PlayerDisk duplicate = diskWith(9L);
        long total = DiskCountTotals.sum(List.of(
                new DiskCountTotals.Source("backpack:contents", first),
                new DiskCountTotals.Source("backpack:contents", duplicate)), IRON);
        assertEquals(3L, total);
    }

    @Test
    void differentStoragesAreNotDeduped() {
        long total = DiskCountTotals.sum(List.of(
                new DiskCountTotals.Source("card:a", diskWith(3L)),
                new DiskCountTotals.Source("card:b", diskWith(9L))), IRON);
        assertEquals(12L, total);
    }

    @Test
    void missingDisksAndItemsContributeNothing() {
        assertEquals(0L, DiskCountTotals.sum(null, IRON));
        assertEquals(0L, DiskCountTotals.sum(List.of(), IRON));
        assertEquals(0L, DiskCountTotals.sum(List.of(
                new DiskCountTotals.Source("card", null),
                new DiskCountTotals.Source("bp:1", new PlayerDisk("Empty"))), IRON));
        assertEquals(0L, DiskCountTotals.sum(List.of(
                new DiskCountTotals.Source("card", diskWith(5L))), null));
    }

    @Test
    void saturatesInsteadOfOverflowing() {
        assertEquals(Long.MAX_VALUE, DiskCountTotals.saturatingAdd(Long.MAX_VALUE - 2L, 5L));
        assertEquals(Long.MAX_VALUE, DiskCountTotals.saturatingAdd(Long.MAX_VALUE, Long.MAX_VALUE));
        assertEquals(7L, DiskCountTotals.saturatingAdd(3L, 4L));
        assertEquals(3L, DiskCountTotals.saturatingAdd(3L, 0L));
    }

    private static PlayerDisk diskWith(long amount) {
        PlayerDisk disk = new PlayerDisk("Test");
        disk.deposit(DiskFolder.ROOT_ID, IRON, amount, "Iron");
        return disk;
    }
}
