package cc.sighs.informationera.net;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 批量跨盘预检的服务端权威枚举：子树、相对路径、文件去重与回收站拒绝。 */
class CrossDriveBatchScanTest {

    private static final ItemKey STONE = new ItemKey("minecraft:stone", "");
    private static final ItemKey DIRT = new ItemKey("minecraft:dirt", "");

    @Test
    void folderScanIncludesDescendantFilesAndRelativePath() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        assertNotNull(disk.createFolder(DiskFolder.BLOCKS_ID, "Nested"));
        disk.deposit(DiskFolder.BLOCKS_ID, STONE, 7L, "Stone");
        String nested = null;
        for (DiskFolder folder : disk.allFolders()) {
            if ("Nested".equals(folder.name())) {
                nested = folder.id();
            }
        }
        assertNotNull(nested);
        disk.deposit(nested, DIRT, 2L, "Dirt");

        DiskRequestDispatcher.BatchSourceScan scan =
                DiskRequestDispatcher.scanBatchSource(disk, List.of(DiskFolder.BLOCKS_ID));

        assertNotNull(scan);
        assertEquals(2, scan.files().size());
        List<String> paths = scan.files().stream().map(file -> String.join("/", file.targetPath()))
                .sorted().toList();
        assertEquals(List.of("Blocks", "Blocks/Nested"), paths);
        assertNotNull(scan.fingerprint());
    }

    @Test
    void selectingParentAndChildDoesNotDuplicateFiles() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        disk.deposit(DiskFolder.BLOCKS_ID, STONE, 5L, "Stone");
        String fileId = disk.fileIdOf(STONE);
        assertNotNull(fileId);

        DiskRequestDispatcher.BatchSourceScan scan = DiskRequestDispatcher.scanBatchSource(
                disk, List.of(DiskFolder.BLOCKS_ID, fileId));

        assertNotNull(scan);
        assertEquals(1, scan.files().size());
        assertEquals(List.of("Blocks"), scan.files().get(0).targetPath());
    }

    @Test
    void folderAndFileMixedSelectionKeepsOneTargetPathPerFile() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        disk.deposit(DiskFolder.FOOD_ID, STONE, 5L, "Stone");
        String foodFile = disk.fileIdOf(STONE);
        assertNotNull(foodFile);
        disk.deposit(DiskFolder.BLOCKS_ID, new ItemKey("minecraft:dirt", ""), 3L, "Dirt");
        String dirtFile = null;
        for (String id : disk.files().keySet()) {
            if ("minecraft:dirt".equals(disk.file(id).key().itemId())) {
                dirtFile = id;
            }
        }
        assertNotNull(dirtFile);

        DiskRequestDispatcher.BatchSourceScan scan = DiskRequestDispatcher.scanBatchSource(
                disk, List.of(foodFile, DiskFolder.BLOCKS_ID));

        assertNotNull(scan);
        assertEquals(2, scan.files().size());
        assertEquals(List.of(), scan.files().get(0).targetPath());
        assertEquals(List.of("Blocks"), scan.files().get(1).targetPath());
    }

    @Test
    void multipleSelectedFoldersAreEnumeratedTogether() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        disk.deposit(DiskFolder.BLOCKS_ID, STONE, 5L, "Stone");
        disk.deposit(DiskFolder.FOOD_ID, DIRT, 3L, "Dirt");

        DiskRequestDispatcher.BatchSourceScan scan = DiskRequestDispatcher.scanBatchSource(
                disk, List.of(DiskFolder.BLOCKS_ID, DiskFolder.FOOD_ID));

        assertNotNull(scan);
        assertEquals(2, scan.files().size());
        List<String> paths = scan.files().stream().map(file -> String.join("/", file.targetPath()))
                .sorted().toList();
        assertEquals(List.of("Blocks", "Food"), paths);
    }

    @Test
    void zeroStockFilesAreIgnoredByBatchScan() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        disk.deposit(DiskFolder.ROOT_ID, STONE, 3L, "Stone");
        String fileId = disk.fileIdOf(STONE);
        assertNotNull(fileId);
        assertEquals(0, disk.withdrawAllPreservingAliases(STONE,
                java.util.Set.of(fileId), java.util.Set.of()));
        assertEquals(0L, disk.quantityOf(STONE));
        assertNotNull(disk.file(fileId), "zero-stock alias remains as metadata");

        DiskRequestDispatcher.BatchSourceScan scan =
                DiskRequestDispatcher.scanBatchSource(disk, List.of(fileId));
        assertNotNull(scan);
        assertTrue(scan.files().isEmpty(), "0 is not a transferable item");
    }

    @Test
    void descendantsOfARecycledFolderAreRejectedToo() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        assertNotNull(disk.createFolder(DiskFolder.BLOCKS_ID, "Recycled"));
        String recycled = null;
        for (DiskFolder folder : disk.allFolders()) {
            if ("Recycled".equals(folder.name())) {
                recycled = folder.id();
            }
        }
        assertNotNull(recycled);
        assertNotNull(disk.createFolder(recycled, "Child"));
        String child = null;
        for (DiskFolder folder : disk.allFolders()) {
            if ("Child".equals(folder.name())) {
                child = folder.id();
            }
        }
        assertNotNull(child);
        disk.deposit(child, STONE, 5L, "Stone");
        assertNotNull(disk.toRecycleBin(List.of(recycled)));

        assertNull(DiskRequestDispatcher.scanBatchSource(disk, List.of(child)));
        assertNull(DiskRequestDispatcher.scanBatchSource(disk, List.of(recycled)));
    }

    @Test
    void recycleBinNodesAreRejectedInsteadOfBeingEnumerated() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        disk.deposit(DiskFolder.BLOCKS_ID, STONE, 5L, "Stone");
        String fileId = disk.fileIdOf(STONE);
        assertNotNull(fileId);
        assertNotNull(disk.toRecycleBin(List.of(fileId)));

        assertNull(DiskRequestDispatcher.scanBatchSource(disk, List.of(fileId)));
        assertNull(DiskRequestDispatcher.scanBatchSource(disk, List.of(DiskFolder.RECYCLE_ID)));
    }
}
