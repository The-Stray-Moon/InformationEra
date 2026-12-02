package cc.sighs.informationera.disk;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 磁盘节点 key：旧储存卡/背包格式与第三方命名空间格式共存。 */
class DriveKeyTest {

    @Test
    void bareNodeKeysBelongToTheCard() {
        assertEquals(DriveKey.CARD, DriveKey.driveIdOf("r_root"));
        assertEquals("r_root", DriveKey.strip("r_root"));
        assertEquals("r_root", DriveKey.key(DriveKey.CARD, "r_root"));
        assertTrue(DriveKey.isRootKey("r_root"));
    }

    @Test
    void backpackIdentityKeepsLegacyPrefix() {
        UUID uuid = UUID.randomUUID();
        String drive = DriveKey.backpack(uuid);
        assertEquals("bp:" + uuid, drive);
        assertEquals(drive, DriveKey.driveIdOf(drive));
        assertEquals(drive, DriveKey.driveIdOf(drive + ":r_root"));
        assertEquals("r_root", DriveKey.strip(drive + ":r_root"));
        assertEquals(drive + ":r_root", DriveKey.rootKey(drive));
    }

    @Test
    void thirdPartyNamespacedIdentityRoundTrips() {
        String drive = "example:machine/7f3c";
        assertEquals(drive, DriveKey.driveIdOf(drive));
        assertEquals(drive, DriveKey.driveIdOf(drive + ":r_root"));
        assertEquals("r_root", DriveKey.strip(drive + ":r_root"));
        assertEquals(drive + ":f_2", DriveKey.key(drive, "f_2"));
        assertTrue(DriveKey.isRootKey(drive + ":r_root"));
    }
}
