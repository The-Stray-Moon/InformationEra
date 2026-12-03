package cc.sighs.informationera.server;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 特殊规则的实际路由：把物品事实映射成确定性的类别路径，并在目标磁盘上安全解析/创建目录。
 *
 * <p>四种模式：
 * <ul>
 *   <li>{@code tag}：在物品的全部标签中选「层级最深、再按字典序」的一个作为主标签，
 *       例如 {@code c:ores/iron} → {@code c/ores/iron}；</li>
 *   <li>{@code mod}：物品注册 id 的命名空间；</li>
 *   <li>{@code tab}：物品所属的**创造分类页**中「收录物品最少、再按稳定 tab id 排序」的一个，
 *       例如铁锭 → {@code Ingredients}。搜索页/快捷栏等非分类页永远不参与，避免把物品
 *       倒进「搜索物品」这种伪类别；同一物品出现在多个分类页时取最具体的那一页，
 *       结果与索引遍历顺序无关；</li>
 *   <li>{@code initial}：名称首字母，CJK 名称按 ICU 拼音首字母；没有字母时回落到默认目标。</li>
 * </ul>
 *
 * <p>特殊规则的分类树基准固定为磁盘根；{@link PathRuleSpecial#useAutoCategorizationFolder()}
 * 为 true 时先解析/创建 {@value #AUTO_CATEGORIZATION_FOLDER} 文件夹，再在其下生成类别树。
 * 根兜底规则的 {@code destination} 不参与特殊规则，避免两种目标语义混淆。
 *
 * <p>创造标签页数据可能拿不到（索引还没建好、物品确实不在任何分类页）。这两种情况都不再
 * 静默落进根目录：索引未就绪时让物品留在物品栏并记录诊断；物品不在任何分类页时进入
 * 当前特殊基准下的 {@value #NO_CREATIVE_TAB_FOLDER} 专用文件夹（自动建目录关闭时同样
 * 留在物品栏）。
 *
 * <p>自动建目录关闭时只接受已经存在的同名文件夹；任何一段缺失都让规则不命中，物品留在
 * 玩家物品栏。自动建目录开启时逐层创建/复用同名文件夹，单个创建失败（文件同名、超过深度）
 * 也让规则安全失败，绝不在未确认目标存在时入库。
 */
public final class PathRuleRouter {

    /** 没有任何创造分类页归属的物品的专用文件夹名；固定英文，避免随服务端语言改名。 */
    public static final String NO_CREATIVE_TAB_FOLDER = "No Creative Tab";
    /**
     * 特殊规则可选的分类树根文件夹名；固定英文，避免语言切换后旧目录读不出来。
     * 无论玩家如何设置根兜底规则的目标，分类树都只从磁盘根开始计算。
     */
    public static final String AUTO_CATEGORIZATION_FOLDER = "Auto Categorization";

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long TAB_DIAGNOSTIC_INTERVAL_MS = 10_000L;
    private static final int MAX_LOGGED_UNTABBED_ITEMS = 512;
    private static final Set<String> LOGGED_UNTABBED_ITEMS = ConcurrentHashMap.newKeySet();
    private static volatile long lastTabMissingLogAt;

    /** 从物品提取的稳定事实；纯函数分类只依赖这些值，便于单元测试。 */
    public record ItemFacts(String itemId, Set<String> tags, String namespace,
                            Map<String, String> creativeTabs, Set<String> creativeCategoryTabs,
                            Map<String, Integer> creativeTabSizes, boolean creativeTabIndexReady,
                            String displayName) {
        public ItemFacts {
            itemId = itemId == null ? "" : itemId;
            tags = tags == null ? Set.of() : Set.copyOf(tags);
            namespace = namespace == null ? "" : namespace;
            creativeTabs = creativeTabs == null ? Map.of() : Map.copyOf(creativeTabs);
            creativeCategoryTabs = creativeCategoryTabs == null ? Set.of() : Set.copyOf(creativeCategoryTabs);
            creativeTabSizes = creativeTabSizes == null ? Map.of() : Map.copyOf(creativeTabSizes);
            displayName = displayName == null ? "" : displayName;
        }

        /**
         * 不带分类页/索引大小信息的旧构造：把全部标签页当作分类页、索引视为可用。
         * 只用于不经过服务端索引的调用方与测试。
         */
        public ItemFacts(Set<String> tags, String namespace, Map<String, String> creativeTabs,
                         String displayName) {
            this("", tags, namespace, creativeTabs, creativeTabs == null ? Set.of() : creativeTabs.keySet(),
                    Map.of(), true, displayName);
        }
    }

    private PathRuleRouter() {
    }

    /** 物品 → 分类路径；返回空列表表示没有分类值，应落到规则默认目标。 */
    public static List<String> categorySegments(PathRuleSpecial special, ItemFacts facts) {
        if (special == null || facts == null) {
            return List.of();
        }
        return switch (special.mode()) {
            case PathRuleSpecial.TAG -> tagSegments(facts.tags());
            case PathRuleSpecial.MOD -> modSegments(facts.namespace());
            case PathRuleSpecial.TAB -> tabSegments(facts);
            case PathRuleSpecial.INITIAL -> initialSegments(facts.displayName());
            default -> List.of();
        };
    }

    private static List<String> tagSegments(Set<String> tags) {
        String best = null;
        int bestDepth = -1;
        for (String tag : tags) {
            List<String> segments = splitTag(tag);
            if (segments == null || segments.isEmpty()) {
                continue;
            }
            if (segments.size() > bestDepth
                    || (segments.size() == bestDepth && (best == null || tag.compareTo(best) < 0))) {
                best = tag;
                bestDepth = segments.size();
            }
        }
        return best == null ? List.of() : splitTag(best);
    }

    private static List<String> splitTag(String tag) {
        if (tag == null || tag.isBlank()) {
            return null;
        }
        String namespace;
        String path;
        int colon = tag.indexOf(':');
        if (colon < 0) {
            namespace = "tags";
            path = tag;
        } else {
            namespace = tag.substring(0, colon);
            path = tag.substring(colon + 1);
        }
        List<String> segments = new ArrayList<>();
        String ns = PathRulePath.sanitizeSegment(namespace);
        if (ns == null) {
            return null;
        }
        segments.add(ns);
        if (path != null) {
            for (String part : path.split("/", -1)) {
                String segment = PathRulePath.sanitizeSegment(part);
                if (segment == null) {
                    return null;
                }
                segments.add(segment);
            }
        }
        return segments.isEmpty() ? null : List.copyOf(segments);
    }

    private static List<String> modSegments(String namespace) {
        String segment = PathRulePath.sanitizeSegment(namespace);
        return segment == null ? List.of() : List.of(segment);
    }

    private static List<String> tabSegments(ItemFacts facts) {
        Map<String, String> tabs = facts.creativeTabs();
        if (tabs == null || tabs.isEmpty()) {
            return List.of();
        }
        Set<String> categoryTabs = facts.creativeCategoryTabs();
        List<String> ids = new ArrayList<>();
        for (String id : tabs.keySet()) {
            if (categoryTabs.contains(id)) {
                ids.add(id);
            }
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        // 多标签页时取「收录物品最少」的分类页：它最能描述这个物品本身，而不是把所有物品
        // 都塞进同一个宽泛页；数量相同时按稳定 tab id 排序，保证跨会话、跨遍历顺序一致。
        ids.sort((left, right) -> {
            int leftSize = facts.creativeTabSizes().getOrDefault(left, Integer.MAX_VALUE);
            int rightSize = facts.creativeTabSizes().getOrDefault(right, Integer.MAX_VALUE);
            if (leftSize != rightSize) {
                return Integer.compare(leftSize, rightSize);
            }
            return left.compareTo(right);
        });
        for (String id : ids) {
            String name = PathRulePath.sanitizeSegment(tabs.get(id));
            if (name != null) {
                return List.of(name);
            }
            List<String> fromId = splitTag(id);
            if (fromId != null && !fromId.isEmpty()) {
                return fromId;
            }
        }
        return List.of();
    }

    private static List<String> initialSegments(String displayName) {
        String letter = PinyinInitial.firstLetter(displayName);
        return letter.isEmpty() ? List.of() : List.of(letter);
    }

    /**
     * 解析规则的默认目标：id 仍有效就沿用（重命名/移动不影响）；id 失效且自动建目录开启时，
     * 按保存的名称链从根逐层重建；根兜底在名称链不可用时仍回落到磁盘根。
     */
    public static String resolveBase(PathRule rule, PlayerDisk disk, boolean autoCreate) {
        if (rule == null || disk == null) {
            return null;
        }
        String destination = rule.destination();
        if (PathRuleStore.isUsableFolder(disk, destination)) {
            return destination;
        }
        if (disk.isFolder(destination)) {
            // 目标存在但位于回收站树中：不重建、不投递，根兜底回落到磁盘根。
            return rule.isRoot() ? DiskFolder.ROOT_ID : null;
        }
        if (destination != null && !destination.isBlank() && disk.exists(destination)) {
            // 目标是文件而不是文件夹。
            return rule.isRoot() ? DiskFolder.ROOT_ID : null;
        }
        if (!autoCreate) {
            return rule.isRoot() ? DiskFolder.ROOT_ID : null;
        }
        List<String> path = PathRulePath.sanitize(rule.destinationPath());
        if (path == null) {
            path = List.of();
        }
        if (!path.isEmpty()) {
            String recreated = ensurePath(disk, DiskFolder.ROOT_ID, path, true);
            if (recreated != null) {
                return recreated;
            }
        }
        return rule.isRoot() ? DiskFolder.ROOT_ID : null;
    }

    /**
     * 可移植规则：目标只相对**执行磁盘**的根解析，不读取旧 folderId/磁盘绑定。
     * 自动建目录关闭时缺失目录返回 null；根兜底与旧语义一致，可回落到执行磁盘根。
     */
    public static String routePortable(PathRule rule, ItemFacts facts, PlayerDisk disk, boolean autoCreate) {
        if (rule == null || disk == null) {
            return null;
        }
        if (rule.isSpecial()) {
            String base = specialBase(rule.special(), disk, autoCreate);
            if (base == null) {
                return null;
            }
            List<String> category = categorySegments(rule.special(), facts);
            if (category == null || category.isEmpty()) {
                if (PathRuleSpecial.TAB.equals(rule.special().mode())) {
                    return tabFallback(facts, disk, base, autoCreate);
                }
                return base;
            }
            return ensurePath(disk, base, category, autoCreate);
        }
        List<String> path = PathRulePath.sanitize(rule.destinationPath());
        if (path == null) {
            return null;
        }
        if (path.isEmpty()) {
            return DiskFolder.ROOT_ID;
        }
        String resolved = ensurePath(disk, DiskFolder.ROOT_ID, path, autoCreate);
        if (resolved == null && rule.isRoot()) {
            return DiskFolder.ROOT_ID;
        }
        return resolved;
    }

    /**
     * 旧规则/旧调用：目标仍按绑定磁盘与 folderId 解析。
     */
    public static String route(PathRule rule, ItemFacts facts, PlayerDisk disk, boolean autoCreate) {
        if (rule == null || disk == null) {
            return null;
        }
        if (rule.isSpecial()) {
            // 特殊规则的分类树基准永远是磁盘根（可再追加自动归类文件夹），绝不使用根兜底的
            // rootDestination：两者语义不同，混用会让玩家改兜底目标时意外搬动整棵分类树。
            String base = specialBase(rule.special(), disk, autoCreate);
            if (base == null) {
                return null;
            }
            List<String> category = categorySegments(rule.special(), facts);
            if (category == null || category.isEmpty()) {
                if (PathRuleSpecial.TAB.equals(rule.special().mode())) {
                    return tabFallback(facts, disk, base, autoCreate);
                }
                return base;
            }
            return ensurePath(disk, base, category, autoCreate);
        }
        return resolveBase(rule, disk, autoCreate);
    }

    /**
     * 特殊规则的分类树基准：固定磁盘根；勾选自动归类文件夹时追加该层。
     * 自动建目录关闭且该层不存在时返回 null，让物品留在物品栏，而不是退回磁盘根。
     */
    public static String specialBase(PathRuleSpecial special, PlayerDisk disk, boolean autoCreate) {
        if (disk == null) {
            return null;
        }
        if (special == null || !special.useAutoCategorizationFolder()) {
            return DiskFolder.ROOT_ID;
        }
        return ensurePath(disk, DiskFolder.ROOT_ID, List.of(AUTO_CATEGORIZATION_FOLDER), autoCreate);
    }

    /**
     * 创造标签页分类拿不到类别值时的兜底：
     * <ul>
     *   <li>索引还没建好：返回 null 让物品留在物品栏，并记录诊断——不把数据缺失当成根目录；</li>
     *   <li>物品确实不属于任何分类页：放进 {@value #NO_CREATIVE_TAB_FOLDER} 专用文件夹；
     *       自动建目录关闭时同样返回 null，物品留在物品栏。</li>
     * </ul>
     */
    private static String tabFallback(ItemFacts facts, PlayerDisk disk, String base, boolean autoCreate) {
        String itemId = facts == null ? "" : facts.itemId();
        if (facts == null || !facts.creativeTabIndexReady()) {
            logTabIndexMissing(itemId);
            return null;
        }
        logUntabbed(itemId);
        return ensurePath(disk, base, List.of(NO_CREATIVE_TAB_FOLDER), autoCreate);
    }

    /** 索引未就绪的诊断按固定间隔节流，避免每个到货物品刷一行。 */
    private static void logTabIndexMissing(String itemId) {
        long now = System.currentTimeMillis();
        if (now - lastTabMissingLogAt < TAB_DIAGNOSTIC_INTERVAL_MS) {
            return;
        }
        lastTabMissingLogAt = now;
        LOGGER.warn("Creative tab index is not ready; keeping item {} in the inventory instead of routing it to root",
                itemId.isBlank() ? "?" : itemId);
    }

    /** 每个没有分类页的物品只记一次（有上限），既不静默也不刷屏。 */
    private static void logUntabbed(String itemId) {
        if (itemId.isBlank() || LOGGED_UNTABBED_ITEMS.size() >= MAX_LOGGED_UNTABBED_ITEMS) {
            return;
        }
        if (LOGGED_UNTABBED_ITEMS.add(itemId)) {
            LOGGER.info("Item {} is not in any creative category tab; routing it to folder '{}'",
                    itemId, NO_CREATIVE_TAB_FOLDER);
        }
    }

    /** 从某个已存在的基准文件夹开始逐层解析/创建；关闭创建时任何缺失都返回 null。 */
    public static String ensurePath(PlayerDisk disk, String baseId, List<String> segments, boolean create) {
        if (disk == null) {
            return null;
        }
        String current = baseId == null || baseId.isBlank() ? DiskFolder.ROOT_ID : baseId;
        if (!PathRuleStore.isUsableFolder(disk, current)) {
            return null;
        }
        List<String> safe = PathRulePath.sanitize(segments);
        if (safe == null) {
            return null;
        }
        for (String segment : safe) {
            String child = findChildFolder(disk, current, segment);
            if (child == null) {
                if (!create) {
                    return null;
                }
                OpResult created = disk.createFolder(current, segment);
                if (!created.isOk()) {
                    // 同名文件、深度上限或其它失败：不猜测、不换名，安全失败。
                    return null;
                }
                child = findChildFolder(disk, current, segment);
                if (child == null) {
                    return null;
                }
            }
            current = child;
        }
        return current;
    }

    /** 同名目录冲突时复用已有普通文件夹；跳过回收站与回收站内条目。 */
    public static String findChildFolder(PlayerDisk disk, String parentId, String name) {
        if (disk == null || parentId == null || name == null) {
            return null;
        }
        for (String child : disk.childrenOf(parentId)) {
            if (DiskFolder.RECYCLE_ID.equals(child) || disk.isUnderRecycleBin(child)) {
                continue;
            }
            if (!disk.isFolder(child)) {
                continue;
            }
            DiskFolder folder = disk.folder(child);
            if (folder != null && folder.name().equalsIgnoreCase(name)) {
                return child;
            }
        }
        return null;
    }

    /** 服务器真实物品栈 → 分类事实；标签/创造标签页读取失败时按没有对应值处理。 */
    public static ItemFacts factsOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (itemId == null) {
            return null;
        }
        Set<String> tags = new LinkedHashSet<>();
        try {
            stack.getTags().forEach(tag -> tags.add(tag.location().toString()));
        } catch (RuntimeException brokenTags) {
            // 坏组件/未绑定标签：当作没有标签，安全落到默认目标。
        }
        Map<String, String> tabs = new LinkedHashMap<>(PathRuleMatcher.tabsOf(itemId));
        Map<String, Integer> sizes = new LinkedHashMap<>();
        for (String tabId : tabs.keySet()) {
            sizes.put(tabId, PathRuleMatcher.tabItemCount(tabId));
        }
        return new ItemFacts(itemId.toString(), tags, itemId.getNamespace(), tabs,
                PathRuleMatcher.categoryTabIds(), sizes, PathRuleMatcher.indexReady(),
                stack.getHoverName().getString());
    }
}
