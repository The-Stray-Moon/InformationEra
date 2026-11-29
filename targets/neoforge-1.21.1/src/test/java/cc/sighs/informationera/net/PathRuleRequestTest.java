package cc.sighs.informationera.net;

import cc.sighs.informationera.server.PathRule;
import cc.sighs.informationera.server.PathRuleTemplate;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleRequestTest {

    private static PathRuleTemplate template(String name) {
        return new PathRuleTemplate(name, "stone", Set.of(), Set.of("minecraft"), Set.of(),
                Set.of("stone"), false, false);
    }

    private static PathRule rule(String id, String name, String destination, int priority, boolean enabled) {
        return new PathRule(id, template(name), destination, priority, enabled);
    }

    @Test
    void roundTripsRulesIdsRevisionAndRootDestination() {
        List<String> args = PathRuleRequest.encode(true, 12, "food", List.of(
                rule("r1", "Blocks", "blocks", 5, true),
                rule("", "Ores", "/", -2, false)));

        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(args);

        assertTrue(parsed.enabled());
        assertEquals(12, parsed.revision());
        assertEquals("food", parsed.rootDestination());
        assertEquals(2, parsed.rules().size());
        assertEquals("r1", parsed.rules().get(0).id());
        assertEquals("blocks", parsed.rules().get(0).destination());
        assertEquals(5, parsed.rules().get(0).priority());
        assertTrue(parsed.rules().get(0).enabled());
        assertEquals("Blocks", parsed.rules().get(0).template().name);
        assertEquals("", parsed.rules().get(1).id());
        assertEquals("r_root", parsed.rules().get(1).destination());
        assertEquals(-2, parsed.rules().get(1).priority());
        assertFalse(parsed.rules().get(1).enabled());
    }

    @Test
    void rootFallbackIsNeverSentAsAUserRule() {
        PathRule root = new PathRule(PathRule.ROOT_ID, template("root"), "food",
                -10001, true);
        List<String> args = PathRuleRequest.encode(false, 3, "food", List.of(root));
        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(args);
        assertEquals(0, parsed.rules().size());
        assertEquals("food", parsed.rootDestination());
        assertFalse(parsed.enabled());
    }

    @Test
    void rejectsMalformedCountsRevisionAndRootDestination() {
        List<String> args = new ArrayList<>(PathRuleRequest.encode(false, 1, "/", List.of(
                rule("", "Blocks", "blocks", 0, true))));
        args.add("extra");
        assertNull(PathRuleRequest.decode(args));
        assertNull(PathRuleRequest.decode(List.of("1", "0", "/", "1", "r1", "1", "x", "y", "0")));
        assertNull(PathRuleRequest.decode(List.of()));
        assertNull(PathRuleRequest.decode(List.of("1", "-1", "/", "0")));
        assertNull(PathRuleRequest.decode(List.of("1", "0", "recyclebin", "0")));
    }

    @Test
    void rejectsMoreThanSixteenRules() {
        List<PathRule> rules = new ArrayList<>();
        for (int i = 0; i < 17; i++) {
            rules.add(rule("", "R" + i, "blocks", i, true));
        }
        assertNull(PathRuleRequest.decode(PathRuleRequest.encode(true, 0, "/", rules)));
    }

    @Test
    void rejectsRecycleBinDestination() {
        // 线上解码阶段直接拒绝非法目的地，不把回收站交给规则存储。
        List<String> raw = List.of("1", "0", "/", "1", "", "1", template("Blocks").encode(), "recyclebin", "0");
        assertNull(PathRuleRequest.decode(raw));
    }

    @Test
    void rejectsRootIdDuplicateIdsAndMalformedIds() {
        String template = template("Blocks").encode();
        assertNull(PathRuleRequest.decode(List.of("1", "0", "/", "1", PathRule.ROOT_ID, "1", template, "blocks", "0")));
        assertNull(PathRuleRequest.decode(List.of("1", "0", "/", "2",
                "r1", "1", template, "blocks", "0",
                "r1", "1", template, "blocks", "1")));
        assertNull(PathRuleRequest.decode(List.of("1", "0", "/", "1", "BAD ID", "1", template, "blocks", "0")));
        assertNull(PathRuleRequest.decode(List.of("1", "0", "/", "1", "R1", "1", template, "blocks", "0")));
    }

    @Test
    void rejectsOutOfRangePriority() {
        assertNull(PathRuleRequest.decode(PathRuleRequest.encode(true, 0, "/",
                List.of(rule("", "Blocks", "blocks", 10001, true)))));
        assertNull(PathRuleRequest.decode(PathRuleRequest.encode(true, 0, "/",
                List.of(rule("", "Blocks", "blocks", -10001, true)))));
    }

    @Test
    void preservesTemplateTextWithTabsAndUnicode() {
        PathRuleTemplate odd = new PathRuleTemplate("石 头\t块", "石 头", Set.of("minecraft:stone"),
                Set.of(), Set.of(), Set.of("石"), false, false);
        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(
                PathRuleRequest.encode(false, 0, "/", List.of(new PathRule("", odd, "blocks", 0, true))));
        assertEquals("石 头\t块", parsed.rules().get(0).template().name);
        assertEquals("石 头", parsed.rules().get(0).template().search);
        assertFalse(parsed.enabled());
    }
}
