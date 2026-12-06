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

/** 多背包复合载荷：稳定身份/图标/显示名/布局必须完整往返，坏数据不得被当成空盘。 */
class DrivePayloadTest {

    @Test
    void roundTripsTwoDrives() {
        PlayerDisk first = new PlayerDisk("First");
        first.deposit(DiskFolder.ROOT_ID, new ItemKey("minecraft:apple", ""), 3L, "Apple");
        PlayerDisk second = new PlayerDisk("Second");
        second.deposit(DiskFolder.ROOT_ID, new ItemKey("minecraft:iron_ingot", ""), 9L, "Iron");
        String encoded = DrivePayload.encode(List.of(
                new DrivePayload.Drive("bp:1", new ItemKey("minecraft:chest", ""), "First", first),
                new DrivePayload.Drive("bp:2", new ItemKey("minecraft:barrel", ""), "Second", second)));
        assertNotNull(encoded);

        List<DrivePayload.Drive> decoded = DrivePayload.decode(encoded);
        assertNotNull(decoded);
        assertEquals(2, decoded.size());
        assertEquals("bp:1", decoded.get(0).driveId());
        assertEquals("minecraft:chest", decoded.get(0).iconKey().itemId());
        assertEquals(3L, decoded.get(0).disk().quantityOf(new ItemKey("minecraft:apple", "")));
        assertEquals(9L, decoded.get(1).disk().quantityOf(new ItemKey("minecraft:iron_ingot", "")));
    }

    @Test
    void roundTripsStorageKeyForCrossDiskDedupe() {
        PlayerDisk disk = new PlayerDisk("Backpack");
        String encoded = DrivePayload.encode(List.of(
                new DrivePayload.Drive("bp:1", new ItemKey("minecraft:chest", ""),
                        "Backpack", disk, "", "", false, "backpack:contents-uuid")));
        assertNotNull(encoded);
        DrivePayload.Drive decoded = DrivePayload.decode(encoded).get(0);
        assertEquals("backpack:contents-uuid", decoded.storageKey());
    }

    @Test
    void roundTripsSharedOwnerMetadataSeparatelyFromDiskName() {
        PlayerDisk disk = new PlayerDisk("Shared Disk");
        String encoded = DrivePayload.encode(List.of(
                new DrivePayload.Drive("informationera:shared/a", new ItemKey("minecraft:chest", ""),
                        "Shared Disk", disk, "owner-uuid", "Alex", true)));
        assertNotNull(encoded);
        DrivePayload.Drive decoded = DrivePayload.decode(encoded).get(0);
        assertEquals("Shared Disk", decoded.displayName());
        assertEquals("owner-uuid", decoded.ownerId());
        assertEquals("Alex", decoded.ownerName());
        assertTrue(decoded.shared());
    }

    @Test
    void encodesTabAndNewlineInNames() {
        PlayerDisk disk = new PlayerDisk("Name\twith\ncontrols");
        String encoded = DrivePayload.encode(List.of(
                new DrivePayload.Drive("bp:1", new ItemKey("minecraft:chest", ""),
                        "a\tb\nc", disk)));
        assertNotNull(encoded);
        List<DrivePayload.Drive> decoded = DrivePayload.decode(encoded);
        assertNotNull(decoded);
        assertEquals("a\tb\nc", decoded.get(0).displayName());
    }

    @Test
    void emptyListIsAValidEmptyPayload() {
        String encoded = DrivePayload.encode(List.of());
        assertNotNull(encoded);
        assertEquals(0, DrivePayload.decode(encoded).size());
    }

    @Test
    void corruptOrForeignPayloadIsRejected() {
        assertNull(DrivePayload.decode("gz1:!!!!"));
        assertNull(DrivePayload.decode("not a backpack payload"));
        assertTrue(DrivePayload.decode(null).isEmpty());
        assertTrue(DrivePayload.decode("").isEmpty());
    }
}
