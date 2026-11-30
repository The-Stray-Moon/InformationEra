package cc.sighs.informationera.server;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.PlayerDisk;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathRuleRouterTest {

    @Test
    void tagModeUsesTheDeepestTagAsAFolderPath() {
        List<String> segments = PathRuleRouter.categorySegments(PathRuleSpecial.tag(),
                facts(Set.of("minecraft:stone", "c:ores", "c:ores/iron"), "minecraft",
                        Map.of(), "Iron Ore"));

        assertEquals(List.of("c", "ores", "iron"), segments);
    }

    @Test
    void modModeUsesTheRegistryNamespace() {
        assertEquals(List.of("create"),
                PathRuleRouter.categorySegments(PathRuleSpecial.mod(),
                        facts(Set.of(), "create", Map.of(), "Cogwheel")));
    }

    @Test
    void creativeTabModeUsesTheDisplayNameAndFallsBackToTheTabId() {
        List<String> named = PathRuleRouter.categorySegments(PathRuleSpecial.tab(),
                facts(Set.of(), "minecraft", Map.of("minecraft:building_blocks", "Building Blocks"),
                        "Stone"));
        assertEquals(List.of("Building Blocks"), named);

        List<String> unnamed = PathRuleRouter.categorySegments(PathRuleSpecial.tab(),
                facts(Set.of(), "minecraft", Map.of("mymod:machines/power", ""), "Generator"));
        assertEquals(List.of("mymod", "machines", "power"), unnamed);
    }

    @Test
    void initialModeUsesLatinAndPinyinInitialsAndFallsBackWhenThereIsNoLetter() {
        assertEquals(List.of("A"),
                PathRuleRouter.categorySegments(PathRuleSpecial.initial(),
                        facts(Set.of(), "minecraft", Map.of(), "Apple")));
        assertEquals(List.of("S"),
                PathRuleRouter.categorySegments(PathRuleSpecial.initial(),
                        facts(Set.of(), "minecraft", Map.of(), "石头")));
        assertEquals(List.of("H"),
                PathRuleRouter.categorySegments(PathRuleSpecial.initial(),
                        facts(Set.of(), "minecraft", Map.of(), "红石")));
        assertEquals(List.of(),
                PathRuleRouter.categorySegments(PathRuleSpecial.initial(),
                        facts(Set.of(), "minecraft", Map.of(), "123")));
        assertEquals(List.of(),
                PathRuleRouter.categorySegments(PathRuleSpecial.initial(),
                        facts(Set.of(), "minecraft", Map.of(), "")));
    }

    @Test
    void pinyinInitialStripsFormattingAndHandlesLatinDiacritics() {
        assertEquals("S", PinyinInitial.firstLetter("§6石头"));
        assertEquals("E", PinyinInitial.firstLetter("Épée"));
        assertEquals("", PinyinInitial.firstLetter("123"));
        assertEquals("", PinyinInitial.firstLetter(""));
    }

    @Test
    void dynamicRouteCreatesNestedCategoryFoldersWhenEnabled() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.mod(), true);

        String destination = PathRuleRouter.route(special,
                facts(Set.of(), "minecraft", Map.of(), "Stone"), disk, true);

        assertNotNull(destination);
        DiskFolder folder = disk.folder(destination);
        assertNotNull(folder);
        assertEquals("minecraft", folder.name());
        assertEquals(DiskFolder.ROOT_ID, folder.parentId());
    }

    @Test
    void dynamicRouteLeavesTheItemWhenTheFolderIsMissingAndCreationIsOff() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.mod(), true);

        assertNull(PathRuleRouter.route(special,
                facts(Set.of(), "minecraft", Map.of(), "Stone"), disk, false));

        String minecraft = create(disk, DiskFolder.ROOT_ID, "minecraft");
        assertNotNull(minecraft);
        assertEquals(minecraft, PathRuleRouter.route(special,
                facts(Set.of(), "minecraft", Map.of(), "Stone"), disk, false));
    }

    @Test
    void routeWithoutACategoryValueFallsBackToTheBaseDestination() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.initial(), true);

        String destination = PathRuleRouter.route(special,
                facts(Set.of(), "minecraft", Map.of(), "123"), disk, false);

        assertEquals(DiskFolder.ROOT_ID, destination);
    }

    @Test
    void explicitMissingDestinationIsRecreatedFromItsSafePath() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule rule = new PathRule("", template("Missing"), "f_deleted", 0, true, List.of("A", "B"));

        assertNull(PathRuleRouter.route(rule, null, disk, false));
        String destination = PathRuleRouter.route(rule, null, disk, true);
        assertNotNull(destination);
        DiskFolder created = disk.folder(destination);
        assertNotNull(created);
        assertEquals("B", created.name());
        DiskFolder parent = disk.folder(created.parentId());
        assertNotNull(parent);
        assertEquals("A", parent.name());
    }

    @Test
    void sameNameFolderIsReusedInsteadOfDuplicated() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        String first = create(disk, DiskFolder.ROOT_ID, "Iron");
        assertNotNull(first);
        int before = disk.childrenOf(DiskFolder.ROOT_ID).size();

        String again = PathRuleRouter.ensurePath(disk, DiskFolder.ROOT_ID, List.of("iron"), true);

        assertEquals(first, again);
        assertEquals(before, disk.childrenOf(DiskFolder.ROOT_ID).size());
    }

    @Test
    void unsafePathsAndTheRecycleBinAreNeverCreated() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        assertNull(PathRuleRouter.ensurePath(disk, DiskFolder.ROOT_ID, List.of(".."), true));
        assertNull(PathRuleRouter.ensurePath(disk, DiskFolder.ROOT_ID, List.of("."), true));
        assertNull(PathRuleRouter.ensurePath(disk, DiskFolder.ROOT_ID, List.of("A", "..", "B"), true));
        assertNull(PathRuleRouter.ensurePath(disk, DiskFolder.ROOT_ID, List.of("Recycle Bin"), true));
        assertNull(PathRuleRouter.ensurePath(disk, DiskFolder.ROOT_ID, List.of("bad/name"), true));
        assertTrue(disk.childrenOf(DiskFolder.ROOT_ID).stream()
                .noneMatch(id -> "A".equals(disk.nameOf(id))));
    }

    @Test
    void tooDeepFolderChainsFailSafely() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        String cursor = DiskFolder.ROOT_ID;
        for (int i = 0; i < DiskFolder.MAX_DEPTH - 1; i++) {
            String created = create(disk, cursor, "D" + i);
            assertNotNull(created, "layer " + i);
            cursor = created;
        }
        assertNull(PathRuleRouter.ensurePath(disk, cursor, List.of("TooDeep"), true));
    }

    @Test
    void pathCodecRejectsTraversalAndRoundTripsUnicodeNames() {
        assertEquals(List.of(), PathRulePath.sanitize(List.of()));
        assertEquals(List.of("石头", "A B"), PathRulePath.sanitize(List.of(" 石头 ", "A B")));
        assertNull(PathRulePath.sanitize(List.of("..")));
        assertNull(PathRulePath.sanitize(List.of("a/b")));
        List<String> encoded = PathRulePath.decode(PathRulePath.encode(List.of("石头", "A B")));
        assertEquals(List.of("石头", "A B"), encoded);
    }

    @Test
    void folderCreationCanBeRolledBackWithTheDiskSnapshot() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PlayerDisk.Snapshot before = disk.snapshot();
        assertNotNull(PathRuleRouter.ensurePath(disk, DiskFolder.ROOT_ID, List.of("A", "B"), true));
        assertNotNull(PathRuleRouter.findChildFolder(disk, DiskFolder.ROOT_ID, "A"));

        disk.restore(before);

        assertNull(PathRuleRouter.findChildFolder(disk, DiskFolder.ROOT_ID, "A"));
        assertNull(PathRuleRouter.ensurePath(disk, DiskFolder.ROOT_ID, List.of("A"), false));
    }

    private static String create(PlayerDisk disk, String parent, String name) {
        if (!disk.createFolder(parent, name).isOk()) {
            return null;
        }
        for (String child : disk.childrenOf(parent)) {
            DiskFolder folder = disk.folder(child);
            if (folder != null && name.equals(folder.name())) {
                return child;
            }
        }
        return null;
    }

    private static PathRuleRouter.ItemFacts facts(Set<String> tags, String namespace,
                                                  Map<String, String> tabs, String name) {
        return new PathRuleRouter.ItemFacts(tags, namespace, tabs, name);
    }

    private static PathRuleTemplate template(String name) {
        return new PathRuleTemplate(name, "stone", Set.of(), Set.of(), Set.of(), Set.of(), false, false);
    }
}
