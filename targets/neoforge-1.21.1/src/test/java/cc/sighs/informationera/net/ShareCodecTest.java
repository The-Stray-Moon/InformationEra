package cc.sighs.informationera.net;

import cc.sighs.informationera.server.share.SharedDiskService;
import cc.sighs.informationera.share.ShareAccess;
import cc.sighs.informationera.share.ShareAcl;
import cc.sighs.informationera.share.ShareRule;
import cc.sighs.informationera.share.ShareSubject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShareCodecTest {

    private static final UUID OWNER = UUID.fromString("12345678-1234-1234-1234-123456789abc");
    private static final UUID ALICE = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444");

    @Test
    void rulesAndTargetRoundTripWithMultipleSubjects() {
        ShareAcl acl = new ShareAcl(OWNER);
        var store = cc.sighs.informationera.server.share.SharedDiskStore.createForTest();
        var entry = store.findOrCreate(OWNER, "Owner", "card",
                "99999999-9999-9999-9999-999999999999",
                "card:99999999-9999-9999-9999-999999999999", "Card",
                new cc.sighs.informationera.disk.ItemKey("minecraft:chest", ""));
        entry.acl().setRules("r_root", acl.rules("r_root"));
        List<ShareRule> inherited = List.of(ShareRule.all(ShareAccess.READ));
        List<ShareRule> rules = List.of(
                new ShareRule(List.of(ShareSubject.player(ALICE), ShareSubject.team("builders")),
                        ShareAccess.WRITE),
                new ShareRule(List.of(), ShareAccess.NONE));
        SharedDiskService.Target target = new SharedDiskService.Target(entry, "f_a", List.of("A"),
                true, ShareAccess.MANAGE, 7, true, entry.driveId(), "card", "Card", OWNER,
                "Owner", rules, inherited);

        String payload = ShareCodec.encode(target, List.of(), List.of(), null, null);
        ShareCodec.State state = ShareCodec.decode(payload);

        assertNotNull(state);
        assertEquals(entry.entryId().toString(), state.entryId);
        assertEquals("f_a", state.folderId);
        assertEquals(List.of("A"), state.folderPath);
        assertEquals(7, state.revision);
        assertEquals(ShareAccess.MANAGE, state.access);
        assertTrue(state.owner);
        assertEquals(2, state.rules.size());
        assertEquals(ShareAccess.WRITE, state.rules.get(0).access());
        assertEquals(2, state.rules.get(0).subjects().size());
        assertTrue(state.rules.get(1).appliesToAll());
        assertTrue(state.editable);
        assertEquals(1, state.inherited.size());
    }

    @Test
    void damagedOrOverlongPayloadIsRejectedInsteadOfBecomingAnEmptyShare() {
        assertEquals(null, ShareCodec.decode("not a share payload"));
        assertEquals(null, ShareCodec.decodePayload("gz1:not-base64"));
    }
}
