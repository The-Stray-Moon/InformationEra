package cc.sighs.informationera.server;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.PlayerDisk;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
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
    void tabModePicksTheMostSpecificCategoryTabRegardlessOfMapOrder() {
        Map<String, String> ascending = new LinkedHashMap<>();
        ascending.put("minecraft:building_blocks", "Building Blocks");
        ascending.put("minecraft:natural_blocks", "Natural Blocks");
        Map<String, String> descending = new LinkedHashMap<>();
        descending.put("minecraft:natural_blocks", "Natural Blocks");
        descending.put("minecraft:building_blocks", "Building Blocks");
        Map<String, Integer> sizes = Map.of("minecraft:building_blocks", 300,
                "minecraft:natural_blocks", 200);
        Set<String> categories = Set.of("minecraft:building_blocks", "minecraft:natural_blocks");

        assertEquals(List.of("Natural Blocks"),
                PathRuleRouter.categorySegments(PathRuleSpecial.tab(),
                        tabFacts("minecraft:stone", ascending, categories, sizes, true)));
        assertEquals(List.of("Natural Blocks"),
                PathRuleRouter.categorySegments(PathRuleSpecial.tab(),
                        tabFacts("minecraft:stone", descending, categories, sizes, true)));
    }

    @Test
    void tabModeBreaksSizeTiesByStableTabId() {
        Map<String, String> tabs = new LinkedHashMap<>();
        tabs.put("mymod:z_tab", "Zed");
        tabs.put("mymod:a_tab", "Alpha");
        Map<String, Integer> sizes = Map.of("mymod:z_tab", 10, "mymod:a_tab", 10);

        assertEquals(List.of("Alpha"),
                PathRuleRouter.categorySegments(PathRuleSpecial.tab(),
                        tabFacts("mymod:thing", tabs, tabs.keySet(), sizes, true)));
    }

    @Test
    void tabModeIgnoresTheSearchTabAndOtherNonCategoryTabs() {
        Map<String, String> tabs = new LinkedHashMap<>();
        tabs.put("minecraft:search", "Search Items");
        tabs.put("minecraft:spawn_eggs", "Spawn Eggs");
        Map<String, Integer> sizes = Map.of("minecraft:search", 1300, "minecraft:spawn_eggs", 70);

        assertEquals(List.of("Spawn Eggs"),
                PathRuleRouter.categorySegments(PathRuleSpecial.tab(),
                        tabFacts("minecraft:husk_spawn_egg", tabs, Set.of("minecraft:spawn_eggs"),
                                sizes, true)));
        assertEquals(List.of(),
                PathRuleRouter.categorySegments(PathRuleSpecial.tab(),
                        tabFacts("minecraft:husk_spawn_egg", tabs, Set.of(), sizes, true)));
    }

    @Test
    void tabModeWithoutAnyCategoryUsesTheNoCreativeTabFolder() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.tab(), true);
        PathRuleRouter.ItemFacts facts = tabFacts("minecraft:written_book",
                Map.of("minecraft:search", "Search Items"), Set.of(), Map.of(), true);

        String destination = PathRuleRouter.route(special, facts, disk, true);

        assertNotNull(destination);
        DiskFolder folder = disk.folder(destination);
        assertNotNull(folder);
        assertEquals(PathRuleRouter.NO_CREATIVE_TAB_FOLDER, folder.name());
        assertTrue(!DiskFolder.ROOT_ID.equals(destination), "an untabbed item must not land in the disk root");
    }

    @Test
    void tabModeWithoutAnyCategoryKeepsTheItemWhenCreationIsOff() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.tab(), true);
        PathRuleRouter.ItemFacts facts = tabFacts("minecraft:written_book", Map.of(), Set.of(),
                Map.of(), true);

        assertNull(PathRuleRouter.route(special, facts, disk, false));
        assertTrue(disk.childrenOf(DiskFolder.ROOT_ID).stream()
                .noneMatch(id -> PathRuleRouter.NO_CREATIVE_TAB_FOLDER.equals(disk.nameOf(id))));
    }

    @Test
    void tabModeWithoutAReadyIndexKeepsTheItemInsteadOfRoutingItToRoot() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.tab(), true);

        assertNull(PathRuleRouter.route(special,
                tabFacts("minecraft:iron_ingot", Map.of(), Set.of(), Map.of(), false), disk, true));
    }

    @Test
    void vanillaItemsFollowTheirActualCreativeMembershipToTheExpectedFolder() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.tab(), true);
        Map<String, Integer> sizes = Map.of("minecraft:ingredients", 400,
                "minecraft:building_blocks", 320, "minecraft:natural_blocks", 210,
                "minecraft:search", 1336);

        // Iron ingot: Ingredients + search.
        Map<String, String> ironTabs = new LinkedHashMap<>();
        ironTabs.put("minecraft:ingredients", "Ingredients");
        ironTabs.put("minecraft:search", "Search Items");
        assertEquals("Ingredients", folderName(disk,
                PathRuleRouter.route(special, tabFacts("minecraft:iron_ingot", ironTabs,
                        Set.of("minecraft:ingredients"), sizes, true), disk, true)));

        // Diamond: Ingredients + search.
        assertEquals("Ingredients", folderName(disk,
                PathRuleRouter.route(special, tabFacts("minecraft:diamond", ironTabs,
                        Set.of("minecraft:ingredients"), sizes, true), disk, true)));

        // Stone: Natural Blocks + Building Blocks + search; the most specific one wins.
        Map<String, String> stoneTabs = new LinkedHashMap<>();
        stoneTabs.put("minecraft:building_blocks", "Building Blocks");
        stoneTabs.put("minecraft:natural_blocks", "Natural Blocks");
        stoneTabs.put("minecraft:search", "Search Items");
        assertEquals("Natural Blocks", folderName(disk,
                PathRuleRouter.route(special, tabFacts("minecraft:stone", stoneTabs,
                        Set.of("minecraft:building_blocks", "minecraft:natural_blocks"), sizes, true),
                        disk, true)));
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
    void specialCategoryTreeUsesTheSelectedBaseInsteadOfTheRootFallbackDestination() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        String customRoot = create(disk, DiskFolder.ROOT_ID, "Custom Root");
        assertNotNull(customRoot);
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.MOD, true, true);

        String destination = PathRuleRouter.route(special,
                facts(Set.of(), "minecraft", Map.of(), "Stone"), disk, true);

        assertNotNull(destination);
        DiskFolder category = disk.folder(destination);
        assertNotNull(category);
        assertEquals("minecraft", category.name());
        DiskFolder auto = disk.folder(category.parentId());
        assertNotNull(auto);
        assertEquals(PathRuleRouter.AUTO_CATEGORIZATION_FOLDER, auto.name());
        assertEquals(DiskFolder.ROOT_ID, auto.parentId(),
                "the special base is the disk root, not the root fallback destination");
        assertTrue(disk.childrenOf(customRoot).isEmpty());
    }

    @Test
    void specialBaseWithoutTheAutoFolderStaysDirectlyUnderTheDiskRoot() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.MOD, true, false);

        String destination = PathRuleRouter.route(special,
                facts(Set.of(), "minecraft", Map.of(), "Stone"), disk, true);

        assertNotNull(destination);
        DiskFolder folder = disk.folder(destination);
        assertNotNull(folder);
        assertEquals("minecraft", folder.name());
        assertEquals(DiskFolder.ROOT_ID, folder.parentId());
    }

    @Test
    void missingAutoFolderFailsSafelyWhenCreationIsOff() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.MOD, true, true);

        assertNull(PathRuleRouter.route(special,
                facts(Set.of(), "minecraft", Map.of(), "Stone"), disk, false));

        String auto = create(disk, DiskFolder.ROOT_ID, PathRuleRouter.AUTO_CATEGORIZATION_FOLDER);
        assertNotNull(auto);
        PathRuleRouter.ItemFacts facts = facts(Set.of(), "minecraft", Map.of(), "Stone");
        String destination = PathRuleRouter.route(special, facts, disk, false);
        assertNull(destination, "the category folder itself still does not exist");

        String minecraft = create(disk, auto, "minecraft");
        assertNotNull(minecraft);
        assertEquals(minecraft, PathRuleRouter.route(special, facts, disk, false));
    }

    @Test
    void noCreativeTabFallbackFollowsTheSelectedSpecialBase() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.TAB, true, true);
        PathRuleRouter.ItemFacts facts = tabFacts("minecraft:written_book",
                Map.of("minecraft:search", "Search Items"), Set.of(), Map.of(), true);

        String destination = PathRuleRouter.route(special, facts, disk, true);

        assertNotNull(destination);
        DiskFolder fallback = disk.folder(destination);
        assertNotNull(fallback);
        assertEquals(PathRuleRouter.NO_CREATIVE_TAB_FOLDER, fallback.name());
        DiskFolder auto = disk.folder(fallback.parentId());
        assertNotNull(auto);
        assertEquals(PathRuleRouter.AUTO_CATEGORIZATION_FOLDER, auto.name());
        assertEquals(DiskFolder.ROOT_ID, auto.parentId());
    }

    @Test
    void routeWithoutACategoryValueUsesTheSelectedSpecialBase() {
        PlayerDisk disk = new PlayerDisk("Test Disk");
        PathRule special = PathRuleStore.specialRule(PathRuleSpecial.INITIAL, true, true);

        String destination = PathRuleRouter.route(special,
                facts(Set.of(), "minecraft", Map.of(), "123"), disk, true);

        assertNotNull(destination);
        DiskFolder auto = disk.folder(destination);
        assertNotNull(auto);
        assertEquals(PathRuleRouter.AUTO_CATEGORIZATION_FOLDER, auto.name());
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

    @Test
    void routingUsesOnlyTheDiskPassedForTheRule() {
        PlayerDisk card = new PlayerDisk("Card Disk");
        PlayerDisk backpack = new PlayerDisk("Backpack Disk");
        int cardChildren = card.childrenOf(DiskFolder.ROOT_ID).size();
        PathRule rule = new PathRule("r1", template("Blocks"), "f_deleted", 5, true,
                List.of("Nested", "Blocks"),
                cc.sighs.informationera.api.disk.DiskId.backpack(
                        java.util.UUID.fromString("66666666-7777-8888-9999-000000000000")).wire());

        String destination = PathRuleRouter.route(rule, null, backpack, true);

        assertNotNull(destination, "the rule must be resolved against its bound disk");
        assertNotNull(backpack.folder(destination));
        assertEquals(cardChildren, card.childrenOf(DiskFolder.ROOT_ID).size(),
                "routing one disk must never create folders on another");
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


    @Test
    void samePortablePathResolvesOnEachExecutingDisk() {
        PlayerDisk first = new PlayerDisk("First");
        PlayerDisk second = new PlayerDisk("Second");
        PathRule rule = PathRuleStore.portableUserRule("r1", template("Ores"),
                List.of("材料", "矿石"), 10, true);

        String firstTarget = PathRuleRouter.routePortable(rule, null, first, true);
        String secondTarget = PathRuleRouter.routePortable(rule, null, second, true);

        assertNotNull(firstTarget);
        assertNotNull(secondTarget);
        assertEquals("矿石", folderName(first, firstTarget));
        assertEquals("矿石", folderName(second, secondTarget));
        assertEquals(List.of("材料", "矿石"), PathRulePath.pathOf(first, firstTarget));
        assertEquals(List.of("材料", "矿石"), PathRulePath.pathOf(second, secondTarget));
    }
    private static PathRuleRouter.ItemFacts facts(Set<String> tags, String namespace,
                                                  Map<String, String> tabs, String name) {
        return new PathRuleRouter.ItemFacts(tags, namespace, tabs, name);
    }

    private static PathRuleRouter.ItemFacts tabFacts(String itemId, Map<String, String> tabs,
                                                     Set<String> categories, Map<String, Integer> sizes,
                                                     boolean ready) {
        return new PathRuleRouter.ItemFacts(itemId, Set.of(), "minecraft", tabs, categories, sizes, ready,
                "Test Item");
    }

    private static String folderName(PlayerDisk disk, String folderId) {
        DiskFolder folder = folderId == null ? null : disk.folder(folderId);
        return folder == null ? null : folder.name();
    }

    private static PathRuleTemplate template(String name) {
        return new PathRuleTemplate(name, "stone", Set.of(), Set.of(), Set.of(), Set.of(), false, false);
    }
}
