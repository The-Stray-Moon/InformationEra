package cc.sighs.informationera.server;

import cc.sighs.informationera.api.disk.DiskId;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleContainerStoreTest {

    private static PathRuleTemplate template(String name) {
        return new PathRuleTemplate(name, "stone", Set.of(), Set.of(), Set.of(), Set.of(), false, false);
    }

    private static PathRule rule(String id, String... path) {
        return PathRuleStore.portableUserRule(id, template("Rule " + (id.isEmpty() ? "new" : id)),
                List.of(path), 10, true);
    }

    @Test
    void chipAndDiskContainersHaveIndependentRevisionsAndRules() {
        PathRuleStore store = new PathRuleStore();
        String chip = RuleContainerKey.chip(UUID.randomUUID());
        String disk = RuleContainerKey.disk(DiskId.backpack(UUID.randomUUID()));

        assertTrue(store.initializeContainer(chip, PathRuleSpecial.TAG, true));
        int chipRevision = store.containerRevision(chip);
        PathRuleStore.ContainerState chipState = store.containerState(chip);
        assertTrue(store.saveContainer(chip, chip, chipState.revision(), true, true,
                List.of("Chip", "Ores"), true, PathRuleSpecial.TAG, true,
                List.of(rule("", "Chip", "Ores"))));
        int chipAfter = store.containerRevision(chip);
        assertTrue(chipAfter > chipRevision);

        assertTrue(store.saveContainer(disk, disk, 0, false, true,
                List.of("Disk"), false, "", false,
                List.of(rule("", "Disk", "Blocks"))));
        int diskAfter = store.containerRevision(disk);
        assertTrue(diskAfter > 0);
        assertEquals(chipAfter, store.containerRevision(chip),
                "saving a disk must not bump the chip revision");
        assertEquals("/Disk/Blocks", store.containerRules(disk).get(0).destination());
        assertFalse(store.containerAutomatic(disk));

        assertTrue(store.saveContainer(disk, disk, diskAfter, true, true,
                List.of(), false, "", false, List.of(rule("", "Disk"))));
        assertEquals(diskAfter + 1, store.containerRevision(disk));
        assertEquals(chipAfter, store.containerRevision(chip));
    }

    @Test
    void crossContainerSaveReassignsIdsAndKeepsTargetIndependent() {
        PathRuleStore store = new PathRuleStore();
        String source = RuleContainerKey.chip(UUID.randomUUID());
        String target = RuleContainerKey.disk(DiskId.backpack(UUID.randomUUID()));
        assertTrue(store.initializeContainer(source, PathRuleSpecial.MOD, false));

        assertTrue(store.saveContainer(target, target, 0, true, true, List.of(),
                false, "", false, List.of(rule("", "Existing"))));
        int targetRevision = store.containerRevision(target);
        String existingId = store.containerRules(target).get(0).id();

        PathRuleStore.ContainerState sourceState = store.containerState(source);
        assertTrue(store.saveContainer(target, source, targetRevision, true, true, List.of(),
                true, PathRuleSpecial.MOD, false,
                List.of(rule(existingId, "Cloned"))));
        List<PathRule> rules = store.containerRules(target);
        List<PathRule> users = rules.stream()
                .filter(rule -> !rule.isRoot() && !rule.isSpecial()).toList();
        assertEquals(1, users.size(), "save-as replaces the target rule set with the complete draft");
        assertNotEquals(existingId, users.get(0).id(),
                "cloned rule gets a fresh target-container id");
        assertEquals(sourceState.revision(), store.containerState(source).revision(),
                "source revision must not be changed by saving a clone");
    }

    @Test
    void sameContainerStillRejectsUnknownRuleIds() {
        PathRuleStore store = new PathRuleStore();
        String disk = RuleContainerKey.disk(DiskId.backpack(UUID.randomUUID()));
        assertTrue(store.saveContainer(disk, disk, 0, true, true, List.of(),
                false, "", false, List.of(rule("", "A"))));
        int revision = store.containerRevision(disk);
        assertFalse(store.saveContainer(disk, disk, revision, true, true, List.of(),
                false, "", false, List.of(rule("r999", "B"))));
        assertEquals(revision, store.containerRevision(disk));
    }

    @Test
    void blankChipCannotBeSavedButEmptyDiskCan() {
        PathRuleStore store = new PathRuleStore();
        String chip = RuleContainerKey.chip(UUID.randomUUID());
        String disk = RuleContainerKey.card(UUID.randomUUID());
        assertFalse(store.saveContainer(chip, chip, 0, true, true, List.of(),
                false, "", false, List.of()));
        assertEquals(0, store.containerRevision(chip));

        assertTrue(store.saveContainer(disk, disk, 0, true, true, List.of(),
                false, "", false, List.of()));
        PathRuleStore.ContainerState state = store.containerState(disk);
        assertEquals(1, state.rules().size());
        assertTrue(state.rules().get(0).isRoot());
        assertEquals("/", state.rules().get(0).destination());
    }

    @Test
    void portableRootPathIsCanonicalAndInvalidPathIsRejected() {
        PathRuleStore store = new PathRuleStore();
        String disk = RuleContainerKey.disk(DiskId.backpack(UUID.randomUUID()));
        assertTrue(store.saveContainer(disk, disk, 0, true, true,
                List.of("材料", "Ores"), false, "", false, List.of()));
        PathRule root = store.containerRules(disk).stream().filter(PathRule::isRoot).findFirst().orElseThrow();
        assertEquals("/材料/Ores", root.destination());
        assertEquals(List.of("材料", "Ores"), root.destinationPath());

        int revision = store.containerRevision(disk);
        assertFalse(store.saveContainer(disk, disk, revision, true, true,
                List.of("..", "Escape"), false, "", false, List.of()));
        assertEquals(revision, store.containerRevision(disk));
    }

    @Test
    void staleTargetRevisionIsRejectedWithoutChangingTheContainer() {
        PathRuleStore store = new PathRuleStore();
        String disk = RuleContainerKey.disk(DiskId.backpack(UUID.randomUUID()));
        assertTrue(store.saveContainer(disk, disk, 0, true, true, List.of(),
                false, "", false, List.of(rule("", "First"))));
        int revision = store.containerRevision(disk);
        List<PathRule> before = store.containerRules(disk);

        assertFalse(store.saveContainer(disk, disk, revision - 1, false, false,
                List.of("Lost"), false, "", false, List.of(rule("", "Stale"))));
        assertEquals(revision, store.containerRevision(disk));
        assertEquals(before, store.containerRules(disk));
    }
}
