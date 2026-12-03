package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.PlayerDisk;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 左侧主目录：本机玩家/磁盘 + 每个共享所有者一个稳定玩家节点。 */
class VirtualFileSystemOwnerTreeTest {

    @Test
    void sharedDrivesAreGroupedByStableOwnerNotFlattenedUnderMyPlayer() {
        PlayerDisk shared = new PlayerDisk("Shared Disk");
        PlayerDisk second = new PlayerDisk("Second Disk");
        PlayerDisk otherOwner = new PlayerDisk("Shared Disk");
        PlayerDisk local = new PlayerDisk("My Local Disk");

        VirtualFileSystem fs = VirtualFileSystem.project(null, List.of(
                new DriveMount("informationera:shared/a", null, "Shared Disk", shared,
                        "owner-a", "Alex", true),
                new DriveMount("informationera:shared/b", null, "Second Disk", second,
                        "owner-a", "Alex", true),
                new DriveMount("informationera:shared/c", null, "Shared Disk", otherOwner,
                        "owner-b", "Alex", true),
                new DriveMount("bp:local", null, "My Local Disk", local,
                        "", "", false)
        ), null, Set.of());

        List<String> owners = fs.sharedOwnerKeys();
        assertEquals(2, owners.size(), "same display name must still be two stable owner nodes");
        String alexA = owners.get(0);
        String alexB = owners.get(1);
        assertEquals("Alex", fs.folder(alexA).name);
        assertEquals("Alex", fs.folder(alexB).name);
        assertTrue(fs.isSharedOwnerKey(alexA));
        assertTrue(fs.isSharedOwnerKey(alexB));
        assertFalse(fs.isDriveRoot(alexA));
        assertNull(fs.driveRootKey(alexA));
        assertNull(fs.driveIdOf(alexA), "virtual owner nodes must not resolve as a disk");

        assertEquals(2, fs.childFolders(alexA).size(), "one owner node owns both of his disks");
        assertEquals(1, fs.childFolders(alexB).size());
        assertEquals("Shared Disk", fs.childFolders(alexA).get(0).name,
                "disk label must not repeat the owner name");
        assertEquals("Second Disk", fs.childFolders(alexA).get(1).name);

        assertNotNull(fs.folder(fs.driveRootKey("informationera:shared/a")));
        assertEquals(alexA, fs.folder(fs.driveRootKey("informationera:shared/a")).parentKey);
        assertEquals(alexB, fs.folder(fs.driveRootKey("informationera:shared/c")).parentKey);
        assertTrue(fs.isWithin(fs.driveRootKey("informationera:shared/a"), alexA));
        assertEquals(1, fs.childFolders(DiskFolder.HOST_ID).size(),
                "only the local player's own disk stays under my player node");
        assertEquals("My Local Disk", fs.childFolders(DiskFolder.HOST_ID).get(0).name);
    }

    @Test
    void legacyMountWithoutOwnerStaysLocal() {
        VirtualFileSystem fs = VirtualFileSystem.project(null, List.of(
                new DriveMount("bp:legacy", null, "Legacy", new PlayerDisk("Legacy"))),
                null, Set.of());
        assertTrue(fs.sharedOwnerKeys().isEmpty());
        assertEquals(1, fs.childFolders(DiskFolder.HOST_ID).size());
        assertEquals("Legacy", fs.childFolders(DiskFolder.HOST_ID).get(0).name);
    }
}
