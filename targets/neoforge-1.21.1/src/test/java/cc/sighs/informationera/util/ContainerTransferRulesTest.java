package cc.sighs.informationera.util;

import cc.sighs.informationera.disk.ItemKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 容器槽位与 carried 入库的无 MC 依赖规则。 */
public class ContainerTransferRulesTest {

    private static final ItemKey IRON = new ItemKey("minecraft:iron_ingot", "");
    private static final ItemKey IRON_TAGGED = new ItemKey("minecraft:iron_ingot", "{Damage:1}");

    @Test
    public void menuMustMatchCurrentIdAndStillBeValid() {
        assertTrue(ContainerTransferRules.menuMatches(7, 7, true));
        assertFalse(ContainerTransferRules.menuMatches(6, 7, true));
        assertFalse(ContainerTransferRules.menuMatches(7, 7, false));
        assertFalse(ContainerTransferRules.menuMatches(-1, 7, true));
    }

    @Test
    public void carriedMustKeepItemComponentsAndCount() {
        assertTrue(ContainerTransferRules.carriedMatches(IRON, IRON, 12L, 12L));
        assertFalse(ContainerTransferRules.carriedMatches(IRON, IRON_TAGGED, 12L, 12L));
        assertFalse(ContainerTransferRules.carriedMatches(IRON_TAGGED, IRON, 12L, 12L));
        assertFalse(ContainerTransferRules.carriedMatches(IRON, IRON, 12L, 11L));
        assertFalse(ContainerTransferRules.carriedMatches(IRON, IRON, 0L, 0L));
    }

    @Test
    public void slotRulesRejectInactiveFakeLockedAndWrongItem() {
        assertEquals(ContainerTransferRules.SlotCheck.INACTIVE,
                check(false, false, true, true, false, true, false, 8));
        assertEquals(ContainerTransferRules.SlotCheck.FAKE,
                check(true, true, true, true, false, true, false, 8));
        assertEquals(ContainerTransferRules.SlotCheck.LOCKED,
                check(true, false, false, true, false, true, false, 8));
        assertEquals(ContainerTransferRules.SlotCheck.REJECTED,
                check(true, false, true, false, false, true, false, 8));
        assertEquals(ContainerTransferRules.SlotCheck.OCCUPIED,
                check(true, false, true, true, false, false, false, 8));
        assertEquals(ContainerTransferRules.SlotCheck.FULL,
                check(true, false, true, true, false, true, false, 0));
    }

    @Test
    public void sameStorageIsRejectedBeforeAnyMutation() {
        assertEquals(ContainerTransferRules.SlotCheck.SAME_STORAGE,
                check(true, false, true, true, true, true, false, 8));
    }

    @Test
    public void matchingSlotHasRoomAndPartialUsesReportedAmount() {
        assertEquals(ContainerTransferRules.SlotCheck.OK,
                check(true, false, true, true, false, true, false, 8));
        assertEquals(ContainerTransferRules.SlotCheck.OK,
                check(true, false, true, true, false, false, true, 8));
        assertEquals(3L, ContainerTransferRules.accepted(8L, 3L));
        assertEquals(8L, ContainerTransferRules.accepted(8L, 80L));
        assertEquals(0L, ContainerTransferRules.accepted(8L, -1L));
    }

    private static ContainerTransferRules.SlotCheck check(boolean active, boolean fake,
                                                          boolean allowModification, boolean mayPlace,
                                                          boolean sameStorage, boolean empty,
                                                          boolean same, int room) {
        return ContainerTransferRules.checkSlot(active, fake, allowModification, mayPlace,
                sameStorage, empty, same, room);
    }
}
