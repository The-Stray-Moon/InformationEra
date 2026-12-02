package cc.sighs.informationera.api.disk;

import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 公开磁盘描述只暴露稳定 ID、名称、图标副本与能力。 */
class DiskInfoTest {

    @Test
    void describesStableIdentityAndCapabilities() {
        DiskInfo info = new DiskInfo(DiskId.CARD, Component.literal("Card"),
                Set.of(DiskCapability.QUANTITY));
        assertEquals(DiskId.CARD, info.id());
        assertEquals("Card", info.name().getString());
        assertTrue(info.has(DiskCapability.QUANTITY));
        assertFalse(info.has(DiskCapability.ITEM_HANDLER));
        assertNull(info.icon());
    }

    @Test
    void capabilitiesAreUnmodifiableAndNullsRejected() {
        DiskInfo info = new DiskInfo(DiskId.parse("example:disk"), Component.literal("Disk"),
                Set.of(DiskCapability.ITEM_HANDLER));
        assertThrows(UnsupportedOperationException.class,
                () -> info.capabilities().add(DiskCapability.QUANTITY));
        assertThrows(NullPointerException.class,
                () -> new DiskInfo(null, Component.literal("x"), Set.of()));
        assertThrows(NullPointerException.class,
                () -> new DiskInfo(DiskId.CARD, null, Set.of()));
        assertThrows(NullPointerException.class,
                () -> new DiskInfo(DiskId.CARD, Component.literal("x"), null, Set.of()));
    }

    @Test
    void emptyCapabilitySetStaysEmpty() {
        DiskInfo info = new DiskInfo(DiskId.CARD, Component.literal("Card"), null);
        assertTrue(info.capabilities().isEmpty());
        assertFalse(info.has(null));
    }
}
