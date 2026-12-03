package cc.sighs.informationera.client;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.server.PathRule;
import cc.sighs.informationera.server.PathRuleSpecial;
import cc.sighs.informationera.server.PathRuleStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleDraftModelTest {

    private static ExplorerFilterTemplate template(String name, String search) {
        return new ExplorerFilterTemplate(name, search, Set.of(), Set.of(), Set.of(), Set.of(), false, false);
    }

    private static PathRule serverRule(String id, String name, String destination, int priority, boolean enabled) {
        return PathRuleStore.portableUserRule(id, PathRuleDraftModel.serverTemplate(template(name, "stone")),
                List.of(destination), priority, enabled);
    }

    private static PathRule root(String destination) {
        return PathRuleStore.portableRootRule(List.of(destination));
    }

    private static PathRule special(String mode, boolean enabled) {
        return PathRuleStore.specialRule(mode, enabled);
    }

    private static PathRule special(String mode, boolean enabled, boolean autoFolder) {
        return PathRuleStore.specialRule(mode, enabled, autoFolder);
    }

    private static void load(PathRuleDraftModel model, UUID chip, boolean initialized, boolean automatic,
                             boolean autoCreate, int revision, String root, List<PathRule> rules) {
        model.load(chip, initialized, initialized ? PathRuleSpecial.TAG : "", automatic, autoCreate,
                revision, root, rules);
    }

    @Test
    void loadsServerRulesRootDestinationChipAndSwitches() {
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, chip, true, true, false, 4, "food", List.of(
                serverRule("r2", "Ores", "blocks", 5, true),
                serverRule("r1", "Logs", "blocks", 3, false),
                special(PathRuleSpecial.TAG, false),
                root("food")));

        assertEquals(2, model.size());
        assertEquals(chip, model.chipId());
        assertTrue(model.initialized());
        assertEquals(PathRuleSpecial.TAG, model.initMode());
        assertEquals("/food", model.rootDestination());
        assertTrue(model.automatic());
        assertFalse(model.autoCreateFolders());
        assertFalse(model.specialEnabled());
        assertEquals(4, model.revision());
        assertFalse(model.isDirty());
        assertEquals("r2", model.rule(0).id);
        assertFalse(model.rule(1).enabled);
    }

    @Test
    void uninitializedChipHasNoEditableUserRules() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, UUID.randomUUID(), false, false, true, 0, "/", List.of(root("/")));
        assertEquals(0, model.size());
        assertFalse(model.initialized());
        assertFalse(model.isDirty());
    }

    @Test
    void switchingChipClearsThePreviousDraftInsteadOfCarryingItOver() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, first, true, false, true, 1, "/", List.of(
                serverRule("r1", "First", "blocks", 1, true), special(PathRuleSpecial.TAG, true), root("/")));
        model.add(template("Unsaved", "dirt"), "blocks", 2);
        assertTrue(model.isDirty());

        PathRuleDraftModel.Sync sync = model.serverState(second, true, PathRuleSpecial.MOD, true, false, 8,
                "food", List.of(serverRule("r9", "Second", "food", 9, true),
                        special(PathRuleSpecial.MOD, true), root("food")), true);

        assertEquals(PathRuleDraftModel.Sync.RELOADED, sync);
        assertEquals(second, model.chipId());
        assertFalse(model.isDirty());
        assertEquals(1, model.size());
        assertEquals("Second", model.rule(0).template.name);
        assertTrue(model.automatic());
        assertFalse(model.autoCreateFolders());
    }

    @Test
    void addRequiresConditionsAndKeepsNewRuleUnidentified() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, UUID.randomUUID(), true, false, true, 0, "/", List.of(root("/")));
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

        assertTrue(model.move(1, 1));
        assertEquals("C", model.rule(1).template.name);
        assertEquals("B", model.rule(2).template.name);
        assertTrue(model.rule(1).priority > model.rule(2).priority);
        assertTrue(model.rule(0).priority > model.rule(1).priority);
    }

    @Test
    void undoAndRedoRestoreWholeSnapshotsIncludingSwitches() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.add(template("A", "stone"), "blocks", 10);
        model.add(template("B", "dirt"), "blocks", 5);
        model.setAutoCreateFolders(false);
        model.setSpecialEnabled(false);
        assertTrue(model.canUndo());

        assertTrue(model.undo());
        assertTrue(model.specialEnabled());
        assertFalse(model.autoCreateFolders());
        assertTrue(model.undo());
        assertTrue(model.autoCreateFolders());
        assertTrue(model.canRedo());

        assertTrue(model.redo());
        assertFalse(model.autoCreateFolders());
        assertTrue(model.specialEnabled());
    }

    @Test
    void setEnabledIsIdempotentAndUndoableForTheListCheckbox() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        model.add(template("A", "stone"), "blocks", 10);
        model.markSaved(0);
        assertFalse(model.canUndo());
        assertTrue(model.setEnabled(0, true), "selecting the current value is accepted");
        assertFalse(model.canUndo(), "a no-op selection must not add an undo step");

        assertTrue(model.setEnabled(0, false));
        assertFalse(model.rule(0).enabled);
        assertTrue(model.canUndo());
        assertTrue(model.undo());
        assertTrue(model.rule(0).enabled);
    }

    @Test
    void specialModeAndBaseAreLoadedFromTheServerSpecialRule() {
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, chip, true, false, true, 0, "/",
                List.of(special(PathRuleSpecial.INITIAL, true, true), root("/")));

        assertEquals(PathRuleSpecial.INITIAL, model.initMode());
        assertTrue(model.specialUseAutoCategorizationFolder());
        assertFalse(model.isDirty());
    }

    @Test
    void allFourSpecialModesCanBeSelectedInTheDraft() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, UUID.randomUUID(), true, false, true, 0, "/",
                List.of(special(PathRuleSpecial.TAG, true, false), root("/")));

        for (String mode : List.of(PathRuleSpecial.MOD, PathRuleSpecial.TAB,
                PathRuleSpecial.INITIAL, PathRuleSpecial.TAG)) {
            assertTrue(model.setSpecialMode(mode));
            assertEquals(mode, model.initMode());
        }
        assertFalse(model.setSpecialMode("not-a-mode"), "unknown modes are rejected");
        assertEquals(PathRuleSpecial.TAG, model.initMode());
    }

    @Test
    void specialModeAndBaseChangesSupportUndoRedoAndDirtySignature() {
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, chip, true, false, true, 0, "/",
                List.of(special(PathRuleSpecial.TAG, true, false), root("/")));
        String before = model.currentSignature();

        assertTrue(model.setSpecialMode(PathRuleSpecial.MOD));
        assertTrue(model.setSpecialUseAutoCategorizationFolder(true));
        assertEquals(PathRuleSpecial.MOD, model.initMode());
        assertTrue(model.specialUseAutoCategorizationFolder());
        assertNotEquals(before, model.currentSignature());
        assertTrue(model.isDirty());

        assertTrue(model.undo());
        assertFalse(model.specialUseAutoCategorizationFolder());
        assertTrue(model.redo());
        assertTrue(model.specialUseAutoCategorizationFolder());

        assertTrue(model.undo());
        assertTrue(model.undo());
        assertEquals(PathRuleSpecial.TAG, model.initMode());
        assertFalse(model.specialUseAutoCategorizationFolder());
        assertFalse(model.isDirty());
        assertTrue(model.canRedo());
    }

    @Test
    void acceptedEchoWithANewSpecialModeReloadsInsteadOfConflicting() {
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, chip, true, false, true, 1, "/",
                List.of(special(PathRuleSpecial.TAG, true, false), root("/")));
        model.setSpecialMode(PathRuleSpecial.MOD);
        model.setSpecialUseAutoCategorizationFolder(true);

        PathRuleDraftModel.Sync sync = model.serverState(chip, true, PathRuleSpecial.MOD,
                false, true, 2, "/",
                List.of(special(PathRuleSpecial.MOD, true, true), root("/")), true);

        assertEquals(PathRuleDraftModel.Sync.RELOADED, sync);
        assertFalse(model.isDirty());
        assertEquals(PathRuleSpecial.MOD, model.initMode());
        assertTrue(model.specialUseAutoCategorizationFolder());
    }

    @Test
    void deviceRootIdAndSlashAreTheSameBaseline() {
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, chip, true, false, true, 0, DiskFolder.ROOT_ID,
                List.of(root(DiskFolder.ROOT_ID)));

        assertFalse(model.isDirty());
        PathRuleDraftModel.Sync sync = model.serverState(chip, true, PathRuleSpecial.TAG, false, true, 0,
                DiskFolder.ROOT_ID, List.of(root(DiskFolder.ROOT_ID)), true);
        assertEquals(PathRuleDraftModel.Sync.RELOADED, sync);
        assertFalse(model.isDirty());
    }

    @Test
    void acceptedEchoAdoptsServerAssignedIdsAndClearsDirtyState() {
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, chip, true, false, true, 1, "/", List.of(root("/")));
        model.add(template("Blocks", "stone"), "blocks", 0);
        assertTrue(model.isDirty());

        PathRuleDraftModel.Sync sync = model.serverState(chip, true, PathRuleSpecial.TAG, false, true, 2, "/",
                List.of(serverRule("r1", "Blocks", "blocks", 0, true), special(PathRuleSpecial.TAG, true),
                        root("/")), true);

        assertEquals(PathRuleDraftModel.Sync.RELOADED, sync);
        assertFalse(model.isDirty());
        assertEquals("r1", model.rule(0).id);
        assertEquals(2, model.revision());
    }

    @Test
    void externalRevisionChangeKeepsDirtyDraftAndReportsConflict() {
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, chip, true, false, true, 1, "/",
                List.of(serverRule("r1", "Blocks", "blocks", 0, true), root("/")));
        model.add(template("New", "dirt"), "blocks", 1);

        PathRuleDraftModel.Sync sync = model.serverState(chip, true, PathRuleSpecial.TAG, false, true, 2, "/",
                List.of(serverRule("r1", "Blocks", "blocks", 0, true),
                        serverRule("r2", "Other", "food", 2, true), root("/")), true);

        assertEquals(PathRuleDraftModel.Sync.CONFLICT, sync);
        assertEquals(2, model.size());
        assertEquals("New", model.rule(1).template.name);
        assertTrue(model.isDirty());
    }

    @Test
    void rejectionEchoAtSameRevisionNeverOverwritesTheDraft() {
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, chip, true, false, true, 3, "/",
                List.of(serverRule("r1", "Blocks", "blocks", 0, true), root("/")));
        model.rule(0).destination = "food";
        model.updateTemplate(0, template("Blocks", "dirt"));

        PathRuleDraftModel.Sync sync = model.serverState(chip, true, PathRuleSpecial.TAG, false, true, 3, "/",
                List.of(serverRule("r1", "Blocks", "blocks", 0, true), root("/")), false);

        assertEquals(PathRuleDraftModel.Sync.IGNORED, sync);
        assertEquals("food", model.rule(0).destination);
        assertEquals("dirt", model.rule(0).template.search);
    }

    @Test
    void rootAndSpecialRulesAreNeverPartOfTheSubmittedUserRules() {
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, chip, true, false, true, 0, "food",
                List.of(serverRule("r1", "Blocks", "blocks", 0, true), special(PathRuleSpecial.MOD, true),
                        root("food")));
        model.setRootDestination("blocks", List.of("Blocks"));
        model.setDestination(0, "food", List.of("Food"));

        List<PathRule> submitted = model.toServerRules();
        assertEquals(1, submitted.size());
        assertEquals("r1", submitted.get(0).id());
        assertEquals("/Food", submitted.get(0).destination());
        assertEquals(List.of("Food"), submitted.get(0).destinationPath());
        assertEquals("/Blocks", model.rootDestination());
        assertEquals(List.of("Blocks"), model.rootDestinationPath());
        assertTrue(model.isDirty());
    }

    @Test
    void specialAndAutoCreateChangesArePartOfTheDirtySignature() {
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        load(model, chip, true, false, true, 0, "/",
                List.of(serverRule("r1", "Blocks", "blocks", 0, true), special(PathRuleSpecial.TAG, true),
                        root("/")));
        String before = model.currentSignature();

        assertTrue(model.toggleSpecialEnabled());
        assertNotEquals(before, model.currentSignature());
        assertTrue(model.setAutoCreateFolders(false));
        assertNotEquals(before, model.currentSignature());
        assertFalse(model.autoCreateFolders());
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

    @Test
    void portablePathIsPartOfTheDraftButDiskBrowseHintIsNot() {
        String bp = DiskId.backpack(UUID.fromString("44444444-5555-6666-7777-888888888888")).wire();
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        PathRule boundRoot = new PathRule(PathRule.ROOT_ID, PathRuleStore.rootTemplate(), "food",
                PathRuleStore.ROOT_PRIORITY, true, null, List.of("Food"), bp);
        PathRule boundSpecial = new PathRule(PathRule.SPECIAL_ID, PathRuleStore.specialTemplate(), "/",
                PathRuleStore.SPECIAL_PRIORITY, true,
                new PathRuleSpecial(PathRuleSpecial.TAG, false), List.of(), bp);
        PathRule bound = new PathRule("r1", PathRuleDraftModel.serverTemplate(template("Bound", "stone")),
                "blocks", 5, true, null, List.of("Blocks"), bp);
        load(model, chip, true, true, true, 3, "food",
                List.of(bound, boundSpecial, boundRoot));

        assertEquals(bp, model.rootDiskId());
        assertEquals(bp, model.specialDiskId());
        assertEquals(bp, model.rule(0).diskId);
        assertFalse(model.isDirty());
        assertEquals(bp, model.toServerRules().get(0).diskId());

        model.markSaved(3);
        model.setDestination(0, DiskId.CARD.wire(), "/Blocks", List.of("Blocks"));
        assertFalse(model.isDirty(), "disk browse hint is not part of the portable rule target");
        assertEquals(DiskId.CARD.wire(), model.rule(0).diskId);
        model.setDestination(0, bp, "/Other", List.of("Other"));
        assertTrue(model.isDirty(), "the portable path is the real target");
        assertTrue(model.undo());
        assertFalse(model.isDirty());

        assertTrue(model.setSpecialDisk(DiskId.CARD.wire()));
        assertFalse(model.isDirty(), "special disk browse hint is not persisted");

        model.setRootTarget(bp, "/Food", List.of("Food"));
        assertFalse(model.isDirty());
        model.setRootTarget(DiskId.CARD.wire(), "/Food", List.of("Food"));
        assertFalse(model.isDirty());
    }

    @Test
    void serverStateWithTheSameDiskContentIsNotTreatedAsDirtyOrConflicting() {
        String bp = DiskId.backpack(UUID.fromString("55555555-6666-7777-8888-999999999999")).wire();
        UUID chip = UUID.randomUUID();
        PathRuleDraftModel model = new PathRuleDraftModel();
        List<PathRule> rules = List.of(
                new PathRule("r1", PathRuleDraftModel.serverTemplate(template("Bound", "stone")),
                        "blocks", 5, true, null, List.of("Blocks"), bp),
                new PathRule(PathRule.SPECIAL_ID, PathRuleStore.specialTemplate(), "/",
                        PathRuleStore.SPECIAL_PRIORITY, true,
                        new PathRuleSpecial(PathRuleSpecial.TAG, false), List.of(), bp),
                new PathRule(PathRule.ROOT_ID, PathRuleStore.rootTemplate(), "/",
                        PathRuleStore.ROOT_PRIORITY, true, null, List.of(), bp));
        load(model, chip, true, false, true, 1, "/", rules);

        PathRuleDraftModel.Sync sync = model.serverState(chip, true, PathRuleSpecial.TAG,
                false, true, 2, "/", rules, true);

        assertEquals(PathRuleDraftModel.Sync.RELOADED, sync);
        assertEquals(bp, model.rule(0).diskId);
        assertFalse(model.isDirty());
    }

    @Test
    void newDocumentStartsBlankAndResetRemovesEveryDefaultRule() {
        PathRuleDraftModel model = new PathRuleDraftModel();
        assertFalse(model.hasDocument());
        assertEquals(0, model.size());
        assertFalse(model.isDirty());

        model.load(UUID.randomUUID(), true, PathRuleSpecial.TAG, false, true, 1,
                "/", List.of(root("/")));
        assertTrue(model.hasDocument());
        model.resetBlank();
        assertFalse(model.hasDocument());
        assertEquals(0, model.size());
        assertEquals("/", model.rootDestination());
    }
}
