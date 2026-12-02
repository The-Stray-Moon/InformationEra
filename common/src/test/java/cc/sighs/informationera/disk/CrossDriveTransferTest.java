package cc.sighs.informationera.disk;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** 跨盘票据：绑定玩家、一次性、过期和重复签发。 */
class CrossDriveTransferTest {

    private static final ItemKey APPLE = new ItemKey("minecraft:apple", "");

    @Test
    void ticketIsOneTimeAndBoundToPlayer() {
        CrossDriveTransfer.Tickets tickets = new CrossDriveTransfer.Tickets();
        UUID player = UUID.randomUUID();
        CrossDriveTransfer.Ticket ticket = issue(tickets, player, false, 1_000L);
        assertNotNull(ticket);
        assertEquals(1, tickets.size());

        assertNull(tickets.take(UUID.randomUUID(), ticket.token(), 1_001L));
        assertSame(ticket, tickets.take(player, ticket.token(), 1_001L));
        assertNull(tickets.take(player, ticket.token(), 1_001L));
        assertEquals(0, tickets.size());
    }

    @Test
    void expiredTicketIsRejectedAndRemoved() {
        CrossDriveTransfer.Tickets tickets = new CrossDriveTransfer.Tickets();
        UUID player = UUID.randomUUID();
        CrossDriveTransfer.Ticket ticket = issue(tickets, player, false, 1_000L);
        assertNotNull(ticket);
        assertNull(tickets.take(player, ticket.token(), 1_000L + CrossDriveTransfer.TICKET_TTL_MILLIS));
        assertEquals(0, tickets.size());
    }

    @Test
    void newTicketReplacesPreviousForSamePlayer() {
        CrossDriveTransfer.Tickets tickets = new CrossDriveTransfer.Tickets();
        UUID player = UUID.randomUUID();
        CrossDriveTransfer.Ticket first = issue(tickets, player, false, 1_000L);
        CrossDriveTransfer.Ticket second = issue(tickets, player, true, 1_000L);
        assertNotNull(first);
        assertNotNull(second);
        assertEquals(1, tickets.size());
        assertNull(tickets.take(player, first.token(), 1_001L));
        assertSame(second, tickets.take(player, second.token(), 1_001L));
    }

    @Test
    void invalidRequestIsNotIssued() {
        CrossDriveTransfer.Tickets tickets = new CrossDriveTransfer.Tickets();
        assertNull(tickets.issue(UUID.randomUUID(), "card", "bp:x", "card-uuid", "bp:x",
                "card:u", "disk:bp:x", "r_root", "r_root", "", APPLE, 1L, 1, "f",
                false, 1L, 1_000L));
        assertNull(tickets.issue(null, "card", "bp:x", "", "", "a", "b", "r_root", "r_root",
                "d_1", APPLE, 1L, 1, "f", false, 1L, 1_000L));
    }

    private static CrossDriveTransfer.Ticket issue(CrossDriveTransfer.Tickets tickets, UUID player,
                                                   boolean transferAll, long now) {
        return tickets.issue(player, "card", "bp:test", "card-uuid", "bp:test",
                "card:card-uuid", "drive:bp:test", "r_root", "r_root", "d_1", APPLE,
                8L, 3, "d_1\u001fd_2\u001fd_3", transferAll, transferAll ? 8L : 5L, now);
    }
}
