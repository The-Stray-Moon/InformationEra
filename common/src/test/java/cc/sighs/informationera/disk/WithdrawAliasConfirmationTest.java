package cc.sighs.informationera.disk;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link WithdrawAliasConfirmation} 的服务端预检/确认语义测试。
 *
 * <p>覆盖：票据一次性、过期、防伪与并发变化；旧 KEEP 选择不能保留可写别名；ACL 保护别名
 * 在取空后保留为 0；部分取出不清别名；失败回滚。资源管理器已不再发起别名选择，实际去留由
 * 每块磁盘的 0 库存设置决定。
 */
class WithdrawAliasConfirmationTest {

    private static final ItemKey APPLE = new ItemKey("minecraft:apple", "");
    private static final ItemKey IRON = new ItemKey("minecraft:iron_ingot", "");

    private static PlayerDisk newDisk() {
        return new PlayerDisk("Test Disk");
    }

    private static String createFolder(PlayerDisk disk, String parent, String name) {
        assertTrue(disk.createFolder(parent, name).isOk());
        List<String> children = disk.childrenOf(parent);
        return children.get(children.size() - 1);
    }

    private static String firstFileId(PlayerDisk disk, ItemKey key) {
        for (DiskFile file : disk.files().values()) {
            if (file.key().equals(key)) {
                return file.id();
            }
        }
        throw new AssertionError("no file for " + key);
    }

    /** 复制出 total-1 个额外别名（含第一个原文件，共 total 个）。 */
    private static void makeAliases(PlayerDisk disk, ItemKey key, int total) {
        String file = firstFileId(disk, key);
        String folder = createFolder(disk, DiskFolder.ROOT_ID, "Aliases");
        for (int i = 1; i < total; i++) {
            assertTrue(disk.transfer(List.of(file), folder, true).isOk());
        }
        assertEquals(total, disk.aliasCount(key));
    }

    private static WithdrawAliasConfirmation.Ticket issue(WithdrawAliasConfirmation.Tickets tickets,
                                                          PlayerDisk disk, ItemKey key, String keep,
                                                          UUID player, UUID card, long now) {
        WithdrawAliasConfirmation.Ticket ticket = tickets.issue(player, card, key, keep,
                disk.quantityOf(key), disk.aliasCount(key), disk.aliasFingerprint(key), now);
        assertNotNull(ticket);
        return ticket;
    }

    // ---------------------------------------------------------------- 预检

    @Test
    void onlyFullDrainOfMultipleAliasesRequiresConfirmation() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String keep = firstFileId(disk, APPLE);

        WithdrawAliasConfirmation.Preflight prompt =
                WithdrawAliasConfirmation.preflight(disk, APPLE, keep, 64L, 6L);
        assertTrue(prompt.needsConfirmation());
        assertEquals(6L, prompt.available());
        assertEquals(6L, prompt.planned());
        assertEquals(2, prompt.aliasCount());

