package cc.sighs.informationera.server.share;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.server.disk.DiskBackend;
import cc.sighs.informationera.share.ShareAccess;
import cc.sighs.informationera.share.ShareAcl;
import cc.sighs.informationera.share.ShareRule;
import cc.sighs.informationera.share.ShareSubject;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedDiskAccessTest {

    private static final UUID OWNER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID VIEWER = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
    private static final ItemKey APPLE = new ItemKey("minecraft:apple", "");

    @Test
    void aclAndProjectionNeverExposeHiddenAliasesOrRecycleBin() {
        PlayerDisk disk = new PlayerDisk("Owner Disk");
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Shared").isOk());
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Hidden").isOk());
        String shared = folder(disk, "Shared");
        String hidden = folder(disk, "Hidden");
        assertNotNull(shared);
        assertNotNull(hidden);
        assertTrue(disk.deposit(shared, APPLE, 5L, "Apple").isOk());
        String sharedFile = disk.fileIdOf(APPLE);
        assertNotNull(sharedFile);
        assertTrue(disk.transfer(List.of(sharedFile), hidden, true).isOk(),
                "create a hidden alias of the same item");
        assertTrue(disk.deposit(hidden, new ItemKey("minecraft:diamond", ""), 2L, "Diamond").isOk());

        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules(shared, List.of(new ShareRule(List.of(ShareSubject.player(VIEWER)),
                ShareAccess.WRITE)));
        SharedEntry entry = entry(acl);
        SharedDiskBackend backend = new SharedDiskBackend(null, entry, backend(disk), VIEWER,
                Set.of(), "Owner Disk");

        assertTrue(backend.nodeVisible(shared));
        assertFalse(backend.nodeVisible(hidden));
        assertTrue(backend.canWithdraw(APPLE, disk.fileIdOf(APPLE)),
                "a visible writable alias can withdraw from the shared stock");
        assertEquals(1, backend.view().files().size());
        assertFalse(backend.view().exists(hidden));
        assertFalse(backend.view().exists(DiskFolder.RECYCLE_ID));
    }

    @Test
    void fullDrainPreservesHiddenAliasAtZeroInsteadOfDeletingIt() {
        PlayerDisk disk = new PlayerDisk("Owner Disk");
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Shared").isOk());
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Hidden").isOk());
        String shared = folder(disk, "Shared");
        String hidden = folder(disk, "Hidden");
        assertNotice(disk.deposit(shared, APPLE, 5L, "Apple"));
        String visibleFile = disk.fileIdOf(APPLE);
        assertTrue(disk.transfer(List.of(visibleFile), hidden, true).isOk());
        String hiddenFile = disk.aliasFileIds(APPLE).stream()
                .filter(id -> !id.equals(visibleFile)).findFirst().orElse(null);
        assertNotNull(hiddenFile);

        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules(shared, List.of(new ShareRule(List.of(ShareSubject.player(VIEWER)),
                ShareAccess.WRITE)));
        SharedDiskBackend backend = new SharedDiskBackend(null, entry(acl), backend(disk), VIEWER,
                Set.of(), "Owner Disk");

        // 客户端传入的旧 KEEP 文件也不能覆盖“开启时保留全部”的盘策略。
        assertEquals(5L, backend.withdrawStored(APPLE, 5L, visibleFile));
        assertEquals(0L, disk.quantityOf(APPLE));
        assertTrue(disk.exists(visibleFile), "default true preserves every alias at zero");
        assertTrue(disk.exists(hiddenFile), "the hidden alias is preserved at zero");
        assertFalse(backend.nodeVisible(hiddenFile));
        assertEquals(0L, backend.view().quantityOf(APPLE));
    }

    @Test
    void disablingZeroStockRemovesWritableAliasButKeepsHiddenAlias() {
        PlayerDisk disk = new PlayerDisk("Owner Disk");
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Shared").isOk());
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Hidden").isOk());
        String shared = folder(disk, "Shared");
        String hidden = folder(disk, "Hidden");
        assertNotice(disk.deposit(shared, APPLE, 5L, "Apple"));
        String visibleFile = disk.fileIdOf(APPLE);
        assertTrue(disk.transfer(List.of(visibleFile), hidden, true).isOk());
        String hiddenFile = disk.aliasFileIds(APPLE).stream()
                .filter(id -> !id.equals(visibleFile)).findFirst().orElse(null);
        assertNotNull(hiddenFile);

        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules(shared, List.of(new ShareRule(List.of(ShareSubject.player(VIEWER)),
                ShareAccess.WRITE)));
        SharedDiskBackend backend = new SharedDiskBackend(null, entry(acl),
                backend(disk, false), VIEWER, Set.of(), "Owner Disk");

        // 关闭时即使客户端点名保留这个可写别名，也必须移除。
        assertEquals(5L, backend.withdrawStored(APPLE, 5L, visibleFile));
        assertEquals(0L, disk.quantityOf(APPLE));
        assertFalse(disk.exists(visibleFile), "writable alias is removed when disabled");
        assertTrue(disk.exists(hiddenFile), "hidden alias remains protected by ACL");
    }

    @Test
    void deepRecycleDescendantIsNeverVisibleToAclOrProjection() {
        PlayerDisk disk = new PlayerDisk("Owner Disk");
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "A").isOk());
        String a = folder(disk, "A");
        assertTrue(disk.createFolder(a, "B").isOk());
        String b = folder(disk, "B");
        assertNotice(disk.deposit(b, APPLE, 2L, "Apple"));
        assertTrue(disk.toRecycleBin(List.of(a)).isOk());
        assertTrue(disk.isUnderRecycleBin(b));
        assertTrue(disk.isUnderRecycleBin(DiskFolder.RECYCLE_ID));

        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules(b, List.of(ShareRule.all(ShareAccess.MANAGE)));
        SharedDiskBackend backend = new SharedDiskBackend(null, entry(acl), backend(disk), VIEWER,
                Set.of(), "Owner Disk");
        assertEquals(ShareAccess.NONE, backend.accessLevel(b));
        assertFalse(backend.nodeVisible(b));
        assertFalse(cc.sighs.informationera.disk.DiskProjection
                .build(disk, acl, VIEWER, Set.of(), "Owner Disk").disk().exists(b));
    }

    @Test
    void writeRequiresAWriteGrantAndRecycleIsNotRestorableFromShare() {
        PlayerDisk disk = new PlayerDisk("Owner Disk");
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Shared").isOk());
        String shared = folder(disk, "Shared");
        assertNotice(disk.deposit(shared, APPLE, 3L, "Apple"));
        ShareAcl readOnly = new ShareAcl(OWNER);
        readOnly.setRules(shared, List.of(new ShareRule(List.of(ShareSubject.player(VIEWER)),
                ShareAccess.READ)));
        SharedDiskBackend readBackend = new SharedDiskBackend(null, entry(readOnly),
                backend(disk), VIEWER, Set.of(), "Owner Disk");
        assertFalse(readBackend.accessLevel(shared).canWrite());
        assertFalse(readBackend.createFolder(shared, "Nope").isOk());
        assertFalse(readBackend.canWithdraw(APPLE, disk.fileIdOf(APPLE)));

        ShareAcl write = new ShareAcl(OWNER);
        write.setRules(shared, List.of(new ShareRule(List.of(ShareSubject.player(VIEWER)),
                ShareAccess.WRITE)));
        SharedDiskBackend writeBackend = new SharedDiskBackend(null, entry(write),
                backend(disk), VIEWER, Set.of(), "Owner Disk");
        assertTrue(writeBackend.canWithdraw(APPLE, disk.fileIdOf(APPLE)));
        assertTrue(writeBackend.createFolder(shared, "Sub").isOk());
        assertFalse(writeBackend.restoreFromRecycleBin(List.of("x")).isOk());
        assertFalse(writeBackend.emptyRecycleBin().isOk());
    }

    @Test
    void teamGrantIsLiveAndOwnerCannotBeDowngraded() {
        PlayerDisk disk = new PlayerDisk("Owner Disk");
        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules(DiskFolder.ROOT_ID, List.of(
                new ShareRule(List.of(ShareSubject.team("builders")), ShareAccess.WRITE),
                new ShareRule(List.of(ShareSubject.player(OWNER)), ShareAccess.NONE)));
        SharedDiskBackend member = new SharedDiskBackend(null, entry(acl), backend(disk), VIEWER,
                Set.of("builders"), "Owner Disk");
        SharedDiskBackend outsider = new SharedDiskBackend(null, entry(acl), backend(disk), VIEWER,
                Set.of("miners"), "Owner Disk");
        SharedDiskBackend owner = new SharedDiskBackend(null, entry(acl), backend(disk), OWNER,
                Set.of(), "Owner Disk");

        assertEquals(ShareAccess.WRITE, member.accessLevel(DiskFolder.ROOT_ID));
        assertEquals(ShareAccess.NONE, outsider.accessLevel(DiskFolder.ROOT_ID));
        assertEquals(ShareAccess.MANAGE, owner.accessLevel(DiskFolder.ROOT_ID));
        assertTrue(owner.rename("Renamed"));
    }

    @Test
    void storeRoundTripsAclOwnerAndProviderDataWithoutAnyPlayer() {
        SharedDiskStore store = SharedDiskStore.createForTest();
        SharedEntry entry = store.findOrCreate(OWNER, "Owner", SharedEntry.KIND_ITEM,
                "bp:11111111-2222-3333-4444-555555555555",
                "drive:bp:11111111-2222-3333-4444-555555555555", "Backpack",
                new ItemKey("minecraft:chest", ""));
        assertNotNull(entry);
        ShareAcl acl = entry.acl();
        acl.setRules("r_root", List.of(new ShareRule(List.of(ShareSubject.player(VIEWER)),
                ShareAccess.READ)));
        CompoundTag provider = new CompoundTag();
        provider.putString("backing", "stable");
        entry.setProviderData(provider);
        int revision = store.replaceAcl(entry.entryId(), 0, acl);
        assertTrue(revision > 0);

        SharedDiskStore loaded = SharedDiskStore.loadForTest(store.save(new CompoundTag(), null));
        SharedEntry reloaded = loaded.entry(entry.entryId());
        assertNotNull(reloaded, "offline reload keeps the sharing record without a player");
        assertEquals(OWNER, reloaded.owner());
        assertEquals("owner", loaded.findByBinding(OWNER, SharedEntry.KIND_ITEM,
                "bp:11111111-2222-3333-4444-555555555555") == null ? "missing" : "owner");
        assertEquals(ShareAccess.READ, reloaded.acl().rules("r_root").get(0).access());
        assertEquals("stable", reloaded.providerData().getString("backing"));
        assertEquals(revision, reloaded.acl().revision());
        assertEquals("minecraft:chest", reloaded.iconKey().itemId());
    }

    @Test
    void cardDiskIsAddressableByUuidWithoutAnyServerPlayer() {
        PlayerDiskStore store = new PlayerDiskStore();
        UUID card = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa");
        PlayerDisk disk = store.diskOfCard(card, "Offline Card");
        assertNotice(disk.deposit(DiskFolder.ROOT_ID, APPLE, 3L, "Apple"));

        PlayerDisk reopened = store.diskOfCard(card, "Should Not Replace Name");
        assertEquals(3L, reopened.quantityOf(APPLE));
        assertEquals("Offline Card", reopened.diskName());
    }

    @Test
    void concurrentSaveWithStaleRevisionIsRejectedWithoutLosingTheWinner() {
        SharedDiskStore store = SharedDiskStore.createForTest();
        SharedEntry entry = store.findOrCreate(OWNER, "Owner", SharedEntry.KIND_CARD,
                "33333333-4444-5555-6666-777777777777",
                "card:33333333-4444-5555-6666-777777777777", "Card", null);
        assertNotNull(entry);
        ShareAcl first = entry.acl().copy();
        first.setRules("r_root", List.of(ShareRule.all(ShareAccess.READ)));
        int revision = store.replaceAcl(entry.entryId(), 0, first);
        assertEquals(1, revision);

        ShareAcl stale = entry.acl().copy();
        stale.setRules("r_root", List.of(ShareRule.all(ShareAccess.WRITE)));
        assertEquals(-1, store.replaceAcl(entry.entryId(), 0, stale));
        assertEquals(ShareAccess.READ, entry.acl().rules("r_root").get(0).access());
    }

    @Test
    void transferClearsOldAclAndNeverKeepsPreviousManagement() {
        SharedDiskStore store = SharedDiskStore.createForTest();
        SharedEntry entry = store.findOrCreate(OWNER, "Owner", SharedEntry.KIND_CARD,
                "44444444-5555-6666-7777-888888888888",
                "card:44444444-5555-6666-7777-888888888888", "Card", null);
        assertNotNull(entry);
        entry.acl().setRules("r_root", List.of(ShareRule.all(ShareAccess.MANAGE)));
        UUID newOwner = UUID.fromString("99999999-aaaa-bbbb-cccc-dddddddddddd");
        store.revokeOnTransfer(entry.entryId(), newOwner, "New Holder");
        assertEquals(newOwner, entry.owner());
        assertTrue(entry.acl().isEmpty(), "the new holder inherits no grants or management");
        assertEquals(ShareAccess.MANAGE, entry.acl().evaluate(List.of("r_root"), newOwner, Set.of()));
        assertEquals(ShareAccess.NONE, entry.acl().evaluate(List.of("r_root"), OWNER, Set.of()));
    }

    private static void assertNotice(OpResult result) {
        assertTrue(result.isOk(), result.messageKey());
    }

    private static SharedEntry entry(ShareAcl acl) {
        return new SharedEntry(UUID.randomUUID(), OWNER, "Owner", SharedEntry.KIND_CARD,
                "55555555-6666-7777-8888-999999999999",
                "card:55555555-6666-7777-8888-999999999999", "Owner Disk", "", "", acl);
    }

    private static String folder(PlayerDisk disk, String name) {
        for (DiskFolder folder : disk.allFolders()) {
            if (name.equals(folder.name())) {
                return folder.id();
            }
        }
        return null;
    }

    private static DiskBackend backend(PlayerDisk disk) {
        return backend(disk, true);
    }

    private static DiskBackend backend(PlayerDisk disk, boolean keepsZeroStock) {
        return new DiskBackend() {
            @Override
            public DiskId id() {
                return DiskId.CARD;
            }

            @Override
            public PlayerDisk disk() {
                return disk;
            }

            @Override
            public String displayName() {
                return disk.diskName();
            }

            @Override
            public ItemStack iconStack() {
                return ItemStack.EMPTY;
            }

            @Override
            public Set<DiskCapability> capabilities() {
                return Set.of(DiskCapability.QUANTITY);
            }

            @Override
            public IItemHandler itemHandler() {
                return null;
            }

            @Override
            public Set<String> storageIdentities() {
                return Set.of("card:55555555-6666-7777-8888-999999999999");
            }

            @Override
            public boolean keepsZeroStockAliases() {
                return keepsZeroStock;
            }

            @Override
            public boolean rename(String name) {
                return disk.renameDisk(name).isOk();
            }

            @Override
            public long insert(ItemKey key, long amount, String displayName, String folderId) {
                return disk.deposit(folderId, key, amount, displayName).isOk() ? amount : 0L;
            }

            @Override
            public ItemStack extract(ItemKey key, long amount) {
                disk.withdraw(key, amount);
                return ItemStack.EMPTY;
            }

            @Override
            public ItemStack extractRaw(ItemKey key, long amount) {
                return extract(key, amount);
            }

            @Override
            public long count(ItemKey key) {
                return disk.quantityOf(key);
            }

            @Override
            public long discard(ItemKey key, long amount) {
                return disk.withdraw(key, amount);
            }

            @Override
            public long reinsert(ItemStack stack) {
                return 0L;
            }

            @Override
            public void save() {
            }

            @Override
            public String ticketStorageId() {
                return "card:55555555-6666-7777-8888-999999999999";
            }

            @Override
            public boolean matchesTicketStorage(String storageId) {
                return ticketStorageId().equals(storageId);
            }
        };
    }
}
