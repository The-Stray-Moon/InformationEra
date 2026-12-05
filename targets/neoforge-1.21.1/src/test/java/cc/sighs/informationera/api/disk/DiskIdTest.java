package cc.sighs.informationera.api.disk;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 稳定磁盘身份的解析、规范形式与协议兼容。 */
class DiskIdTest {

    @Test
    void cardKeepsLegacyWireForm() {
        assertEquals(DiskId.CARD, DiskId.parse("card"));
        assertEquals(DiskId.CARD, DiskId.parse("informationera:card"));
        assertEquals("card", DiskId.CARD.wire());
        assertEquals("informationera:card", DiskId.CARD.canonical());
        assertTrue(DiskId.CARD.isCard());
        assertFalse(DiskId.CARD.isBackpack());
    }

    @Test
    void backpackUsesUuidNotNameOrSlot() {
        UUID uuid = UUID.randomUUID();
        DiskId parsed = DiskId.parse("bp:" + uuid);
        assertEquals(DiskId.backpack(uuid), parsed);
        assertEquals("bp:" + uuid, parsed.wire());
        assertEquals("informationera:backpack/" + uuid, parsed.canonical());
        assertTrue(parsed.isBackpack());
        assertEquals(uuid, parsed.backpackUuid());
        assertEquals(parsed, DiskId.parse(parsed.canonical()));
    }

    @Test
    void additionalCardUsesUuidNotSlotOrName() {
        UUID uuid = UUID.randomUUID();
        DiskId id = DiskId.cardDisk(uuid);
        assertEquals("informationera:card/" + uuid, id.canonical());
        assertEquals(id, DiskId.parse(id.wire()));
        assertTrue(id.isCardDisk());
        assertTrue(id.isCardLike());
        assertFalse(id.isCard());
        assertEquals(uuid, id.cardUuid());
        assertFalse(DiskId.CARD.isCardDisk());
        assertNull(DiskId.CARD.cardUuid());
    }

    @Test
    void thirdPartyIdsAreNamespacedAndAndRoundTrip() {
        DiskId id = DiskId.of("example", "machine/7f3c");
        assertEquals("example:machine/7f3c", id.canonical());
        assertEquals("example:machine/7f3c", id.wire());
        assertEquals(id, DiskId.parse(id.wire()));
        assertFalse(id.isCard());
        assertFalse(id.isBackpack());
    }

    @Test
    void invalidIdsAreRejectedInsteadOfFallingBack() {
        assertNull(DiskId.parse(null));
        assertNull(DiskId.parse(""));
        assertNull(DiskId.parse("plain-name"));
        assertNull(DiskId.parse("example:Bad Path"));
        assertNull(DiskId.parse("example:../escape"));
        assertNull(DiskId.parse("example:"));
        assertNull(DiskId.parse(":missing"));
        assertNull(DiskId.parse("bp:not-a-uuid"));
        assertThrows(IllegalArgumentException.class, () -> DiskId.of("Bad Namespace", "x"));
        assertThrows(IllegalArgumentException.class, () -> DiskId.of("example", "a:b"));
    }
}
