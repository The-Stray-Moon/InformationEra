package cc.sighs.informationera.server;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.PlayerDisk;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleStoreTest {
    @Test
    void automaticSettingWithoutRulesSurvivesSaveAndLoad() {
        UUID player = UUID.randomUUID();
        PathRuleStore store = new PathRuleStore();
        store.setAutomaticForTest(player, true);

        CompoundTag saved = store.save(new CompoundTag(), null);
        PathRuleStore loaded = PathRuleStore.loadForTest(saved, null);

        assertTrue(loaded.automatic(player));
        assertEquals(1, loaded.rules(player).size());
        assertTrue(loaded.rules(player).get(0).isRoot());
    }

    @Test
    void absentAutomaticSettingDefaultsOff() {
        PathRuleStore store = new PathRuleStore();
        assertFalse(store.automatic(UUID.randomUUID()));
    }

    @Test
    void unknownPlayerAlwaysHasExactlyOneRootFallbackRule() {
        PathRuleStore store = new PathRuleStore();
        List<PathRule> rules = store.rules(UUID.randomUUID());

        assertEquals(1, rules.size());
        PathRule root = rules.get(0);
        assertTrue(root.isRoot());
        assertEquals(DiskFolder.ROOT_ID, root.destination());
        assertEquals(PathRuleStore.ROOT_PRIORITY, root.priority());
        assertTrue(root.enabled());
        assertTrue(root.template().hasCondition(), "the fallback template must be explicit, not empty");
        assertTrue(PathRuleStore.ROOT_PRIORITY < -PathRuleStore.MAX_PRIORITY);
    }

    @Test
    void rulesSurviveSaveAndLoadInPriorityOrderWithIdsAndEnabledFlags() {
        UUID player = UUID.randomUUID();
        PathRuleStore store = new PathRuleStore();
        store.setAutomaticForTest(player, true);
        store.setRevisionForTest(player, 7);
        store.setRulesForTest(player, List.of(
                new PathRule("r2", template("Low"), "blocks", -3, false),
                new PathRule("r1", template("High"), "r_root", 9, true),
                root("/")));

        PathRuleStore loaded = PathRuleStore.loadForTest(store.save(new CompoundTag(), null), null);

        List<PathRule> rules = loaded.rules(player);
        assertEquals(3, rules.size());
        assertEquals("High", rules.get(0).template().name);
        assertEquals("r1", rules.get(0).id());
        assertTrue(rules.get(0).enabled());
        assertEquals(9, rules.get(0).priority());
        assertEquals("Low", rules.get(1).template().name);
        assertEquals("r2", rules.get(1).id());
        assertFalse(rules.get(1).enabled());
        assertTrue(rules.get(2).isRoot(), "root fallback always sorts last");
        assertEquals(7, loaded.revision(player));
        assertTrue(loaded.automatic(player));
    }

    @Test
    void validationRejectsTemplateWithoutConditions() {
        PathRuleTemplate empty = new PathRuleTemplate("Everything", "", Set.of(), Set.of(), Set.of(), Set.of(),
                false, false);
        assertNull(PathRuleStore.validateRules(List.of(new PathRule("", empty, "blocks", 0, true)),
                Set.of(), path -> true));
    }

    @Test
    void validationRejectsBlankNameInvalidPriorityRecycleBinAndRootPayload() {
        assertNull(PathRuleStore.validateRules(List.of(new PathRule("",
                new PathRuleTemplate("", "stone", Set.of(), Set.of(), Set.of(), Set.of(), false, false),
                "blocks", 0, true)), Set.of(), path -> true));
        assertNull(PathRuleStore.validateRules(List.of(new PathRule("", template("Over"), "blocks", 10001, true)),
                Set.of(), path -> true));
        assertNull(PathRuleStore.validateRules(List.of(new PathRule("", template("Bin"), "recyclebin", 0, true)),
                Set.of(), path -> true));
        assertNull(PathRuleStore.validateRules(List.of(new PathRule("", template("Host"), "ie_host", 0, true)),
                Set.of(), path -> true));
        assertNull(PathRuleStore.validateRules(List.of(
                new PathRule(PathRule.ROOT_ID, template("Fake root"), "blocks", 0, true)),
                Set.of(), path -> true));
    }

    @Test
    void validationRejectsMissingFolderTooManyRulesUnknownIdsAndDuplicates() {
        assertNull(PathRuleStore.validateRules(List.of(new PathRule("", template("Blocks"), "f_missing", 0, true)),
                Set.of(), path -> false));

        List<PathRule> tooMany = new ArrayList<>();
        for (int i = 0; i < PathRuleStore.MAX_RULES + 1; i++) {
            tooMany.add(new PathRule("", template("R" + i), "blocks", i, true));
        }
        assertNull(PathRuleStore.validateRules(tooMany, Set.of(), path -> true));

        assertNull(PathRuleStore.validateRules(List.of(new PathRule("r9", template("Unknown"), "blocks", 0, true)),
                Set.of("r1", "r2"), path -> true));
        assertNull(PathRuleStore.validateRules(List.of(
                new PathRule("r1", template("A"), "blocks", 0, true),
                new PathRule("r1", template("B"), "blocks", 1, true)),
                Set.of("r1"), path -> true));
        assertNull(PathRuleStore.validateRules(List.of(new PathRule("../bad", template("A"), "blocks", 0, true)),
                Set.of("../bad"), path -> true));
    }

    @Test
    void validationAcceptsKnownIdsAndBlankIdsForNewRules() {
        List<PathRule> accepted = PathRuleStore.validateRules(List.of(
                new PathRule("r1", template("Known"), "blocks", 4, true),
                new PathRule("", template("New"), "blocks", 4, true)), Set.of("r1"), path -> true);
        assertNotNull(accepted);
        assertEquals(2, accepted.size());
        assertEquals("r1", accepted.get(0).id());
        assertEquals("", accepted.get(1).id());
    }

    @Test
    void loadDropsRulesThatAreNoLongerSafe() {
        UUID player = UUID.randomUUID();
        CompoundTag all = new CompoundTag();
        CompoundTag entry = new CompoundTag();
        entry.putBoolean("automatic", true);
        entry.putInt("count", 3);
        CompoundTag valid = new CompoundTag();
        valid.putString("id", "r1");
        valid.putBoolean("enabled", true);
        valid.putString("template", template("Blocks").encode());
        valid.putString("destination", "blocks");
        valid.putInt("priority", 1);
        CompoundTag recycled = new CompoundTag();
        recycled.putString("id", "r2");
        recycled.putString("template", template("Bin").encode());
        recycled.putString("destination", "recyclebin");
        recycled.putInt("priority", 2);
        CompoundTag root = new CompoundTag();
        root.putString("id", PathRule.ROOT_ID);
        root.putString("template", template("Old root").encode());
        root.putString("destination", "food");
        root.putInt("priority", -5);
        entry.put("r0", valid);
        entry.put("r1", recycled);
        entry.put("r2", root);
        all.put(player.toString(), entry);
        CompoundTag saved = new CompoundTag();
        saved.put("players", all);

        PathRuleStore loaded = PathRuleStore.loadForTest(saved, null);

        List<PathRule> rules = loaded.rules(player);
        assertEquals(2, rules.size());
        assertEquals("Blocks", rules.get(0).template().name);
        assertEquals("r1", rules.get(0).id());
        assertTrue(rules.get(1).isRoot());
        assertEquals("food", rules.get(1).destination(), "old root destination is preserved");
        assertEquals(PathRuleStore.rootTemplate().encode(), rules.get(1).template().encode(),
                "root template is server-owned");
        assertTrue(loaded.automatic(player));
    }

    @Test
    void loadAssignsIdsToLegacyRowsAndAppendsRoot() {
        UUID player = UUID.randomUUID();
        CompoundTag entry = new CompoundTag();
        entry.putInt("count", 2);
        for (int i = 0; i < 2; i++) {
            CompoundTag item = new CompoundTag();
            item.putString("template", template("Legacy" + i).encode());
            item.putString("destination", "blocks");
            item.putInt("priority", i);
            entry.put("r" + i, item);
        }
        CompoundTag all = new CompoundTag();
        all.put(player.toString(), entry);
        CompoundTag saved = new CompoundTag();
        saved.put("players", all);

        PathRuleStore loaded = PathRuleStore.loadForTest(saved, null);

        List<PathRule> rules = loaded.rules(player);
        assertEquals(3, rules.size());
        assertFalse(rules.get(0).id().isBlank());
        assertFalse(rules.get(1).id().isBlank());
        assertTrue(rules.get(0).enabled());
        assertTrue(rules.get(2).isRoot());
    }

    @Test
    void sanitizePathNormalisesRootAndRejectsTraversal() {
        assertEquals("r_root", PathRuleStore.sanitizePath("/"));
        assertEquals("r_root", PathRuleStore.sanitizePath(" r_root "));
        assertEquals("f_1", PathRuleStore.sanitizePath("f_1"));
        assertEquals("blocks", PathRuleStore.sanitizePath("blocks"));
        assertNull(PathRuleStore.sanitizePath("../blocks"));
        assertNull(PathRuleStore.sanitizePath("a/../b"));
        assertNull(PathRuleStore.sanitizePath("recyclebin"));
        assertNull(PathRuleStore.sanitizePath("ie_host"));
        assertNull(PathRuleStore.sanitizePath("bad name"));
        assertNull(PathRuleStore.sanitizePath(""));
    }

    @Test
    void usableFolderRejectsTheRecycleBinTree() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Tmp").isOk());
        String id = null;
        for (DiskFolder folder : disk.allFolders()) {
            if ("Tmp".equals(folder.name())) {
                id = folder.id();
            }
        }
        assertNotNull(id);
        assertTrue(PathRuleStore.isUsableFolder(disk, DiskFolder.ROOT_ID));
        assertTrue(PathRuleStore.isUsableFolder(disk, id));
        assertFalse(PathRuleStore.isUsableFolder(disk, DiskFolder.RECYCLE_ID));
        assertTrue(disk.toRecycleBin(List.of(id)).isOk());
        assertFalse(PathRuleStore.isUsableFolder(disk, id),
                "a recycled folder must not receive automatic deposits");
    }

    @Test
    void ruleSetBudgetIncludesTheRootFallback() {
        List<PathRule> eight = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            eight.add(new PathRule("", largeTemplate("Large" + i), "blocks", i, true));
        }
        List<PathRule> withRoot = new ArrayList<>(eight);
        withRoot.add(root("/"));
        assertFalse(PathRuleStore.fitsBudget(withRoot),
                "a rule set must never exceed the per-packet string budget");

        List<PathRule> six = new ArrayList<>(eight.subList(0, 6));
        six.add(root("/"));
        assertTrue(PathRuleStore.fitsBudget(six));
    }

    @Test
    void wireTextNeverExceedsTheHardTransportLimitAndRoundTripsFields() {
        List<PathRule> rules = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            rules.add(new PathRule("r" + i, largeTemplate("Wire" + i), "blocks", i, i % 2 == 1));
        }
        rules.add(root("/"));
        String wire = PathRuleStore.wireText(rules);
        assertTrue(wire.length() <= PathRuleStore.MAX_WIRE_RULES);
        String[] lines = wire.split("\n");
        assertEquals("r0", lines[0].split("\t")[0]);
        assertEquals("0", lines[0].split("\t")[1]);
        assertEquals("0", lines[0].split("\t")[2]);
        assertEquals("blocks", lines[0].split("\t")[3]);
    }

    @Test
    void loadDropsRulesThatNoLongerFitTheBudget() {
        UUID player = UUID.randomUUID();
        PathRuleStore store = new PathRuleStore();
        List<PathRule> rules = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            rules.add(new PathRule("r" + i, largeTemplate("Saved" + i), "blocks", i, true));
        }
        rules.add(root("/"));
        store.setRulesForTest(player, rules);

        PathRuleStore loaded = PathRuleStore.loadForTest(store.save(new CompoundTag(), null), null);

        List<PathRule> surviving = loaded.rules(player);
        assertTrue(PathRuleStore.wireText(surviving).length() <= PathRuleStore.MAX_TOTAL_ENCODED_RULES);
        assertTrue(surviving.get(surviving.size() - 1).isRoot());
    }

    @Test
    void idsStayUniqueAcrossSavesAndDeletes() {
        UUID player = UUID.randomUUID();
        PathRuleStore store = new PathRuleStore();
        store.setRulesForTest(player, List.of(
                new PathRule("r1", template("One"), "blocks", 1, true),
                new PathRule("r2", template("Two"), "blocks", 2, true),
                root("/")));
        PathRuleStore loaded = PathRuleStore.loadForTest(store.save(new CompoundTag(), null), null);
        Set<String> ids = new HashSet<>();
        for (PathRule rule : loaded.rules(player)) {
            if (!rule.isRoot()) {
                assertTrue(ids.add(rule.id()));
            }
        }
    }

    private static PathRule root(String destination) {
        return new PathRule(PathRule.ROOT_ID, PathRuleStore.rootTemplate(), destination,
                PathRuleStore.ROOT_PRIORITY, true);
    }

    /** 单条规则接近但不超过单条上限的模板，用来压总预算。 */
    private static PathRuleTemplate largeTemplate(String name) {
        Set<String> tags = new java.util.LinkedHashSet<>();
        for (int i = 0; i < 32; i++) {
            tags.add("minecraft:" + "t".repeat(70) + "_" + i);
        }
        return new PathRuleTemplate(name, "", tags, Set.of(), Set.of(), Set.of(), false, false);
    }

    private static PathRuleTemplate template(String name) {
        return new PathRuleTemplate(name, "stone", Set.of("minecraft:stone"), Set.of("minecraft"),
                Set.of(), Set.of("stone"), false, false);
    }
}
