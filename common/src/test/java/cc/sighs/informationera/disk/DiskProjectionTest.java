package cc.sighs.informationera.disk;

import cc.sighs.informationera.share.ShareAccess;
import cc.sighs.informationera.share.ShareAcl;
import cc.sighs.informationera.share.ShareRule;
import cc.sighs.informationera.share.ShareSubject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiskProjectionTest {

    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final UUID VIEWER = UUID.fromString("00000000-0000-0000-0000-000000000012");

    @Test
    void restrictedShareHidesAncestorsSiblingsRecycleBinAndHiddenAliases() {
        PlayerDisk disk = new PlayerDisk("Owner Disk");
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Public").isOk());
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Secret").isOk());
        String publicFolder = folder(disk, "Public");
        String secretFolder = folder(disk, "Secret");
        assertNotNull(publicFolder);
        assertNotNull(secretFolder);
        ItemKey apple = new ItemKey("minecraft:apple", "");
        ItemKey diamond = new ItemKey("minecraft:diamond", "");
        assertTrue(disk.deposit(publicFolder, apple, 5L, "Apple").isOk());
        assertTrue(disk.deposit(secretFolder, apple, 7L, "Secret Apple").isOk());
        assertTrue(disk.deposit(secretFolder, diamond, 64L, "Diamond").isOk());
        String diamondFile = disk.fileIdOf(diamond);
        assertNotNull(diamondFile);
        assertTrue(disk.toRecycleBin(List.of(diamondFile)).isOk());

        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules(publicFolder, List.of(ShareRule.all(ShareAccess.READ)));

        DiskProjection.Result result = DiskProjection.build(disk, acl, VIEWER, Set.of(), "Owner Disk");
        PlayerDisk view = result.disk();

        assertFalse(result.rootVisible());
        assertEquals(1, view.childrenOf(DiskFolder.ROOT_ID).size(), "only the shared folder is exposed");
        assertTrue(view.childrenOf(DiskFolder.ROOT_ID).contains(publicFolder));
        assertFalse(view.exists(secretFolder), "sibling names must not leak");
        assertFalse(view.exists(DiskFolder.RECYCLE_ID), "recycle bin is never exposed");
        assertEquals(1, view.files().size(), "only visible aliases are sent");
        assertEquals(12L, view.quantityOf(apple), "file aliases share the real single stock");
        assertEquals(0L, view.quantityOf(diamond), "hidden item kinds are absent");
        assertEquals(0, view.recycleCount());
        assertNull(view.folder(DiskFolder.ROOT_ID).parentId());
    }

    @Test
    void visibleChildUnderHiddenParentAppearsAtSyntheticRootWithoutParentName() {
        PlayerDisk disk = new PlayerDisk("Owner Disk");
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Hidden").isOk());
        String hidden = folder(disk, "Hidden");
        assertNotNull(hidden);
        assertTrue(disk.createFolder(hidden, "Nested").isOk());
        String nested = folder(disk, "Nested");
        assertNotNull(nested);
        assertTrue(disk.deposit(nested, new ItemKey("minecraft:stone", ""), 3L, "Stone").isOk());

        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules(nested, List.of(ShareRule.all(ShareAccess.READ)));

        DiskProjection.Result result = DiskProjection.build(disk, acl, VIEWER, Set.of(), "Owner Disk");
        PlayerDisk view = result.disk();
        assertFalse(view.exists(hidden));
        assertTrue(view.exists(nested));
        assertEquals(DiskFolder.ROOT_ID, view.parentOf(nested));
        assertEquals(1, view.childrenOf(DiskFolder.ROOT_ID).size());
    }

    @Test
    void explicitNoneOnChildHidesItsSubtreeEvenWhenRootIsShared() {
        PlayerDisk disk = new PlayerDisk("Owner Disk");
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Open").isOk());
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Closed").isOk());
        String open = folder(disk, "Open");
        assertNotNull(open);
        String closed = folder(disk, "Closed");
        assertNotNull(closed);
        assertTrue(disk.deposit(open, new ItemKey("minecraft:apple", ""), 2L, "Apple").isOk());
        assertTrue(disk.deposit(closed, new ItemKey("minecraft:diamond", ""), 2L, "Diamond").isOk());

        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules(DiskFolder.ROOT_ID, List.of(ShareRule.all(ShareAccess.READ)));
        acl.setRules(closed, List.of(ShareRule.all(ShareAccess.NONE)));

        DiskProjection.Result result = DiskProjection.build(disk, acl, VIEWER, Set.of(), "Owner Disk");
        PlayerDisk view = result.disk();
        assertTrue(result.rootVisible());
        assertTrue(view.exists(open));
        assertFalse(view.exists(closed));
        assertFalse(view.exists(DiskFolder.RECYCLE_ID));
        assertEquals(5, view.childrenOf(DiskFolder.ROOT_ID).size(),
                "preset folders inherit the root grant; Closed and Recycle are absent");
        assertEquals(1, view.stockKinds());
    }

    @Test
    void ownerTeamRuleMatchesUsingLiveTeamSet() {
        PlayerDisk disk = new PlayerDisk("Owner Disk");
        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules(DiskFolder.ROOT_ID, List.of(new ShareRule(
                List.of(ShareSubject.team("team_a")), ShareAccess.WRITE)));

        PlayerDisk member = DiskProjection.build(disk, acl, VIEWER, Set.of("team_a"), "Owner Disk").disk();
        PlayerDisk outsider = DiskProjection.build(disk, acl, VIEWER, Set.of("team_b"), "Owner Disk").disk();
        // Root is visible for the team member; the outsider sees an empty synthetic root.
        assertTrue(member.root() != null);
        assertFalse(DiskProjection.build(disk, acl, VIEWER, Set.of("team_b"), "Owner Disk").rootVisible());
        assertEquals(ShareAccess.WRITE,
                acl.evaluateFolder(DiskFolder.ROOT_ID, disk::parentOf, VIEWER, Set.of("team_a")));
        assertEquals(ShareAccess.NONE,
                acl.evaluateFolder(DiskFolder.ROOT_ID, disk::parentOf, VIEWER, Set.of("team_b")));
        assertEquals(0, outsider.childrenOf(DiskFolder.ROOT_ID).size());
    }

    private static String folder(PlayerDisk disk, String name) {
        for (DiskFolder folder : disk.allFolders()) {
            if (name.equals(folder.name())) {
                return folder.id();
            }
        }
        return null;
    }
}
