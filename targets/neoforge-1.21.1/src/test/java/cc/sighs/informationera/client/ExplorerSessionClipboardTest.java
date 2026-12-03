package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 权威视图整体替换后，跨盘剪切剪贴板必须按稳定 id 重新绑定，而不是被清空。 */
class ExplorerSessionClipboardTest {

    private static final ItemKey APPLE = new ItemKey("minecraft:apple", "");

    @AfterEach
    void clear() {
        ExplorerSession.clearClipboard();
    }

    @Test
    void refreshedViewRebindsClipboardEntryAndKeepsCut() {
        PlayerDisk disk = new PlayerDisk("Clip Disk");
        assertTrue(disk.deposit(DiskFolder.ROOT_ID, APPLE, 3L).isOk());
        String fileId = disk.fileIdOf(APPLE);
        VirtualFileSystem before = VirtualFileSystem.project(disk, null, Set.of());
        VirtualFileSystem.Entry oldEntry = before.entryById(fileId);
        ExplorerSession.clipboard.add(new ExplorerSession.ClipItem(
                DiskFolder.ROOT_ID, oldEntry));
        ExplorerSession.clipboardCut = true;

        assertTrue(disk.deposit(DiskFolder.ROOT_ID, APPLE, 2L).isOk());
        VirtualFileSystem after = VirtualFileSystem.project(disk, null, Set.of());
        ExplorerSession.refreshClipboard(after);

        assertEquals(1, ExplorerSession.clipboard.size());
        assertTrue(ExplorerSession.clipboardCut);
        ExplorerSession.ClipItem item = ExplorerSession.clipboard.get(0);
        assertEquals(DiskFolder.ROOT_ID, item.sourceFolderKey());
        assertEquals(5L, item.entry().count, "entry must come from the refreshed view");
        assertSame(after.entryById(fileId), item.entry());
    }

    @Test
    void entryWithVanishedSourceFolderIsDropped() {
        PlayerDisk disk = new PlayerDisk("Clip Disk");
        assertTrue(disk.deposit(DiskFolder.ROOT_ID, APPLE, 3L).isOk());
        VirtualFileSystem view = VirtualFileSystem.project(disk, null, Set.of());
        VirtualFileSystem.Entry entry = view.entryById(disk.fileIdOf(APPLE));
        ExplorerSession.clipboard.add(new ExplorerSession.ClipItem("f_missing", entry));
        ExplorerSession.clipboardCut = true;

        ExplorerSession.refreshClipboard(view);

        assertTrue(ExplorerSession.clipboard.isEmpty());
        assertFalse(ExplorerSession.clipboardCut);
    }

    @Test
    void entryMissingFromRefreshedViewIsDropped() {
        PlayerDisk disk = new PlayerDisk("Clip Disk");
        assertTrue(disk.deposit(DiskFolder.ROOT_ID, APPLE, 3L).isOk());
        VirtualFileSystem view = VirtualFileSystem.project(disk, null, Set.of());
        VirtualFileSystem.Entry entry = view.entryById(disk.fileIdOf(APPLE));
        ExplorerSession.clipboard.add(new ExplorerSession.ClipItem(
                DiskFolder.ROOT_ID, entry));
        ExplorerSession.clipboardCut = true;

        VirtualFileSystem empty = VirtualFileSystem.project(
                new PlayerDisk("Other Disk"), List.of(), null, Set.of());
        ExplorerSession.refreshClipboard(empty);

        assertTrue(ExplorerSession.clipboard.isEmpty());
        assertFalse(ExplorerSession.clipboardCut);
    }
}