        // 物品栏只能放下 5 个：这是部分取出，不弹确认。
        assertFalse(WithdrawAliasConfirmation.preflight(disk, APPLE, keep, 64L, 5L)
                .needsConfirmation());
        // 本次只打算取 5 个：库存不会清空，不弹确认。
        assertFalse(WithdrawAliasConfirmation.preflight(disk, APPLE, keep, 5L, 64L)
                .needsConfirmation());
    }

    @Test
    void singleAliasNeverRequiresConfirmation() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        String keep = firstFileId(disk, APPLE);

        WithdrawAliasConfirmation.Preflight prompt =
                WithdrawAliasConfirmation.preflight(disk, APPLE, keep, 64L, 6L);
        assertFalse(prompt.needsConfirmation());
        assertEquals(1, prompt.aliasCount());
    }

    @Test
    void forgedOrForeignKeepFileIsRejectedByPreflight() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        disk.deposit(DiskFolder.ROOT_ID, IRON, 3L);
        makeAliases(disk, APPLE, 2);
        String appleKeep = firstFileId(disk, APPLE);
        String ironFile = firstFileId(disk, IRON);

        assertTrue(WithdrawAliasConfirmation.preflight(disk, APPLE, appleKeep, 64L, 6L)
                .needsConfirmation());
        WithdrawAliasConfirmation.Preflight foreign =
                WithdrawAliasConfirmation.preflight(disk, APPLE, ironFile, 64L, 6L);
        assertFalse(foreign.needsConfirmation());
        assertTrue(WithdrawAliasConfirmation.requiresKeepFile(foreign));
        assertFalse(WithdrawAliasConfirmation.preflight(disk, APPLE, "d-missing", 64L, 5L)
                .needsConfirmation());
        assertFalse(WithdrawAliasConfirmation.requiresKeepFile(
                WithdrawAliasConfirmation.preflight(disk, APPLE, "d-missing", 64L, 5L)));
        assertFalse(WithdrawAliasConfirmation.preflight(disk, APPLE, "d-missing", 64L, 6L)
                .needsConfirmation());
        assertFalse(WithdrawAliasConfirmation.preflight(disk, APPLE, "", 64L, 6L)
                .needsConfirmation());
    }

    @Test
    void aliasCountIncludesRecycleBinFiles() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String other = disk.aliasFileIds(APPLE).get(1);
        assertTrue(disk.toRecycleBin(List.of(other)).isOk());

        assertEquals(2, disk.aliasCount(APPLE));
        assertEquals(2, WithdrawAliasConfirmation.preflight(disk, APPLE,
                firstFileId(disk, APPLE), 64L, 6L).aliasCount());
    }

    // ---------------------------------------------------------------- 票据

    @Test
    void ticketIsSingleUse() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String keep = firstFileId(disk, APPLE);
        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        UUID player = UUID.randomUUID();
        UUID card = UUID.randomUUID();
        WithdrawAliasConfirmation.Ticket ticket = issue(tickets, disk, APPLE, keep, player, card, 1000L);

        assertSame(ticket, tickets.take(player, ticket.token(), 1000L));
        // 双击确认/网络重放：第二次取用必须失败。
        assertNull(tickets.take(player, ticket.token(), 1000L));
        assertEquals(0, tickets.size());
    }

    @Test
    void ticketExpiresAndIsBoundToPlayerAndToken() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String keep = firstFileId(disk, APPLE);
        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        UUID player = UUID.randomUUID();
        UUID otherPlayer = UUID.randomUUID();
        UUID card = UUID.randomUUID();

        WithdrawAliasConfirmation.Ticket ticket = issue(tickets, disk, APPLE, keep, player, card, 1000L);
        assertNull(tickets.take(otherPlayer, ticket.token(), 1000L));
        assertNull(tickets.take(player, "forged-token", 1000L));
        assertSame(ticket, tickets.take(player, ticket.token(), 1000L));

        WithdrawAliasConfirmation.Ticket expiry = issue(tickets, disk, APPLE, keep, player, card, 2000L);
        assertNull(tickets.take(player, expiry.token(),
                2000L + WithdrawAliasConfirmation.TICKET_TTL_MILLIS));
        assertEquals(0, tickets.size());
    }

    @Test
    void issuingANewTicketReplacesTheOldOne() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String keep = firstFileId(disk, APPLE);
        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        UUID player = UUID.randomUUID();
        UUID card = UUID.randomUUID();

        WithdrawAliasConfirmation.Ticket first = issue(tickets, disk, APPLE, keep, player, card, 1000L);
        WithdrawAliasConfirmation.Ticket second = issue(tickets, disk, APPLE, keep, player, card, 1000L);
        assertNull(tickets.take(player, first.token(), 1000L));
        assertSame(second, tickets.take(player, second.token(), 1000L));
    }

    @Test
    void ticketRejectsStockAndAliasChanges() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String keep = firstFileId(disk, APPLE);
        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        UUID player = UUID.randomUUID();
        UUID card = UUID.randomUUID();

        WithdrawAliasConfirmation.Ticket quantity = issue(tickets, disk, APPLE, keep, player, card, 1000L);
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 1L);
        assertFalse(WithdrawAliasConfirmation.matches(disk, quantity));

        WithdrawAliasConfirmation.Ticket aliases = issue(tickets, disk, APPLE, keep, player, card, 1000L);
        String folder = createFolder(disk, DiskFolder.ROOT_ID, "Extra");
        assertTrue(disk.transfer(List.of(keep), folder, true).isOk());
        assertFalse(WithdrawAliasConfirmation.matches(disk, aliases));
    }

    @Test
    void discardedTicketCannotBeUsed() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        WithdrawAliasConfirmation.Ticket ticket = issue(tickets, disk, APPLE,
                firstFileId(disk, APPLE), UUID.randomUUID(), UUID.randomUUID(), 1000L);

        tickets.discard(ticket.playerId(), ticket.token());
        assertNull(tickets.take(ticket.playerId(), ticket.token(), 1000L));
    }

    // ---------------------------------------------------------------- 结算

    @Test
    void legacyKeepChoiceCannotPreserveAWritableAlias() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String keep = firstFileId(disk, APPLE);
        String other = disk.aliasFileIds(APPLE).stream()
                .filter(id -> !id.equals(keep)).findFirst().orElseThrow();
        assertTrue(disk.toRecycleBin(List.of(other)).isOk());

        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        WithdrawAliasConfirmation.Ticket ticket = issue(tickets, disk, APPLE, keep,
                UUID.randomUUID(), UUID.randomUUID(), 1000L);

        int removed = WithdrawAliasConfirmation.settle(disk, ticket,
                WithdrawAliasConfirmation.Choice.KEEP_ONE, keep);

        assertEquals(2, removed);
        assertNull(disk.file(keep));
        assertEquals(0L, disk.quantityOf(APPLE));
        assertFalse(disk.inventory().containsKey(APPLE));
        assertEquals(0, disk.aliasCount(APPLE));
        assertFalse(disk.exists(other));
        assertFalse(disk.isInRecycleBin(other));
    }

    @Test
    void legacyKeepChoiceCannotPreserveARecycledClickedFile() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String keep = disk.aliasFileIds(APPLE).get(1);
        assertTrue(disk.toRecycleBin(List.of(keep)).isOk());

        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        WithdrawAliasConfirmation.Ticket ticket = issue(tickets, disk, APPLE, keep,
                UUID.randomUUID(), UUID.randomUUID(), 1000L);

        assertEquals(2, WithdrawAliasConfirmation.settle(disk, ticket,
                WithdrawAliasConfirmation.Choice.KEEP_ONE, keep));
        assertFalse(disk.isInRecycleBin(keep));
        assertEquals(0, disk.aliasCount(APPLE));
        assertEquals(0L, disk.quantityOf(APPLE));
    }

    @Test
    void removeAllDropsEveryAliasIncludingRecycle() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 3);
        String recycled = disk.aliasFileIds(APPLE).get(2);
        assertTrue(disk.toRecycleBin(List.of(recycled)).isOk());
        String keep = firstFileId(disk, APPLE);

        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        WithdrawAliasConfirmation.Ticket ticket = issue(tickets, disk, APPLE, keep,
                UUID.randomUUID(), UUID.randomUUID(), 1000L);

        int affected = WithdrawAliasConfirmation.settle(disk, ticket,
                WithdrawAliasConfirmation.Choice.REMOVE_ALL, "");

        assertEquals(3, affected);
        assertEquals(0, disk.aliasCount(APPLE));
        assertEquals(0L, disk.quantityOf(APPLE));
        assertFalse(disk.inventory().containsKey(APPLE));
        assertFalse(disk.isInRecycleBin(recycled));
    }

    @Test
    void protectedHiddenAliasSurvivesFullDrainWhileVisibleAliasIsRemoved() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String visible = firstFileId(disk, APPLE);
        String hidden = disk.aliasFileIds(APPLE).stream()
                .filter(id -> !id.equals(visible)).findFirst().orElseThrow();
        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        WithdrawAliasConfirmation.Ticket ticket = tickets.issue(UUID.randomUUID(), "card",
                APPLE, visible, disk.quantityOf(APPLE), 1,
                visible, WithdrawAliasConfirmation.Target.INVENTORY, -1, -1, 1000L);

        int affected = WithdrawAliasConfirmation.settle(disk, ticket,
                WithdrawAliasConfirmation.Choice.REMOVE_ALL, "",
                java.util.Set.of(visible), java.util.Set.of(hidden));

        assertEquals(1, affected);
        assertEquals(0L, disk.quantityOf(APPLE));
        assertFalse(disk.exists(visible));
        assertTrue(disk.exists(hidden), "hidden alias must be preserved at zero");
        assertEquals(0L, disk.quantityOf(APPLE));
    }

    @Test
    void visibleAliasCountIgnoresHiddenAliasesForConfirmation() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String visible = firstFileId(disk, APPLE);
        String hidden = disk.aliasFileIds(APPLE).stream()
                .filter(id -> !id.equals(visible)).findFirst().orElseThrow();

        WithdrawAliasConfirmation.Preflight prompt = WithdrawAliasConfirmation.preflight(
                disk, APPLE, visible, 64L, 6L, java.util.Set.of(visible));
        assertFalse(prompt.needsConfirmation(), "hidden aliases must not trigger a visible prompt");
        assertEquals(1, prompt.aliasCount());
        assertTrue(disk.exists(hidden));
    }

    @Test
    void preserveAllPolicyMakesAliasSelectionUnnecessary() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String keep = firstFileId(disk, APPLE);
        WithdrawAliasConfirmation.Preflight prompt = WithdrawAliasConfirmation.preflight(
                disk, APPLE, keep, 64L, 6L, new java.util.LinkedHashSet<>(disk.aliasFileIds(APPLE)), true);
        assertFalse(prompt.needsConfirmation());
        assertFalse(WithdrawAliasConfirmation.requiresKeepFile(prompt));
        assertTrue(prompt.preserveAllAliases());
    }

    @Test
    void cancelChangesNothing() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String before = DiskCodec.encode(disk);
        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        WithdrawAliasConfirmation.Ticket ticket = issue(tickets, disk, APPLE,
                firstFileId(disk, APPLE), UUID.randomUUID(), UUID.randomUUID(), 1000L);

        assertEquals(0, WithdrawAliasConfirmation.settle(disk, ticket,
                WithdrawAliasConfirmation.Choice.CANCEL, ""));
        assertEquals(before, DiskCodec.encode(disk));
    }

    // ---------------------------------------------------------------- 部分取出与回滚

    @Test
    void partialWithdrawNeverClearsAliases() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);

        assertEquals(4L, WithdrawAliasConfirmation.withdrawPartial(disk, APPLE, 4L));
        assertEquals(2L, disk.quantityOf(APPLE));
        assertEquals(2, disk.aliasCount(APPLE));

        // 即使请求的数量超过库存，也必须留下 1 个并保留全部别名。
        assertEquals(1L, WithdrawAliasConfirmation.withdrawPartial(disk, APPLE, 100L));
        assertEquals(1L, disk.quantityOf(APPLE));
        assertEquals(2, disk.aliasCount(APPLE));
    }

    @Test
    void forgedKeepFileCannotPreserveAnyAlias() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        String keep = firstFileId(disk, APPLE);
        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        WithdrawAliasConfirmation.Ticket ticket = issue(tickets, disk, APPLE, keep,
                UUID.randomUUID(), UUID.randomUUID(), 1000L);

        assertEquals(2, WithdrawAliasConfirmation.settle(disk, ticket,
                WithdrawAliasConfirmation.Choice.KEEP_ONE, "d-forged"));
        assertEquals(0L, disk.quantityOf(APPLE));
        assertEquals(0, disk.aliasCount(APPLE));
    }

    @Test
    void staleTicketRollsBackTheSnapshot() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        makeAliases(disk, APPLE, 2);
        WithdrawAliasConfirmation.Tickets tickets = new WithdrawAliasConfirmation.Tickets();
        WithdrawAliasConfirmation.Ticket ticket = issue(tickets, disk, APPLE,
                firstFileId(disk, APPLE), UUID.randomUUID(), UUID.randomUUID(), 1000L);

        disk.deposit(DiskFolder.ROOT_ID, APPLE, 1L);
        String before = DiskCodec.encode(disk);
        assertEquals(-1, WithdrawAliasConfirmation.settle(disk, ticket,
                WithdrawAliasConfirmation.Choice.REMOVE_ALL, ""));
        assertEquals(before, DiskCodec.encode(disk));
    }

    @Test
    void keepFileOfAnotherKindIsRejectedWithoutMutation() {
        PlayerDisk disk = newDisk();
        disk.deposit(DiskFolder.ROOT_ID, APPLE, 6L);
        disk.deposit(DiskFolder.ROOT_ID, IRON, 3L);
        makeAliases(disk, APPLE, 2);
        String ironFile = firstFileId(disk, IRON);
        String before = DiskCodec.encode(disk);

        assertEquals(-1, disk.withdrawAllKeepingFile(APPLE, ironFile));
        assertEquals(before, DiskCodec.encode(disk));
    }
}
