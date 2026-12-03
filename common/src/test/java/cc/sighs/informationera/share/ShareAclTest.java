package cc.sighs.informationera.share;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShareAclTest {

    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-000000000003");

    @Test
    void ownerAlwaysManagesEvenWithExplicitDeny() {
        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules("r_root", List.of(ShareRule.all(ShareAccess.NONE)));

        assertEquals(ShareAccess.MANAGE, acl.evaluate(List.of("r_root"), OWNER, Set.of()));
        assertEquals(ShareAccess.NONE, acl.evaluate(List.of("r_root"), ALICE, Set.of()));
    }

    @Test
    void lastMatchingRuleWinsInsideOneFolder() {
        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules("r_root", List.of(
                ShareRule.all(ShareAccess.READ),
                new ShareRule(List.of(ShareSubject.player(ALICE)), ShareAccess.WRITE),
                new ShareRule(List.of(ShareSubject.player(ALICE)), ShareAccess.NONE)));

        assertEquals(ShareAccess.NONE, acl.evaluate(List.of("r_root"), ALICE, Set.of()));
        assertEquals(ShareAccess.READ, acl.evaluate(List.of("r_root"), BOB, Set.of()));
    }

    @Test
    void childLayerOverridesInheritedLevelInBothDirections() {
        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules("r_root", List.of(ShareRule.all(ShareAccess.READ)));
        acl.setRules("f_a", List.of(ShareRule.all(ShareAccess.NONE)));
        acl.setRules("f_b", List.of(ShareRule.all(ShareAccess.WRITE)));

        List<String> a = List.of("r_root", "f_a");
        List<String> b = List.of("r_root", "f_b");
        assertEquals(ShareAccess.NONE, acl.evaluate(a, BOB, Set.of()));
        assertEquals(ShareAccess.WRITE, acl.evaluate(b, BOB, Set.of()));
        assertEquals(ShareAccess.READ, acl.evaluate(List.of("r_root"), BOB, Set.of()));
    }

    @Test
    void multiplePlayersAndTeamsOnOneLineAreOrMatched() {
        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules("r_root", List.of(new ShareRule(List.of(
                ShareSubject.player(ALICE), ShareSubject.team("builders")), ShareAccess.WRITE)));

        assertEquals(ShareAccess.WRITE, acl.evaluate(List.of("r_root"), ALICE, Set.of()));
        assertEquals(ShareAccess.WRITE, acl.evaluate(List.of("r_root"), BOB, Set.of("builders")));
        assertEquals(ShareAccess.NONE, acl.evaluate(List.of("r_root"), BOB, Set.of("miners")));
    }

    @Test
    void blankSubjectsMeanEveryoneAndExplicitAllIsEquivalent() {
        ShareAcl acl = new ShareAcl(OWNER);
        acl.setRules("r_root", List.of(new ShareRule(List.of(), ShareAccess.READ)));
        assertTrue(acl.rules("r_root").get(0).appliesToAll());
        assertEquals(ShareAccess.READ, acl.evaluate(List.of("r_root"), BOB, Set.of()));

        acl.setRules("r_root", List.of(new ShareRule(List.of(ShareSubject.ALL), ShareAccess.WRITE)));
        assertEquals(ShareAccess.WRITE, acl.evaluate(List.of("r_root"), BOB, Set.of()));
    }

    @Test
    void pathBuildingStopsOnCyclesAndNeverInventsAncestors() {
        assertEquals(List.of("r_root", "f_a", "f_b"),
                ShareAcl.pathTo("f_b", id -> switch (id) {
                    case "f_b" -> "f_a";
                    case "f_a" -> "r_root";
                    default -> null;
                }));
        assertEquals(List.of("x"), ShareAcl.pathTo("x", id -> "x"));
    }
}
