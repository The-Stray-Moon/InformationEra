package cc.sighs.informationera.disk;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 背包磁盘的布局同步：数量来自外部，整理元数据不能被扫描覆盖。 */
public class PlayerDiskSyncTest {

    private static final ItemKey APPLE = new ItemKey("minecraft:apple", "");
    private static final ItemKey IRON = new ItemKey("minecraft:iron_ingot", "");

    @Test
    public void newExternalKindsAppearAtRoot() {
        PlayerDisk disk = new PlayerDisk("Backpack");
        Map<ItemKey, Long> counts = new HashMap<>();
        counts.put(APPLE, 7L);
        Map<ItemKey, String> names = Map.of(APPLE, "苹果");

        assertTrue(disk.syncStock(counts, names, DiskFolder.ROOT_ID).isOk());
        assertEquals(7L, disk.quantityOf(APPLE));
        String fileId = disk.fileIdOf(APPLE);
        assertNotNull(fileId);
        assertTrue(disk.childrenOf(DiskFolder.ROOT_ID).contains(fileId));
        assertEquals("苹果", disk.file(fileId).name());
    }

    @Test
    public void rescanKeepsFolderAndCustomName() {
        PlayerDisk disk = new PlayerDisk("Backpack");
        assertTrue(disk.createFolder(DiskFolder.FOOD_ID, "Snacks").isOk());
        String snacks = disk.childrenOf(DiskFolder.FOOD_ID).get(0);
        Map<ItemKey, Long> before = Map.of(APPLE, 3L);
        disk.syncStock(before, Map.of(APPLE, "Apple"), DiskFolder.ROOT_ID);
        String fileId = disk.fileIdOf(APPLE);
        assertTrue(disk.transfer(java.util.List.of(fileId), snacks, false).isOk());
        assertTrue(disk.rename(fileId, "午餐苹果").isOk());

        // 外部数量变化：只更新数量，文件和名字留在玩家整理的位置。
        disk.syncStock(Map.of(APPLE, 9L), Map.of(APPLE, "ignored"), DiskFolder.ROOT_ID);
        assertEquals(9L, disk.quantityOf(APPLE));
        assertEquals("午餐苹果", disk.file(fileId).name());
        assertTrue(disk.childrenOf(snacks).contains(fileId));
        assertEquals(0, disk.childrenOf(DiskFolder.ROOT_ID).stream()
                .filter(id -> id.equals(fileId)).count());
    }

    @Test
    public void removedExternalKindsKeepMetadataAtZero() {
        PlayerDisk disk = new PlayerDisk("Backpack");
        disk.syncStock(Map.of(APPLE, 5L), Map.of(APPLE, "Apple"), DiskFolder.ROOT_ID);
        String fileId = disk.fileIdOf(APPLE);

        // 背包被外部清空：文件还在，数量是 0，不丢分类信息。
        disk.syncStock(Map.of(), null, DiskFolder.ROOT_ID);
        assertEquals(0L, disk.quantityOf(APPLE));
        assertTrue(disk.exists(fileId));
        assertEquals(0L, disk.quantityOf(IRON));

        // 物品再次出现：复用同一个文件及其位置/名字。
        disk.syncStock(Map.of(APPLE, 2L), Map.of(APPLE, "Other"), DiskFolder.ROOT_ID);
        assertEquals(2L, disk.quantityOf(APPLE));
        assertEquals(fileId, disk.fileIdOf(APPLE));
        assertEquals("Apple", disk.file(fileId).name());
    }

    @Test
    public void syncDoesNotDuplicateFilesForExistingKind() {
        PlayerDisk disk = new PlayerDisk("Backpack");
        disk.syncStock(Map.of(APPLE, 1L), Map.of(APPLE, "Apple"), DiskFolder.ROOT_ID);
        int files = disk.files().size();
        disk.syncStock(Map.of(APPLE, 1L), Map.of(APPLE, "Apple"), DiskFolder.ROOT_ID);
        assertEquals(files, disk.files().size());
        assertEquals(1, disk.aliasCount(APPLE));
    }

