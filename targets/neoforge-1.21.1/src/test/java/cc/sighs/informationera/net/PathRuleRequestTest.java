package cc.sighs.informationera.net;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.server.PathRule;
import cc.sighs.informationera.server.PathRulePath;
import cc.sighs.informationera.server.PathRuleSpecial;
import cc.sighs.informationera.server.PathRuleStore;
import cc.sighs.informationera.server.PathRuleTemplate;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleRequestTest {

    private static final UUID CHIP = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static PathRuleTemplate template(String name) {
        return new PathRuleTemplate(name, "stone", Set.of(), Set.of("minecraft"), Set.of(),
                Set.of("stone"), false, false);
    }

    private static PathRule rule(String id, String name, String destination, int priority, boolean enabled) {
        return new PathRule(id, template(name), destination, priority, enabled);
    }

    private static List<String> encode(boolean enabled, boolean autoCreate, int revision, String root,
                                       List<String> rootPath, boolean specialEnabled, List<PathRule> rules) {
        return PathRuleRequest.encode(enabled, autoCreate, revision, CHIP, root, rootPath,
                specialEnabled, rules);
    }

    @Test
    void roundTripsChipIdentitySwitchesPathsAndRules() {
        List<String> args = encode(true, false, 12, "food", List.of("Food", "Ores"), true, List.of(
                new PathRule("r1", template("Blocks"), "blocks", 5, true, List.of("Blocks")),
                new PathRule("", template("Ores"), "/", -2, false),
                new PathRule(PathRule.ROOT_ID, template("root"), "food", -10001, true),
                PathRuleStoreSpecial.special()));

        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(args);

        assertTrue(parsed.enabled());
        assertFalse(parsed.autoCreateFolders());
        assertEquals(12, parsed.revision());
        assertEquals(CHIP, parsed.chipId());
        assertEquals("food", parsed.rootDestination());
        assertEquals(List.of("Food", "Ores"), parsed.rootPath());
        assertTrue(parsed.specialEnabled());
        assertEquals(2, parsed.rules().size());
        assertEquals("r1", parsed.rules().get(0).id());
        assertEquals("blocks", parsed.rules().get(0).destination());
        assertEquals(List.of("Blocks"), parsed.rules().get(0).destinationPath());
        assertFalse(parsed.rules().get(1).enabled());
        assertEquals("r_root", parsed.rules().get(1).destination());
    }

    @Test
    void rootAndSpecialRulesAreNeverSentAsUserRules() {
        List<String> args = encode(false, true, 3, "food", List.of(), false, List.of(
                new PathRule(PathRule.ROOT_ID, template("root"), "food", -10001, true),
                PathRuleStoreSpecial.special()));
        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(args);
        assertEquals(0, parsed.rules().size());
        assertEquals("food", parsed.rootDestination());
        assertFalse(parsed.enabled());
        assertTrue(parsed.autoCreateFolders());
        assertFalse(parsed.specialEnabled());
    }

    @Test
    void version3CarriesTheEditableSpecialModeAndCategoryBase() {
        List<String> args = PathRuleRequest.encode(true, true, 1, CHIP, "/", List.of(), true,
                PathRuleSpecial.INITIAL, true, List.of());
        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(args);

        assertTrue(parsed.specialEnabled());
        assertEquals(PathRuleSpecial.INITIAL, parsed.specialMode());
        assertEquals(Boolean.TRUE, parsed.specialUseAutoCategorizationFolder());
    }

    @Test
    void version2StillDecodesAndLeavesSpecialConfigurationToTheServer() {
        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(List.of("2", "1", "1", "0",
                CHIP.toString(), "/", "", "1", "0"));

        assertTrue(parsed.specialEnabled());
        assertNull(parsed.specialMode());
        assertNull(parsed.specialUseAutoCategorizationFolder());
    }

    @Test
    void version3RejectsAnUnknownSpecialModeOrMalformedBaseFlag() {
        List<String> args = new ArrayList<>(PathRuleRequest.encode(true, true, 0, CHIP, "/", List.of(),
                true, PathRuleSpecial.TAG, true, List.of()));
        args.set(9, "not-a-mode");
        assertNull(PathRuleRequest.decode(args));

        List<String> badFlag = new ArrayList<>(PathRuleRequest.encode(true, true, 0, CHIP, "/",
                List.of(), true, PathRuleSpecial.TAG, true, List.of()));
        badFlag.set(10, "yes");
        assertNull(PathRuleRequest.decode(badFlag));
    }

    @Test
    void version2CompatibilityRoundTripUsesTheStoredSpecialRule() {
        PathRule special = new PathRule(PathRule.SPECIAL_ID,
                new PathRuleTemplate("Auto", "*", Set.of(), Set.of(), Set.of(), Set.of(), false, false),
                "/", -10000, true, new PathRuleSpecial(PathRuleSpecial.MOD, true), List.of());
        List<String> args = encode(false, true, 0, "/", List.of(), true, List.of(special));
        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(args);

        assertEquals(PathRuleSpecial.MOD, parsed.specialMode());
        assertEquals(Boolean.TRUE, parsed.specialUseAutoCategorizationFolder());
        assertEquals(0, parsed.rules().size());
    }

    @Test
    void rejectsMalformedVersionCountsRevisionChipAndRootDestination() {
        List<String> args = new ArrayList<>(encode(false, true, 1, "/", List.of(), true, List.of(
                rule("", "Blocks", "blocks", 0, true))));
        args.add("extra");
        assertNull(PathRuleRequest.decode(args));
        assertNull(PathRuleRequest.decode(List.of("1", "0", "1", "0", CHIP.toString(), "/", "", "1", "0")));
        assertNull(PathRuleRequest.decode(List.of()));
        assertNull(PathRuleRequest.decode(List.of("2", "1", "1", "-1", CHIP.toString(), "/", "", "1", "0")));
        assertNull(PathRuleRequest.decode(List.of("2", "1", "1", "0", "not-a-uuid", "/", "", "1", "0")));
        assertNull(PathRuleRequest.decode(List.of("2", "1", "1", "0", CHIP.toString(), "recyclebin", "", "1", "0")));
        assertNull(PathRuleRequest.decode(List.of("2", "1", "1", "0", CHIP.toString(), "/", "!!!", "1", "0")));
    }

    @Test
    void rejectsMoreThanSixteenRules() {
        List<PathRule> rules = new ArrayList<>();
        for (int i = 0; i < 17; i++) {
            rules.add(rule("", "R" + i, "blocks", i, true));
        }
        assertNull(PathRuleRequest.decode(encode(true, true, 0, "/", List.of(), true, rules)));
    }

    @Test
    void rejectsRecycleBinDestinationAndTraversalPaths() {
        assertNull(PathRuleRequest.decode(encode(true, true, 0, "/", List.of(), true,
                List.of(rule("", "Bad", "recyclebin", 0, true)))));

        // 原始编码里带 .. 的恢复路径必须被拒绝，不能交给服务端当目录名。
        assertNull(PathRuleRequest.decode(List.of("2", "1", "1", "0", CHIP.toString(), "/", "Li4", "1", "0")));
        assertNull(PathRuleRequest.decode(List.of("3", "1", "1", "0", CHIP.toString(), "/", "Li4",
                "1", "tag", "1", "0")));
    }

    @Test
    void rejectsRootSpecialDuplicateAndMalformedIds() {
        String template = template("Blocks").encode();
        List<String> rootRule = new ArrayList<>(encode(true, true, 0, "/", List.of(), true, List.of()));
        rootRule.addAll(List.of(PathRule.ROOT_ID, "1", "0", "card", "blocks", "", "", template));
        rootRule.set(12, "1");
        assertNull(PathRuleRequest.decode(rootRule));
        assertNull(PathRuleRequest.decode(encode(true, true, 0, "/", List.of(), true, List.of(
                new PathRule(PathRule.SPECIAL_ID, template("special"), "blocks", 0, true)))));
        assertNull(PathRuleRequest.decode(encode(true, true, 0, "/", List.of(), true, List.of(
                rule("r1", "A", "blocks", 0, true), rule("r1", "B", "blocks", 1, true)))));
        assertNull(PathRuleRequest.decode(encode(true, true, 0, "/", List.of(), true, List.of(
                rule("BAD ID", "A", "blocks", 0, true)))));
        assertNull(PathRuleRequest.decode(encode(true, true, 0, "/", List.of(), true, List.of(
                rule("R1", "A", "blocks", 0, true)))));
    }

    @Test
    void rejectsOutOfRangePriority() {
        assertNull(PathRuleRequest.decode(encode(true, true, 0, "/", List.of(), true,
                List.of(rule("", "Blocks", "blocks", 10001, true)))));
        assertNull(PathRuleRequest.decode(encode(true, true, 0, "/", List.of(), true,
                List.of(rule("", "Blocks", "blocks", -10001, true)))));
    }

    @Test
    void preservesTemplateTextAndFolderPathWithTabsAndUnicode() {
        PathRuleTemplate odd = new PathRuleTemplate("石 头\t块", "石 头", Set.of("minecraft:stone"),
                Set.of(), Set.of(), Set.of("石"), false, false);
        List<String> path = List.of("石头", "A B", "O'Reilly");
        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(encode(false, true, 0, "/", path, true,
                List.of(new PathRule("", odd, "blocks", 0, true, path))));
        assertEquals("石 头\t块", parsed.rules().get(0).template().name);
        assertEquals("石 头", parsed.rules().get(0).template().search);
        assertEquals(path, parsed.rules().get(0).destinationPath());
        assertEquals(path, parsed.rootPath());
        assertFalse(parsed.enabled());
    }

    @Test
    void version4CarriesPerRuleAndFixedRuleDisks() {
        String backpack = DiskId.backpack(UUID.fromString("22222222-3333-4444-5555-666666666666")).wire();
        PathRule root = new PathRule(PathRule.ROOT_ID,
                new PathRuleTemplate("Auto", "*", Set.of(), Set.of(), Set.of(), Set.of(), false, false),
                "food", -10001, true, null, List.of("Food"), backpack);
        PathRule special = new PathRule(PathRule.SPECIAL_ID,
                new PathRuleTemplate("Auto", "*", Set.of(), Set.of(), Set.of(), Set.of(), false, false),
                "/", -10000, true, new PathRuleSpecial(PathRuleSpecial.MOD, true), List.of(), backpack);
        PathRule user = new PathRule("", template("Blocks"), "blocks", 5, true, null,
                List.of("Blocks"), backpack);
        List<String> args = PathRuleRequest.encode(true, true, 4, CHIP, DiskId.CARD.wire(), "/",
                List.of(), true, PathRuleSpecial.TAG, true, backpack, List.of(root, special, user));

        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(args);

        assertEquals(DiskId.CARD.wire(), parsed.rootDiskId());
        assertEquals(backpack, parsed.specialDiskId());
        assertEquals(1, parsed.rules().size());
        assertEquals(backpack, parsed.rules().get(0).diskId());
        assertEquals("blocks", parsed.rules().get(0).destination());
    }

    @Test
    void version3DefaultsEveryDiskToTheStorageCard() {
        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(List.of("3", "1", "1", "0",
                CHIP.toString(), "/", "", "1", "tag", "1", "1",
                "", "1", "0", "blocks", "", "", template("Blocks").encode()));

        assertEquals(DiskId.CARD.wire(), parsed.rootDiskId());
        assertEquals(DiskId.CARD.wire(), parsed.specialDiskId());
        assertEquals(DiskId.CARD.wire(), parsed.rules().get(0).diskId());
    }

    @Test
    void version4RejectsUnknownDiskIdentitiesInsteadOfFallingBack() {
        List<String> args = new ArrayList<>(PathRuleRequest.encode(true, true, 0, CHIP,
                DiskId.CARD.wire(), "/", List.of(), true, PathRuleSpecial.TAG, true,
                DiskId.CARD.wire(), List.of()));
        args.set(5, "");
        assertNull(PathRuleRequest.decode(args));
        args.set(5, "not a disk");
        assertNull(PathRuleRequest.decode(args));

        List<String> badRule = new ArrayList<>(PathRuleRequest.encode(true, true, 0, CHIP,
                DiskId.CARD.wire(), "/", List.of(), true, PathRuleSpecial.TAG, true,
                DiskId.CARD.wire(), List.of()));
        badRule.addAll(List.of("", "1", "0", "not a disk", "blocks", "", "", template("Blocks").encode()));
        badRule.set(12, "1");
        assertNull(PathRuleRequest.decode(badRule));
    }

    /** 小工具：避免直接依赖 PathRuleStore 的常量初始化顺序。 */
    private static final class PathRuleStoreSpecial {
        private static PathRule special() {
            return new PathRule(PathRule.SPECIAL_ID,
                    new PathRuleTemplate("Auto", "*", Set.of(), Set.of(), Set.of(), Set.of(), false, false),
                    "r_root", -10000, true, new PathRuleSpecial(PathRuleSpecial.TAG), List.of());
        }
    }

    @Test
    void containerRequestKeepsSourceAndTargetIndependentAndUsesPortablePaths() {
        List<PathRule> rules = List.of(PathRuleStore.portableUserRule("r1",
                new PathRuleTemplate("Ores", "iron", Set.of(), Set.of(), Set.of(), Set.of(), false, false),
                List.of("材料", "Ores"), 10, true));
        List<String> args = PathRuleRequest.encodeContainer("chip:" + CHIP, "disk:bp:" + UUID.randomUUID(),
                true, false, 7, 3, List.of("材料"), true, PathRuleSpecial.MOD, false, rules);
        PathRuleRequest.Parsed5 parsed = PathRuleRequest.decodeContainer(args);
        assertNotNull(parsed);
        assertEquals("chip:" + CHIP, parsed.sourceKey());
        assertEquals(true, parsed.enabled());
        assertEquals(7, parsed.revision());
        assertEquals(3, parsed.sourceRevision());
        assertEquals(List.of("材料"), parsed.rootPath());
        assertEquals(1, parsed.rules().size());
        assertEquals("/材料/Ores", parsed.rules().get(0).destination());
        assertEquals(List.of("材料", "Ores"), parsed.rules().get(0).destinationPath());
        assertTrue(parsed.rules().get(0).isPortable());
    }

    @Test
    void malformedContainerRequestIsRejected() {
        List<String> args = PathRuleRequest.encodeContainer("chip:" + CHIP, "chip:" + CHIP,
                true, true, 0, 0, List.of(), false, "", false, List.of());
        List<String> bad = new ArrayList<>(args);
        bad.set(7, "Li4"); // ".."
        assertNull(PathRuleRequest.decodeContainer(bad));
        List<String> wrongCount = new ArrayList<>(args);
        wrongCount.set(11, "2");
        assertNull(PathRuleRequest.decodeContainer(wrongCount));
    }
}
