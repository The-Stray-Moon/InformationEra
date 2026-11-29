package cc.sighs.informationera.client;

import cc.sighs.informationera.server.PathRule;
import cc.sighs.informationera.server.PathRuleStore;
import cc.sighs.informationera.server.PathRuleTemplate;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleDraftModelTest {

    private static ExplorerFilterTemplate template(String name, String search) {
        return new ExplorerFilterTemplate(name, search, Set.of(), Set.of(), Set.of(), Set.of(), false, false);
    }

    private static PathRule serverRule(String id, String name, String destination, int priority, boolean enabled) {
        return new PathRule(id, PathRuleDraftModel.serverTemplate(template(name, "stone")),
                destination, priority, enabled);
    }

    private static PathRule root(String destination) {
        return new PathRule(PathRule.ROOT_ID, PathRuleStore.rootTemplate(), destination,
                PathRuleStore.ROOT_PRIORITY, true);
    }

    @Test
    void loadsServerRulesAndRootDestination() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.load(true, 4, "food", List.of(
                serverRule("r2", "Ores", "blocks", 5, true),
                serverRule("r1", "Logs", "blocks", 3, false),
                root("food")));

        assertEquals(2, model.size());
        assertEquals("food", model.rootDestination());
        assertTrue(model.automatic());
        assertEquals(4, model.revision());
        assertFalse(model.isDirty());
        assertEquals("r2", model.rule(0).id);
        assertFalse(model.rule(1).enabled);
        assertFalse(model.isDirty());
    }

    @Test
    void addRequiresConditionsAndKeepsNewRuleUnidentified() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        assertFalse(model.add(template("Empty", ""), "blocks", 0));
        assertTrue(model.add(template("Blocks", "stone"), "blocks", 10));

        assertEquals(1, model.size());
        assertEquals("", model.rule(0).id);
        assertTrue(model.isDirty());
        assertTrue(model.toServerRules().get(0).id().isEmpty());
    }

    @Test
    void duplicateRemoveAndMoveKeepTheDraftConsistent() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.add(template("A", "stone"), "blocks", 30);
        model.add(template("B", "dirt"), "blocks", 20);
        model.add(template("C", "sand"), "blocks", 10);

        assertTrue(model.duplicate(0, "A copy"));
        assertEquals(4, model.size());
        assertEquals("A copy", model.rule(1).template.name);
        assertTrue(model.remove(1));
        assertEquals(3, model.size());
        assertEquals("B", model.rule(1).template.name);

        // B 与 C 交换后顺序仍须保持优先级降序，服务端排序不会把玩家刚移动的规则排回去。
        assertTrue(model.move(1, 1));
        assertEquals("C", model.rule(1).template.name);
        assertEquals("B", model.rule(2).template.name);
        assertTrue(model.rule(1).priority > model.rule(2).priority);
        assertTrue(model.rule(0).priority > model.rule(1).priority);
    }

    @Test
    void undoAndRedoRestoreWholeSnapshots() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.add(template("A", "stone"), "blocks", 10);
        model.add(template("B", "dirt"), "blocks", 5);
        assertTrue(model.canUndo());

        assertTrue(model.undo());
        assertEquals(1, model.size());
        assertEquals("A", model.rule(0).template.name);
        assertTrue(model.canRedo());

        assertTrue(model.redo());
        assertEquals(2, model.size());
        assertEquals("B", model.rule(1).template.name);
    }

    @Test
    void deviceRootIdAndSlashAreTheSameBaseline() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        // 服务端持久化的根目标是磁盘根 id，草稿统一显示成 "/"。
        model.load(false, 0, cc.sighs.informationera.disk.DiskFolder.ROOT_ID,
                List.of(root(cc.sighs.informationera.disk.DiskFolder.ROOT_ID)));
        assertFalse(model.isDirty());

        PathRuleDraftModel.Sync sync = model.serverState(false, 0,
                cc.sighs.informationera.disk.DiskFolder.ROOT_ID,
                List.of(root(cc.sighs.informationera.disk.DiskFolder.ROOT_ID)), true);

        assertEquals(PathRuleDraftModel.Sync.RELOADED, sync);
        assertFalse(model.isDirty());
    }

    @Test
    void acceptedEchoAdoptsServerAssignedIdsAndClearsDirtyState() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.load(false, 1, "/", List.of(root("/")));
        model.add(template("Blocks", "stone"), "blocks", 0);
        assertTrue(model.isDirty());

        PathRuleDraftModel.Sync sync = model.serverState(false, 2, "/", List.of(
                serverRule("r1", "Blocks", "blocks", 0, true), root("/")), true);

        assertEquals(PathRuleDraftModel.Sync.RELOADED, sync);
        assertFalse(model.isDirty());
        assertEquals("r1", model.rule(0).id);
        assertEquals(2, model.revision());
    }

    @Test
    void externalRevisionChangeKeepsDirtyDraftAndReportsConflict() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.load(false, 1, "/", List.of(serverRule("r1", "Blocks", "blocks", 0, true), root("/")));
        model.add(template("New", "dirt"), "blocks", 1);

        PathRuleDraftModel.Sync sync = model.serverState(false, 2, "/", List.of(
                serverRule("r1", "Blocks", "blocks", 0, true),
                serverRule("r2", "Other", "food", 2, true),
                root("/")), true);

        assertEquals(PathRuleDraftModel.Sync.CONFLICT, sync);
        assertEquals(2, model.size());
        assertEquals("New", model.rule(1).template.name);
        assertTrue(model.isDirty());
    }

    @Test
    void rejectionEchoAtSameRevisionNeverOverwritesTheDraft() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.load(false, 3, "/", List.of(serverRule("r1", "Blocks", "blocks", 0, true), root("/")));
        model.rule(0).destination = "food";
        model.updateTemplate(0, template("Blocks", "dirt"));

        PathRuleDraftModel.Sync sync = model.serverState(false, 3, "/", List.of(
                serverRule("r1", "Blocks", "blocks", 0, true), root("/")), false);

        assertEquals(PathRuleDraftModel.Sync.IGNORED, sync);
        assertEquals("food", model.rule(0).destination);
        assertEquals("dirt", model.rule(0).template.search);
    }

    @Test
    void rootFallbackIsNeverPartOfTheSubmittedUserRules() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.load(false, 0, "food", List.of(serverRule("r1", "Blocks", "blocks", 0, true), root("food")));
        model.setRootDestination("blocks");

        List<PathRule> submitted = model.toServerRules();
        assertEquals(1, submitted.size());
        assertEquals("r1", submitted.get(0).id());
        assertEquals("blocks", model.rootDestination());
        assertTrue(model.isDirty());
    }

    @Test
    void trackingDuplicatePriorityAndShadowing() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.add(template("A", "stone"), "blocks", 10);
        model.add(template("B", "stone"), "blocks", 5);
        model.add(template("C", "dirt"), "blocks", 10);

        assertTrue(model.hasDuplicatePriority(0));
        assertTrue(model.hasDuplicatePriority(2));
        assertFalse(model.hasDuplicatePriority(1));
        assertTrue(model.hasShadowingRule(1), "A has the same conditions and a higher priority");
        assertFalse(model.hasShadowingRule(0));

        model.toggleEnabled(0);
        assertFalse(model.hasShadowingRule(1), "a disabled rule cannot shadow another");
    }

    @Test
    void emptyDraftCanBeCreatedAndFilledLater() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        assertTrue(model.addEmpty("New rule", "blocks", 0));
        assertEquals(1, model.size());
        assertFalse(PathRuleDraftModel.hasCondition(model.rule(0).template));
        assertTrue(model.isDirty());

        model.updateTemplate(0, template("New rule", "stone"));
        assertTrue(PathRuleDraftModel.hasCondition(model.rule(0).template));
    }

    @Test
    void conditionSignatureOnlyChangesWithRealConditions() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.add(template("A", "stone"), "blocks", 10);
        String before = model.currentSignature();
        model.updateTemplate(0, template("Renamed", "stone"));
        assertNotEquals(before, model.currentSignature(), "the name is part of the snapshot");
        assertTrue(PathRuleDraftModel.hasCondition(model.rule(0).template));
    }
}