    @Test
    public void offModeCleansOnlyKindsDrainedByThisScan() {
        PlayerDisk disk = new PlayerDisk("Backpack");
        disk.syncStock(Map.of(APPLE, 5L, IRON, 3L),
                Map.of(APPLE, "Apple", IRON, "Iron"), DiskFolder.ROOT_ID);
        String apple = disk.fileIdOf(APPLE);
        assertTrue(disk.transfer(java.util.List.of(apple), DiskFolder.FOOD_ID, true).isOk());
        assertEquals(2, disk.aliasCount(APPLE));

        // 先让 IRON 成为“扫描前就是 0”的既有文件。
        disk.syncStock(Map.of(APPLE, 5L), Map.of(APPLE, "Apple"), DiskFolder.ROOT_ID);
        String iron = disk.fileIdOf(IRON);
        assertEquals(0L, disk.quantityOf(IRON));

        disk.syncStock(Map.of(), null, DiskFolder.ROOT_ID, true, Map.of());

        assertEquals(0L, disk.quantityOf(APPLE));
        assertEquals(0, disk.aliasCount(APPLE), "both drained aliases are removed when disabled");
        assertTrue(disk.exists(iron), "a file that was already zero before the scan must stay");
        assertEquals("Iron", disk.file(iron).name());
    }

    @Test
    public void offModeKeepsProtectedAliasesAtZero() {
        PlayerDisk disk = new PlayerDisk("Backpack");
        disk.syncStock(Map.of(APPLE, 5L), Map.of(APPLE, "Apple"), DiskFolder.ROOT_ID);
        String rootFile = disk.fileIdOf(APPLE);
        assertTrue(disk.transfer(java.util.List.of(rootFile), DiskFolder.FOOD_ID, true).isOk());
        String hidden = disk.aliasFileIds(APPLE).stream()
                .filter(id -> !id.equals(rootFile)).findFirst().orElseThrow();

        disk.syncStock(Map.of(), null, DiskFolder.ROOT_ID, true, Map.of(APPLE, java.util.Set.of(hidden)));

        assertEquals(0L, disk.quantityOf(APPLE));
        assertFalse(disk.exists(rootFile));
        assertTrue(disk.exists(hidden), "ACL-protected alias must never be cleaned by sync");
    }

    @Test
    public void invalidProtectionSetFailsClosedAndKeepsEveryAlias() {
        PlayerDisk disk = new PlayerDisk("Backpack");
        disk.syncStock(Map.of(APPLE, 5L), Map.of(APPLE, "Apple"), DiskFolder.ROOT_ID);
        String rootFile = disk.fileIdOf(APPLE);
        assertTrue(disk.transfer(java.util.List.of(rootFile), DiskFolder.FOOD_ID, true).isOk());

        disk.syncStock(Map.of(), null, DiskFolder.ROOT_ID, true,
                Map.of(APPLE, java.util.Set.of("d_missing")));

        assertEquals(0L, disk.quantityOf(APPLE));
        assertEquals(2, disk.aliasCount(APPLE), "unprovable ACL protection must keep all aliases");
    }

    @Test
    public void incompleteExternalReadMustNotClearInventoryOrAliases() {
        PlayerDisk disk = new PlayerDisk("Backpack");
        disk.syncStock(Map.of(APPLE, 5L), Map.of(APPLE, "Apple"), DiskFolder.ROOT_ID);
        String file = disk.fileIdOf(APPLE);
        String before = DiskCodec.encode(disk);

        assertFalse(disk.syncStock(null, null, DiskFolder.ROOT_ID, true, Map.of()).isOk());

        assertEquals(before, DiskCodec.encode(disk));
        assertEquals(5L, disk.quantityOf(APPLE));
        assertTrue(disk.exists(file));
    }

    @Test
    public void driveKeysSeparateCardAndBackpackWithoutChangingNodeIds() {
        assertEquals(DriveKey.CARD, DriveKey.driveIdOf(DiskFolder.ROOT_ID));
        assertEquals(DiskFolder.ROOT_ID, DriveKey.strip(DiskFolder.ROOT_ID));
        assertEquals(DiskFolder.ROOT_ID, DriveKey.key(DriveKey.CARD, DiskFolder.ROOT_ID));

        String drive = DriveKey.backpack(java.util.UUID.fromString(
                "123e4567-e89b-12d3-a456-426614174000"));
        String key = DriveKey.key(drive, "d_5");
        assertEquals(drive, DriveKey.driveIdOf(key));
        assertEquals("d_5", DriveKey.strip(key));
        assertEquals(DriveKey.rootKey(drive), DriveKey.key(drive, DiskFolder.ROOT_ID));
        assertTrue(DriveKey.isBackpackKey(key));
        assertEquals(drive, DriveKey.driveIdOf(drive));
        assertEquals("", DriveKey.strip(drive));
        assertEquals(DriveKey.CARD, DriveKey.driveIdOf("d_not_strictly_a_uuid"));
    }
}
