package cc.sighs.informationera.server;

import cc.sighs.informationera.api.disk.DiskId;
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
    void unknownChipHasOnlyRootAndSafeDefaults() {
        PathRuleStore store = new PathRuleStore();
        UUID chip = UUID.randomUUID();

        PathRuleStore.ChipState state = store.state(chip);

        assertFalse(state.initialized());
        assertFalse(state.automatic());
        assertTrue(state.autoCreateFolders(), "automatic folder creation defaults on");
        assertEquals(1, state.rules().size());
        assertTrue(state.rules().get(0).isRoot());
    }

    @Test
    void initializationCreatesExactlyOneSpecialRuleAndIsIdempotent() {
        PathRuleStore store = new PathRuleStore();
        UUID chip = UUID.randomUUID();

        assertTrue(store.initializeChip(chip, PathRuleSpecial.TAG));
        int revision = store.revision(chip);
        assertTrue(store.initializeChip(chip, PathRuleSpecial.INITIAL));
        assertEquals(revision, store.revision(chip), "same-chip retry is idempotent");
        assertEquals(PathRuleSpecial.TAG, store.initMode(chip), "a retry does not rewrite the chosen mode");

        List<PathRule> rules = store.rules(chip);
        assertEquals(2, rules.size());
        assertTrue(rules.get(0).isSpecial());
        assertEquals(PathRuleSpecial.TAG, rules.get(0).special().mode());
        assertTrue(rules.get(1).isRoot());
        assertTrue(rules.get(1).isRoot() && rules.get(1).enabled());
    }

    @Test
    void chipsAreCompletelyIsolatedAcrossRulesSwitchesAndRevisions() {
        PathRuleStore store = new PathRuleStore();
        PlayerDisk disk = new PlayerDisk("Test Disk");
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        assertTrue(store.initializeChip(first, PathRuleSpecial.TAG));
        assertTrue(store.initializeChip(second, PathRuleSpecial.MOD));

        assertTrue(store.update(first, disk, true, false, store.revision(first), DiskFolder.ROOT_ID,
                List.of(), true, List.of(rule("", "First", "blocks", 10))));
        assertTrue(store.update(second, disk, false, true, store.revision(second), DiskFolder.ROOT_ID,
                List.of(), false, List.of(rule("", "Second", "food", 20))));

        PathRuleStore.ChipState firstState = store.state(first);
        PathRuleStore.ChipState secondState = store.state(second);
        assertTrue(firstState.automatic());
        assertFalse(firstState.autoCreateFolders());
        assertTrue(firstState.rules().stream().anyMatch(rule -> "First".equals(rule.template().name)));
        assertTrue(firstState.rules().stream().noneMatch(rule -> "Second".equals(rule.template().name)));
        assertFalse(secondState.automatic());
        assertTrue(secondState.autoCreateFolders());
        assertTrue(secondState.rules().stream().anyMatch(rule -> "Second".equals(rule.template().name)));
        assertTrue(secondState.rules().stream().noneMatch(rule -> "First".equals(rule.template().name)));
        assertTrue(firstState.revision() > 0);
        assertTrue(secondState.revision() > 0);
        // Switching back to the first chip returns its own full configuration.
        assertEquals(PathRuleSpecial.TAG, store.state(first).initMode());
        assertEquals(PathRuleSpecial.MOD, store.state(second).initMode());
    }

    @Test
    void specialRuleCanBeDisabledButCannotBeSubmittedAsAUserRule() {
        PathRuleStore store = new PathRuleStore();
        PlayerDisk disk = new PlayerDisk("Test Disk");
        UUID chip = UUID.randomUUID();
        store.initializeChip(chip, PathRuleSpecial.TAB);

        boolean saved = store.update(chip, disk, false, true, store.revision(chip), DiskFolder.ROOT_ID,
                List.of(), false, List.of());
        assertTrue(saved);
        PathRule special = store.rules(chip).stream().filter(PathRule::isSpecial).findFirst().orElseThrow();
        assertFalse(special.enabled());
        assertEquals(PathRuleStore.SPECIAL_PRIORITY, special.priority());
        assertEquals(DiskFolder.ROOT_ID, special.destination());

        PathRule fake = new PathRule(PathRule.SPECIAL_ID, template("Fake"), "blocks", 0, true,
                PathRuleSpecial.mod(), List.of());
        assertNull(PathRuleStore.validateRules(List.of(fake), Set.of(), passthrough()));
    }

    @Test
    void updateRejectsAStaleRevisionAndAnUninitializedChip() {
        PathRuleStore store = new PathRuleStore();
        PlayerDisk disk = new PlayerDisk("Test Disk");
        UUID chip = UUID.randomUUID();
        assertFalse(store.update(chip, disk, true, true, 0, DiskFolder.ROOT_ID, List.of(), true,
                List.of(rule("", "Nope", "blocks", 1))));

        store.initializeChip(chip, PathRuleSpecial.MOD);
        assertFalse(store.update(chip, disk, true, true, store.revision(chip) + 1, DiskFolder.ROOT_ID,
                List.of(), true, List.of(rule("", "Stale", "blocks", 1))));
        assertTrue(store.update(chip, disk, true, true, store.revision(chip), DiskFolder.ROOT_ID,
                List.of(), true, List.of(rule("", "Fresh", "blocks", 1))));
    }

    @Test
    void saveAndLoadKeepChipIdentityModesSwitchesPathsAndSpecialRule() {
        PathRuleStore store = new PathRuleStore();
        PlayerDisk disk = new PlayerDisk("Test Disk");
        UUID chip = UUID.randomUUID();
        store.initializeChip(chip, PathRuleSpecial.INITIAL);
        String blocks = folderId(disk, "Blocks");
        assertNotNull(blocks);

        assertTrue(store.update(chip, disk, true, false, store.revision(chip), blocks,
                List.of("Blocks"), false, List.of(new PathRule("", template("Blocks"), blocks, 5, true,
                        List.of("Blocks")))));

        PathRuleStore loaded = PathRuleStore.loadForTest(store.save(new CompoundTag(), null), null);

        PathRuleStore.ChipState state = loaded.state(chip);
        assertTrue(state.initialized());
        assertEquals(PathRuleSpecial.INITIAL, state.initMode());
        assertTrue(state.automatic());
        assertFalse(state.autoCreateFolders());
        assertEquals(store.revision(chip), state.revision());
        assertEquals(3, state.rules().size());
        PathRule root = state.rules().get(state.rules().size() - 1);
        assertTrue(root.isRoot());
        assertEquals(blocks, root.destination());
        assertEquals(List.of("Blocks"), root.destinationPath());
        PathRule special = state.rules().get(1);
        assertTrue(special.isSpecial());
        assertFalse(special.enabled());
    }

    @Test
    void saveAndLoadKeepPerRuleAndFixedRuleDisks() {
        PathRuleStore store = new PathRuleStore();
        UUID chip = UUID.randomUUID();
        PlayerDisk card = new PlayerDisk("Card Disk");
        PlayerDisk backpack = new PlayerDisk("Backpack Disk");
        String cardBlocks = DiskFolder.BLOCKS_ID;
        String backpackBlocks = DiskFolder.BLOCKS_ID;
        String bp = DiskId.backpack(UUID.fromString("22222222-3333-4444-5555-666666666666")).wire();
        store.initializeChip(chip, PathRuleSpecial.TAG);

        java.util.function.Function<String, PlayerDisk> disks = diskId ->
                bp.equals(diskId) ? backpack : card;
        assertTrue(store.update(chip, disks, true, false, store.revision(chip), bp,
                backpackBlocks, List.of("Blocks"), true, PathRuleSpecial.MOD, true, bp, List.of(
                        new PathRule("", template("Backpack"), backpackBlocks, 5, true,
                                List.of("Blocks"), bp),
                        new PathRule("", template("Card"), cardBlocks, 4, true,
                                List.of("Blocks"), DiskId.CARD.wire()))));

        PathRuleStore loaded = PathRuleStore.loadForTest(store.save(new CompoundTag(), null), null);
        List<PathRule> rules = loaded.rules(chip);
        PathRule root = rules.get(rules.size() - 1);
        assertEquals(bp, root.diskId());
        assertEquals(backpackBlocks, root.destination());
        PathRule special = rules.stream().filter(PathRule::isSpecial).findFirst().orElseThrow();
        assertEquals(bp, special.diskId());
        assertEquals(bp, rules.stream().filter(rule -> "Backpack".equals(rule.template().name))
                .findFirst().orElseThrow().diskId());
        assertEquals(DiskId.CARD.wire(),
                rules.stream().filter(rule -> "Card".equals(rule.template().name))
                        .findFirst().orElseThrow().diskId());
    }

    @Test
    void unavailableDiskRejectsUserTargetsAndNeverRedirectsTheRoot() {
        PathRuleStore store = new PathRuleStore();
        UUID chip = UUID.randomUUID();
        PlayerDisk card = new PlayerDisk("Card Disk");
        String cardBlocks = DiskFolder.BLOCKS_ID;
        String bp = DiskId.backpack(UUID.fromString("33333333-4444-5555-6666-777777777777")).wire();
        store.initializeChip(chip, PathRuleSpecial.TAG);

        java.util.function.Function<String, PlayerDisk> onlyCard = diskId ->
                bp.equals(diskId) ? null : card;
        assertFalse(store.update(chip, onlyCard, true, true, store.revision(chip), bp,
                DiskFolder.ROOT_ID, List.of(), true, PathRuleSpecial.TAG, false, bp,
                List.of(new PathRule("", template("Wrong disk"), cardBlocks, 5, true,
                        List.of("Blocks"), bp))),
                "a rule whose bound disk is unavailable must be rejected, not resolved against the card");

        assertTrue(store.update(chip, onlyCard, true, true, store.revision(chip), bp,
                "f_missing", List.of("Missing"), true, PathRuleSpecial.TAG, false, bp, List.of()));
        PathRule root = store.rules(chip).get(store.rules(chip).size() - 1);
        assertEquals(bp, root.diskId(), "the root fallback keeps its binding instead of moving to the card");
        assertEquals(DiskFolder.ROOT_ID, root.destination(),
                "an unavailable root target resets to that disk's root");

        PathRule bound = new PathRule("r1", template("Bound"), "f_deleted", 5, true,
                List.of("Kept"), bp);
        store.setRulesForTest(chip, List.of(bound, PathRuleStore.rootRule(bp,
                DiskFolder.ROOT_ID, List.of())));
        assertFalse(store.fillPaths(chip, onlyCard));
        PathRule after = store.rules(chip).stream()
                .filter(rule -> "Bound".equals(rule.template().name)).findFirst().orElseThrow();
        assertEquals(bp, after.diskId());
        assertEquals("f_deleted", after.destination());
        assertEquals(List.of("Kept"), after.destinationPath());
    }

    @Test
    void aDifferentChipDoesNotSeeTheFirstChipsSavedRules() {
        PathRuleStore store = new PathRuleStore();
        PlayerDisk disk = new PlayerDisk("Test Disk");
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        store.initializeChip(first, PathRuleSpecial.TAG);
        store.initializeChip(second, PathRuleSpecial.MOD);
        store.update(first, disk, true, true, store.revision(first), DiskFolder.ROOT_ID, List.of(),
                true, List.of(rule("", "OnlyFirst", "blocks", 1)));

        PathRuleStore reloaded = PathRuleStore.loadForTest(store.save(new CompoundTag(), null), null);

        assertTrue(reloaded.rules(first).stream()
                .anyMatch(rule -> "OnlyFirst".equals(rule.template().name)));
        assertTrue(reloaded.rules(second).stream()
                .noneMatch(rule -> "OnlyFirst".equals(rule.template().name)));
        assertFalse(reloaded.automatic(second));
    }

    @Test
    void legacyPlayerRulesMigrateOnlyOnceToTheFirstChip() {
        PathRuleStore store = new PathRuleStore();
        UUID player = UUID.randomUUID();
        store.setLegacyForTest(player, true, List.of(
                rule("r4", "Legacy", "food", 7),
                new PathRule(PathRule.ROOT_ID, PathRuleStore.rootTemplate(), "blocks",
                        PathRuleStore.ROOT_PRIORITY, true, null, List.of("Blocks"))));

        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        store.migrateLegacy(first, player);
        store.migrateLegacy(second, player);

        PathRuleStore.ChipState firstState = store.state(first);
        assertTrue(firstState.automatic());
        assertFalse(firstState.initialized(), "legacy rules are preserved but the chip still asks for a mode");
        assertTrue(firstState.rules().stream().anyMatch(rule -> "Legacy".equals(rule.template().name)));
        assertEquals("r4", firstState.rules().get(0).id());
        assertEquals(2, firstState.rules().size(), "migrated rules plus root, no fake special rule");
        assertFalse(store.hasLegacyForTest(player));
        assertEquals(1, store.state(second).rules().size(), "second chip starts empty");
        assertFalse(store.automatic(second));
    }

    @Test
    void validationRejectsTemplatesWithoutConditionsAndReservedIds() {
        PathRuleTemplate empty = new PathRuleTemplate("Everything", "", Set.of(), Set.of(), Set.of(), Set.of(),
                false, false);
        assertNull(PathRuleStore.validateRules(List.of(new PathRule("", empty, "blocks", 0, true)),
                Set.of(), passthrough()));
        assertNull(PathRuleStore.validateRules(List.of(new PathRule(PathRule.ROOT_ID, template("Fake root"),
                "blocks", 0, true)), Set.of(), passthrough()));
        assertNull(PathRuleStore.validateRules(List.of(new PathRule(PathRule.SPECIAL_ID, template("Fake special"),
                "blocks", 0, true)), Set.of(), passthrough()));
        assertNull(PathRuleStore.validateRules(List.of(rule("../bad", "Bad", "blocks", 0)), Set.of("../bad"),
                passthrough()));
    }

    @Test
    void validationRejectsBlankNamesOutOfRangePrioritiesAndUnknownOrDuplicateIds() {
        assertNull(PathRuleStore.validateRules(List.of(new PathRule("",
                new PathRuleTemplate("", "stone", Set.of(), Set.of(), Set.of(), Set.of(), false, false),
                "blocks", 0, true)), Set.of(), passthrough()));
        assertNull(PathRuleStore.validateRules(List.of(rule("", "Over", "blocks", 10001)), Set.of(),
                passthrough()));
        assertNull(PathRuleStore.validateRules(List.of(rule("", "Under", "blocks", -10001)), Set.of(),
                passthrough()));
        assertNull(PathRuleStore.validateRules(List.of(rule("r9", "Unknown", "blocks", 0)),
                Set.of("r1", "r2"), passthrough()));
        assertNull(PathRuleStore.validateRules(List.of(rule("", "Blank", "", 0)), Set.of(),
                (destination, path) -> new PathRulePath.Target("", List.of("A"))));
        assertNull(PathRuleStore.validateRules(List.of(
                rule("r1", "A", "blocks", 0), rule("r1", "B", "blocks", 1)),
                Set.of("r1"), passthrough()));
    }

    @Test
    void validationAcceptsKnownAndBlankIdsAndUsesTheResolvedPath() {
        List<PathRule> accepted = PathRuleStore.validateRules(List.of(
                new PathRule("r1", template("Known"), "blocks", 4, true, List.of("stale")),
                new PathRule("", template("New"), "missing", 4, true, List.of("A", "B"))),
                Set.of("r1"), (destination, path) -> "missing".equals(destination)
                        ? new PathRulePath.Target("missing", List.of("A", "B"))
                        : new PathRulePath.Target(destination, List.of("Blocks")));
        assertNotNull(accepted);
        assertEquals(2, accepted.size());
        assertEquals("r1", accepted.get(0).id());
        assertEquals(List.of("Blocks"), accepted.get(0).destinationPath());
        assertEquals("", accepted.get(1).id());
        assertEquals(List.of("A", "B"), accepted.get(1).destinationPath());
    }

    @Test
    void targetResolutionAcceptsMissingSafePathsAndRejectsUnsafeTargets() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRulePath.Target existing = PathRuleStore.resolveTarget(disk, DiskFolder.BLOCKS_ID,
                List.of("stale"));
        assertNotNull(existing);
        assertEquals(DiskFolder.BLOCKS_ID, existing.folderId());
        assertEquals(List.of("Blocks"), existing.path(), "existing folder path is server-canonical");

        PathRulePath.Target missing = PathRuleStore.resolveTarget(disk, "f_missing", List.of("A", "B"));
        assertNotNull(missing, "a missing target keeps its safe recovery path so the rule can fail at runtime");
        assertEquals("f_missing", missing.folderId());
        assertEquals(List.of("A", "B"), missing.path());

        assertNull(PathRuleStore.resolveTarget(disk, "f_missing", List.of("..")),
                "traversal is never stored");
        assertNull(PathRuleStore.resolveTarget(disk, "f_missing", List.of("Recycle Bin")),
                "the recycle bin name is never a target");
        assertNull(PathRuleStore.resolveTarget(disk, DiskFolder.RECYCLE_ID, List.of("Bin")));
        assertNull(PathRuleStore.resolveTarget(disk, DiskFolder.HOST_ID, List.of("Host")));

        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Gone").isOk());
        String gone = folderId(disk, "Gone");
        assertNotNull(gone);
        assertTrue(disk.toRecycleBin(List.of(gone)).isOk());
        assertNull(PathRuleStore.resolveTarget(disk, gone, List.of("Gone")),
                "an existing recycled target is rejected instead of being recreated elsewhere");
    }

    @Test
    void missingTargetsCanBeSavedAndFailAtRuntimeWhenCreationIsOff() {
        PathRuleStore store = new PathRuleStore();
        PlayerDisk disk = new PlayerDisk("Test Disk");
        UUID chip = UUID.randomUUID();
        store.initializeChip(chip, PathRuleSpecial.TAG);
        PathRule missing = new PathRule("", template("Missing"), "f_deleted", 4, true, List.of("A", "B"));

        assertTrue(store.update(chip, disk, true, false, store.revision(chip), DiskFolder.ROOT_ID,
                List.of(), true, List.of(missing)));

        PathRule stored = store.rules(chip).get(0);
        assertEquals("f_deleted", stored.destination());
        assertEquals(List.of("A", "B"), stored.destinationPath());
        assertNull(PathRuleRouter.route(stored, null, disk, false),
                "with auto-create off the rule must not create or pick another folder");
        assertNotNull(PathRuleRouter.route(stored, null, disk, true),
                "with auto-create on the same stored rule recreates the path");
    }

    @Test
    void initializationKeepsSpecialAndRootEvenWhenLegacyRulesExceedTheBudget() {
        PathRuleStore store = new PathRuleStore();
        UUID chip = UUID.randomUUID();
        List<PathRule> huge = new ArrayList<>();
        for (int i = 0; i < PathRuleStore.MAX_RULES; i++) {
            huge.add(new PathRule("r" + i, largeTemplate("Huge" + i), "blocks", i, true));
        }
        huge.add(PathRuleStore.rootRule(DiskFolder.ROOT_ID, List.of()));
        store.setRulesForTest(chip, huge);

        assertTrue(store.initializeChip(chip, PathRuleSpecial.TAG));
        List<PathRule> rules = store.rules(chip);
        assertTrue(rules.stream().anyMatch(PathRule::isSpecial), "the fixed special rule is never dropped");
        assertTrue(rules.get(rules.size() - 1).isRoot(), "the fixed fallback is never dropped");
        assertTrue(PathRuleStore.fitsBudget(rules));
    }

    @Test
    void specialAndRootPrioritiesBoundUserRules() {
        PathRuleStore store = new PathRuleStore();
        PlayerDisk disk = new PlayerDisk("Test Disk");
        UUID chip = UUID.randomUUID();
        store.initializeChip(chip, PathRuleSpecial.MOD);
        assertEquals(PathRuleStore.SPECIAL_PRIORITY, -PathRuleStore.MAX_PRIORITY);
        assertEquals(PathRuleStore.ROOT_PRIORITY, -PathRuleStore.MAX_PRIORITY - 1);

        assertTrue(store.update(chip, disk, false, true, store.revision(chip), DiskFolder.ROOT_ID,
                List.of(), true, List.of(rule("", "Tie", "blocks", PathRuleStore.SPECIAL_PRIORITY))));

        List<PathRule> rules = store.rules(chip);
        assertEquals(3, rules.size());
        assertEquals("Tie", rules.get(0).template().name, "a user rule ties before the special rule");
        assertTrue(rules.get(1).isSpecial());
        assertTrue(rules.get(2).isRoot());
        assertTrue(rules.get(1).priority() > rules.get(2).priority());
    }

    @Test
    void rootDestinationFallsBackToRootInsteadOfBlockingSave() {
        PathRuleStore store = new PathRuleStore();
        PlayerDisk disk = new PlayerDisk("Test Disk");
        UUID chip = UUID.randomUUID();
        store.initializeChip(chip, PathRuleSpecial.TAG);

        assertTrue(store.update(chip, disk, false, false, store.revision(chip), "f_missing",
                List.of(), true, List.of()));
        PathRule root = store.rules(chip).get(store.rules(chip).size() - 1);
        assertTrue(root.isRoot());
        assertEquals(DiskFolder.ROOT_ID, root.destination());
    }

    @Test
    void usableFolderRejectsTheRecycleBinTree() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        assertTrue(disk.createFolder(DiskFolder.ROOT_ID, "Tmp").isOk());
        String id = folderId(disk, "Tmp");
        assertNotNull(id);
        assertTrue(PathRuleStore.isUsableFolder(disk, DiskFolder.ROOT_ID));
        assertTrue(PathRuleStore.isUsableFolder(disk, id));
        assertFalse(PathRuleStore.isUsableFolder(disk, DiskFolder.RECYCLE_ID));
        assertTrue(disk.toRecycleBin(List.of(id)).isOk());
        assertFalse(PathRuleStore.isUsableFolder(disk, id),
                "a recycled folder must not receive automatic deposits");
    }

    @Test
    void ruleSetBudgetIncludesSpecialAndRoot() {
        List<PathRule> eight = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            eight.add(new PathRule("", largeTemplate("Large" + i), "blocks", i, true));
        }
        List<PathRule> withFixed = new ArrayList<>(eight);
        withFixed.add(PathRuleStore.specialRule(PathRuleSpecial.TAG, true));
        withFixed.add(PathRuleStore.rootRule(DiskFolder.ROOT_ID, List.of()));
        assertFalse(PathRuleStore.fitsBudget(withFixed),
                "a rule set must never exceed the per-packet string budget");

        List<PathRule> six = new ArrayList<>(eight.subList(0, 6));
        six.add(PathRuleStore.specialRule(PathRuleSpecial.TAG, true));
        six.add(PathRuleStore.rootRule(DiskFolder.ROOT_ID, List.of()));
        assertTrue(PathRuleStore.fitsBudget(six));
    }

    @Test
    void wireTextNeverExceedsTheHardTransportLimitAndRoundTripsEveryField() {
        List<PathRule> rules = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            rules.add(new PathRule("r" + i, largeTemplate("Wire" + i), "blocks", i, i % 2 == 1,
                    List.of("Blocks", "Sub")));
        }
        rules.add(PathRuleStore.specialRule(PathRuleSpecial.TAB, true, true));
        rules.add(PathRuleStore.rootRule("blocks", List.of("Blocks")));
        String wire = PathRuleStore.wireText(rules);
        assertTrue(wire.length() <= PathRuleStore.MAX_WIRE_RULES);
        String[] lines = wire.split("\n");
        String[] first = lines[0].split("\t", 8);
        assertEquals("r0", first[0]);
        assertEquals("0", first[1]);
        assertEquals("0", first[2]);
        assertEquals("blocks", first[3]);
        assertEquals(List.of("Blocks", "Sub"), PathRulePath.decode(first[4]));
        assertEquals("", first[5]);
        assertEquals("card", first[7]);
        String[] special = lines[lines.length - 2].split("\t", 8);
        assertEquals(PathRule.SPECIAL_ID, special[0]);
        assertEquals(PathRuleSpecial.TAB, PathRuleSpecial.decode(special[5]).mode());
        assertTrue(PathRuleSpecial.decode(special[5]).useAutoCategorizationFolder());
        String[] root = lines[lines.length - 1].split("\t", 8);
        assertEquals(PathRule.ROOT_ID, root[0]);
        assertEquals(List.of("Blocks"), PathRulePath.decode(root[4]));
    }

    @Test
    void loadDropsRulesThatAreNoLongerSafe() {
        UUID chip = UUID.randomUUID();
        CompoundTag chipTag = new CompoundTag();
        chipTag.putBoolean("initialized", true);
        chipTag.putString("initMode", PathRuleSpecial.MOD);
        chipTag.putInt("count", 4);
        chipTag.put("r0", validRule("r1", "Blocks", "blocks", 1));
        chipTag.put("r1", validRule("r2", "Bin", "recyclebin", 2));
        CompoundTag special = new CompoundTag();
        special.putString("id", PathRule.SPECIAL_ID);
        special.putString("special", PathRuleSpecial.MOD);
        special.putBoolean("enabled", true);
        chipTag.put("r2", special);
        CompoundTag root = new CompoundTag();
        root.putString("id", PathRule.ROOT_ID);
        root.putString("destination", "food");
        root.putString("path", PathRulePath.encode(List.of("Food")));
        chipTag.put("r3", root);
        CompoundTag chips = new CompoundTag();
        chips.put(chip.toString(), chipTag);
        CompoundTag saved = new CompoundTag();
        saved.putInt("version", 2);
        saved.put("chips", chips);

        PathRuleStore loaded = PathRuleStore.loadForTest(saved, null);

        List<PathRule> rules = loaded.rules(chip);
        assertEquals(3, rules.size());
        assertEquals("Blocks", rules.get(0).template().name);
        assertTrue(rules.get(1).isSpecial());
        assertTrue(rules.get(2).isRoot());
        assertEquals("food", rules.get(2).destination());
        assertEquals(PathRuleStore.rootTemplate().encode(), rules.get(2).template().encode(),
                "root template is server-owned");
        assertTrue(loaded.initialized(chip));
    }

    @Test
    void loadAssignsIdsToLegacyRowsAndAppendsRoot() {
        UUID player = UUID.randomUUID();
        CompoundTag entry = new CompoundTag();
        entry.putBoolean("automatic", true);
        entry.putInt("count", 3);
        for (int i = 0; i < 2; i++) {
            CompoundTag item = new CompoundTag();
            item.putString("template", template("Legacy" + i).encode());
            item.putString("destination", "blocks");
            item.putInt("priority", i);
            entry.put("r" + i, item);
        }
        CompoundTag root = new CompoundTag();
        root.putString("id", PathRule.ROOT_ID);
        root.putString("destination", "food");
        root.putString("path", PathRulePath.encode(List.of("Food")));
        entry.put("r2", root);
        CompoundTag all = new CompoundTag();
        all.put(player.toString(), entry);
        CompoundTag saved = new CompoundTag();
        saved.put("players", all);

        PathRuleStore loaded = PathRuleStore.loadForTest(saved, null);
        UUID chip = UUID.randomUUID();
        loaded.migrateLegacy(chip, player);

        PathRuleStore.ChipState state = loaded.state(chip);
        assertTrue(state.automatic());
        assertFalse(state.initialized());
        assertEquals(3, state.rules().size());
        assertFalse(state.rules().get(0).id().isBlank());
        assertFalse(state.rules().get(1).id().isBlank());
        assertEquals("food", state.rules().get(2).destination());
        assertEquals(List.of("Food"), state.rules().get(2).destinationPath());
        assertFalse(loaded.hasLegacyForTest(player));
    }

    @Test
    void idsStayUniqueAcrossSavesAndDeletes() {
        UUID chip = UUID.randomUUID();
        PathRuleStore store = new PathRuleStore();
        store.initializeChip(chip, PathRuleSpecial.TAG);
        store.setRulesForTest(chip, List.of(
                new PathRule("r1", template("One"), "blocks", 1, true),
                new PathRule("r2", template("Two"), "blocks", 2, true),
                PathRuleStore.rootRule(DiskFolder.ROOT_ID, List.of())));
        PathRuleStore loaded = PathRuleStore.loadForTest(store.save(new CompoundTag(), null), null);
        Set<String> ids = new HashSet<>();
        for (PathRule rule : loaded.rules(chip)) {
            if (!rule.isRoot() && !rule.isSpecial()) {
                assertTrue(ids.add(rule.id()));
            }
        }
    }

    @Test
    void initializationStoresTheSpecialCategoryBaseAndRetriesKeepIt() {
        PathRuleStore store = new PathRuleStore();
        UUID chip = UUID.randomUUID();

        assertTrue(store.initializeChip(chip, PathRuleSpecial.TAG, true));
        PathRuleStore.ChipState state = store.state(chip);
        assertTrue(state.specialUseAutoCategorizationFolder());
        PathRule special = rulesOf(state).stream().filter(PathRule::isSpecial).findFirst().orElseThrow();
        assertEquals(PathRuleSpecial.TAG, special.special().mode());
        assertTrue(special.special().useAutoCategorizationFolder());
        assertEquals("tag:auto", special.special().encode());
        assertTrue(PathRuleSpecial.decode("tag:auto").useAutoCategorizationFolder());

        int revision = store.revision(chip);
        assertTrue(store.initializeChip(chip, PathRuleSpecial.MOD, false),
                "same-chip retry remains idempotent");
        assertEquals(revision, store.revision(chip));
        assertTrue(store.state(chip).specialUseAutoCategorizationFolder(),
                "a retry cannot rewrite the confirmed base");
        assertEquals(PathRuleSpecial.TAG, store.initMode(chip));
    }

    @Test
    void updateCanSwitchSpecialModeAndBaseAndSurvivesReload() {
        PathRuleStore store = new PathRuleStore();
        PlayerDisk disk = new PlayerDisk("Test Disk");
        UUID chip = UUID.randomUUID();
        store.initializeChip(chip, PathRuleSpecial.TAG, false);
        int before = store.revision(chip);

        assertTrue(store.update(chip, disk, true, true, before, DiskFolder.ROOT_ID, List.of(),
                true, PathRuleSpecial.INITIAL, true, List.of()));
        assertTrue(store.revision(chip) > before);
        PathRuleStore.ChipState state = store.state(chip);
        assertEquals(PathRuleSpecial.INITIAL, state.initMode());
        assertTrue(state.specialUseAutoCategorizationFolder());
        PathRule special = rulesOf(state).stream().filter(PathRule::isSpecial).findFirst().orElseThrow();
        assertEquals(PathRuleSpecial.INITIAL, special.special().mode());
        assertTrue(special.special().useAutoCategorizationFolder());
        assertEquals(DiskFolder.ROOT_ID, special.destination(),
                "the special base is always the disk root, never rootDestination");

        PathRuleStore loaded = PathRuleStore.loadForTest(store.save(new CompoundTag(), null), null);
        PathRuleStore.ChipState reloaded = loaded.state(chip);
        assertEquals(PathRuleSpecial.INITIAL, reloaded.initMode());
        assertTrue(reloaded.specialUseAutoCategorizationFolder());
        assertTrue(loaded.specialUseAutoCategorizationFolder(chip));
    }

    @Test
    void legacySpecialEncodingKeepsTheOriginalRootBase() {
        UUID chip = UUID.randomUUID();
        CompoundTag chipTag = new CompoundTag();
        chipTag.putBoolean("initialized", true);
        chipTag.putString("initMode", PathRuleSpecial.TAB);
        chipTag.putInt("count", 2);
        CompoundTag special = new CompoundTag();
        special.putString("id", PathRule.SPECIAL_ID);
        special.putString("special", PathRuleSpecial.TAB);
        special.putBoolean("enabled", true);
        chipTag.put("r0", special);
        CompoundTag root = new CompoundTag();
        root.putString("id", PathRule.ROOT_ID);
        root.putString("destination", "food");
        chipTag.put("r1", root);
        CompoundTag chips = new CompoundTag();
        chips.put(chip.toString(), chipTag);
        CompoundTag saved = new CompoundTag();
        saved.putInt("version", 2);
        saved.put("chips", chips);

        PathRuleStore loaded = PathRuleStore.loadForTest(saved, null);

        assertFalse(loaded.specialUseAutoCategorizationFolder(chip),
                "old chips keep categories directly under the disk root");
        PathRule specialRule = loaded.rules(chip).stream()
                .filter(PathRule::isSpecial).findFirst().orElseThrow();
        assertFalse(specialRule.special().useAutoCategorizationFolder());
        assertEquals(DiskFolder.ROOT_ID, specialRule.destination());
    }

    @Test
    void updateRejectsAnUnknownSpecialModeWithoutChangingTheChip() {
        PathRuleStore store = new PathRuleStore();
        PlayerDisk disk = new PlayerDisk("Test Disk");
        UUID chip = UUID.randomUUID();
        store.initializeChip(chip, PathRuleSpecial.TAG, true);
        int revision = store.revision(chip);

        assertFalse(store.update(chip, disk, true, true, revision, DiskFolder.ROOT_ID, List.of(),
                true, "unknown", false, List.of()));
        assertEquals(revision, store.revision(chip));
        assertTrue(store.specialUseAutoCategorizationFolder(chip));
    }

    private static List<PathRule> rulesOf(PathRuleStore.ChipState state) {
        return state.rules();
    }

    private static PathRuleStore.TargetResolver passthrough() {
        return (destination, path) -> new PathRulePath.Target(destination, path);
    }

    private static PathRule rule(String id, String name, String destination, int priority) {
        return new PathRule(id, template(name), destination, priority, true);
    }

    private static CompoundTag validRule(String id, String name, String destination, int priority) {
        CompoundTag item = new CompoundTag();
        item.putString("id", id);
        item.putBoolean("enabled", true);
        item.putString("template", template(name).encode());
        item.putString("destination", destination);
        item.putInt("priority", priority);
        return item;
    }

    private static String folderId(PlayerDisk disk, String name) {
        for (DiskFolder folder : disk.allFolders()) {
            if (name.equals(folder.name())) {
                return folder.id();
            }
        }
        return null;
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
