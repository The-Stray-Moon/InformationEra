package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** 渲染列表的 id 索引必须与 List.indexOf 的顺序/身份语义一致，且重建后清掉旧条目。 */
class RenderedEntryIndexTest {

    private static final ItemKey APPLE = new ItemKey("minecraft:apple", "");
    private static final ItemKey STICK = new ItemKey("minecraft:stick", "");

    @Test
    void indexMatchesEntryOrderAndIdentity() {
        PlayerDisk disk = new PlayerDisk("Index Disk");
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 3L);
        disk.deposit(DiskFolder.ROOT_ID, STICK, 2L);
        VirtualFileSystem view = VirtualFileSystem.project(disk, null, Set.of());

        List<VirtualFileSystem.Entry> entries =
                new ArrayList<>(view.folder(DiskFolder.ROOT_ID).entries);
        RenderedEntryIndex index = new RenderedEntryIndex();
        index.rebuild(entries);

        for (int i = 0; i < entries.size(); i++) {
            VirtualFileSystem.Entry entry = entries.get(i);
            assertEquals(i, index.indexOf(entry));
            assertSame(entry, index.entryById(entry.id));
        }
        assertEquals(-1, index.indexOf(null));
        assertNull(index.entryById(null));
        assertNull(index.entryById("missing"));
    }

    @Test
    void rebuildDropsEntriesFromThePreviousView() {
        PlayerDisk first = new PlayerDisk("First Disk");
        first.deposit(DiskFolder.ROOT_ID, APPLE, 3L);
        VirtualFileSystem firstView = VirtualFileSystem.project(first, null, Set.of());
        List<VirtualFileSystem.Entry> firstEntries =
                new ArrayList<>(firstView.folder(DiskFolder.ROOT_ID).entries);
        RenderedEntryIndex index = new RenderedEntryIndex();
        index.rebuild(firstEntries);
        String oldId = null;
        for (VirtualFileSystem.Entry entry : firstEntries) {
            if (!entry.folder) {
                oldId = entry.id;
                break;
            }
        }
        assertNotNull(oldId);

        PlayerDisk second = new PlayerDisk("Second Disk");
        VirtualFileSystem secondView = VirtualFileSystem.project(second, null, Set.of());
        List<VirtualFileSystem.Entry> secondEntries =
                new ArrayList<>(secondView.folder(DiskFolder.ROOT_ID).entries);
        index.rebuild(secondEntries);

        assertNull(index.entryById(oldId));
        for (int i = 0; i < secondEntries.size(); i++) {
            assertEquals(i, index.indexOf(secondEntries.get(i)));
        }
    }

    @Test
    void clearRemovesAllLookups() {
        PlayerDisk disk = new PlayerDisk("Clear Disk");
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 3L);
        VirtualFileSystem view = VirtualFileSystem.project(disk, null, Set.of());
        List<VirtualFileSystem.Entry> entries =
                new ArrayList<>(view.folder(DiskFolder.ROOT_ID).entries);
        RenderedEntryIndex index = new RenderedEntryIndex();
        index.rebuild(entries);

        index.clear();

        assertEquals(-1, index.indexOf(entries.get(0)));
        assertNull(index.entryById(entries.get(0).id));
    }
}
