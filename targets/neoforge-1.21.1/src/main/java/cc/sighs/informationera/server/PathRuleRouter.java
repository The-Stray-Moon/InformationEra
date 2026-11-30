package cc.sighs.informationera.server;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 特殊规则的实际路由：把物品事实映射成确定性的类别路径，并在目标磁盘上安全解析/创建目录。
 *
 * <p>四种模式：
 * <ul>
 *   <li>{@code tag}：在物品的全部标签中选「层级最深、再按字典序」的一个作为主标签，
 *       例如 {@code c:ores/iron} → {@code c/ores/iron}；</li>
 *   <li>{@code mod}：物品注册 id 的命名空间；</li>
 *   <li>{@code tab}：创造标签页的显示名（没有显示名时退回标签页 id 路径）；</li>
 *   <li>{@code initial}：名称首字母，CJK 名称按 ICU 拼音首字母；没有字母时回落到默认目标。</li>
 * </ul>
 *
 * <p>自动建目录关闭时只接受已经存在的同名文件夹；任何一段缺失都让规则不命中，物品留在
 * 玩家物品栏。自动建目录开启时逐层创建/复用同名文件夹，单个创建失败（文件同名、超过深度）
 * 也让规则安全失败，绝不在未确认目标存在时入库。
 */
public final class PathRuleRouter {

    /** 从物品提取的稳定事实；纯函数分类只依赖这些值，便于单元测试。 */
    public record ItemFacts(Set<String> tags, String namespace, Map<String, String> creativeTabs,
                            String displayName) {
        public ItemFacts {
            tags = tags == null ? Set.of() : Set.copyOf(tags);
            namespace = namespace == null ? "" : namespace;
            creativeTabs = creativeTabs == null ? Map.of() : Map.copyOf(creativeTabs);
            displayName = displayName == null ? "" : displayName;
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
            case PathRuleSpecial.TAB -> tabSegments(facts.creativeTabs());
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

    private static List<String> tabSegments(Map<String, String> tabs) {
        if (tabs == null || tabs.isEmpty()) {
            return List.of();
        }
        List<String> ids = new ArrayList<>(tabs.keySet());
        ids.sort(String::compareTo);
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
     * 计算一条启用规则的目标文件夹；返回 null 表示规则无法安全落点，调用方应继续下一条规则
     * 或让物品留在物品栏。
     */
    public static String route(PathRule rule, ItemFacts facts, PlayerDisk disk, boolean autoCreate) {
        if (rule == null || disk == null) {
            return null;
        }
        String base = resolveBase(rule, disk, autoCreate);
        if (base == null) {
            return null;
        }
        if (!rule.isSpecial()) {
            return base;
        }
        List<String> category = categorySegments(rule.special(), facts);
        if (category == null || category.isEmpty()) {
            return base;
        }
        return ensurePath(disk, base, category, autoCreate);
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
            if (DiskFolder.RECYCLE_ID.equals(child) || disk.isInRecycleBin(child)) {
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
        return new ItemFacts(tags, itemId.getNamespace(), tabs, stack.getHoverName().getString());
    }
}
