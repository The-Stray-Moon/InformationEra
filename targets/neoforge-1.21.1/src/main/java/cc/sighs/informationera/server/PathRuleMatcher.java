package cc.sighs.informationera.server;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务端筛选快照匹配。
 *
 * <p>条件语义与资源管理器一致：模组命名空间、物品标签、创造标签页都是稳定 id；搜索与关键词
 * 使用物品注册 id 加显示名。语言文本由服务端语言决定，因此中文关键词在专用服务器上可能
 * 与客户端本地化不一致——这是已知限制，宁可漏归类也不放宽到误归类。
 */
final class PathRuleMatcher {
    private static final long TAB_INDEX_RETRY_MS = 10_000L;
    private static final Map<String, Set<String>> TABS_BY_ITEM = new ConcurrentHashMap<>();
    private static final Map<String, String> TAB_NAMES = new ConcurrentHashMap<>();
    private static volatile MinecraftServer indexedServer;
    private static volatile long lastTabAttempt;

    private PathRuleMatcher() { }

    /** 某个物品所属的创造标签页：tab id → 服务端语言下的显示名（可能为空）。 */
    static Map<String, String> tabsOf(ResourceLocation itemId) {
        if (itemId == null) {
            return Map.of();
        }
        Set<String> ids = TABS_BY_ITEM.get(itemId.toString());
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String id : ids) {
            out.put(id, TAB_NAMES.getOrDefault(id, ""));
        }
        return out;
    }

    /**
     * 造一个物品 → 创造标签页的反向索引。
     *
     * <p>服务端的创造标签页内容默认要等有人打开创造物品栏才构建，所以这里主动重建一次；
     * 索引为空时按 {@link #TAB_INDEX_RETRY_MS} 节流重试，重建失败也不会卡住自动归类。
     */
    static void prepare(ServerPlayer player) {
        MinecraftServer server = player == null ? null : player.getServer();
        if (server == null || server == indexedServer) {
            return;
        }
        synchronized (PathRuleMatcher.class) {
            if (server == indexedServer) {
                return;
            }
            long now = System.currentTimeMillis();
            if (indexedServer != null && now - lastTabAttempt < TAB_INDEX_RETRY_MS) {
                return;
            }
            lastTabAttempt = now;
            TABS_BY_ITEM.clear();
            TAB_NAMES.clear();
            try {
                CreativeModeTabs.tryRebuildTabContents(
                        player.serverLevel().enabledFeatures(), true, player.registryAccess());
            } catch (RuntimeException | LinkageError ignored) {
                // 世界参数还不完整：下一轮再试，期间不匹配标签条件。
            }
            int indexed = 0;
            for (Map.Entry<ResourceLocation, CreativeModeTab> entry : tabs().entrySet()) {
                String tabId = entry.getKey().toString();
                Collection<ItemStack> displayItems;
                try {
                    displayItems = entry.getValue().getDisplayItems();
                    TAB_NAMES.put(tabId, entry.getValue().getDisplayName().getString());
                } catch (RuntimeException brokenTab) {
                    continue;
                }
                if (displayItems == null) {
                    continue;
                }
                for (ItemStack display : displayItems) {
                    if (display == null || display.isEmpty()) {
                        continue;
                    }
                    ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(display.getItem());
                    if (itemId == null) {
                        continue;
                    }
                    TABS_BY_ITEM.computeIfAbsent(itemId.toString(), id -> ConcurrentHashMap.newKeySet()).add(tabId);
                    indexed++;
                }
            }
            if (indexed > 0) {
                indexedServer = server;
            }
        }
    }

    private static Map<ResourceLocation, CreativeModeTab> tabs() {
        Map<ResourceLocation, CreativeModeTab> map = new LinkedHashMap<>();
        for (Map.Entry<net.minecraft.resources.ResourceKey<CreativeModeTab>, CreativeModeTab> entry
                : BuiltInRegistries.CREATIVE_MODE_TAB.entrySet()) {
            if (entry.getKey() != null) {
                map.put(entry.getKey().location(), entry.getValue());
            }
        }
        return map;
    }

    static boolean matches(PathRuleTemplate template, ItemStack stack) {
        if (template == null || stack == null || stack.isEmpty()) {
            return false;
        }
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (itemId == null) {
            return false;
        }
        if (!template.mods.isEmpty() && !template.mods.contains(itemId.getNamespace())) {
            return false;
        }
        if (!template.tags.isEmpty()) {
            Set<String> tags = new LinkedHashSet<>();
            stack.getTags().forEach(tag -> tags.add(tag.location().toString()));
            if (!intersects(template.tags, tags)) {
                return false;
            }
        }
        if (!template.tabs.isEmpty()) {
            Set<String> tabIds = TABS_BY_ITEM.get(itemId.toString());
            if (tabIds == null || tabIds.isEmpty() || !intersects(template.tabs, tabIds)) {
                return false;
            }
        }
        String name = stack.getHoverName().getString();
        String searchable = (itemId + " " + name).toLowerCase(Locale.ROOT);
        if (!template.search.isBlank() && !searchMatches(searchable, template.search)) {
            return false;
        }
        if (!template.keywords.isEmpty()) {
            boolean found = false;
            for (String keyword : template.keywords) {
                if (keywordMatches(searchable, name, keyword)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    /** 搜索与资源管理器一致：大小写不敏感的原文子串，支持 {@code *} / {@code ?} 通配。 */
    static boolean searchMatches(String text, String rawQuery) {
        String query = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) {
            return true;
        }
        String haystack = text == null ? "" : text.toLowerCase(Locale.ROOT);
        if (query.indexOf('*') < 0 && query.indexOf('?') < 0) {
            return haystack.contains(query);
        }
        int ti = 0;
        int pi = 0;
        int star = -1;
        int mark = -1;
        while (ti < haystack.length()) {
            if (pi < query.length() && (query.charAt(pi) == '?' || query.charAt(pi) == haystack.charAt(ti))) {
                ti++;
                pi++;
            } else if (pi < query.length() && query.charAt(pi) == '*') {
                star = pi;
                mark = ti;
                pi++;
            } else if (star != -1) {
                pi = star + 1;
                mark++;
                ti = mark;
            } else {
                return false;
            }
        }
        while (pi < query.length() && query.charAt(pi) == '*') {
            pi++;
        }
        return pi == query.length();
    }

    /**
     * 关键词：英文按完整词匹配（不把 {@code stone} 命中 {@code redstone}），
     * 含非 ASCII 字符时按连续子串匹配，对应资源管理器的中文关键词语义。
     */
    static boolean keywordMatches(String searchable, String displayName, String keyword) {
        String key = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        if (key.isEmpty()) {
            return false;
        }
        String text = displayName == null ? "" : displayName.toLowerCase(Locale.ROOT);
        if (!isAsciiWord(key) || containsNonAscii(key)) {
            return searchable.contains(key);
        }
        return containsWord(text, key) || containsWord(searchable, key);
    }

    private static boolean isAsciiWord(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c > 127) {
                return false;
            }
        }
        return true;
    }

    private static boolean containsNonAscii(String value) {
        return !isAsciiWord(value);
    }

    private static boolean containsWord(String text, String word) {
        int from = 0;
        while (true) {
            int index = text.indexOf(word, from);
            if (index < 0) {
                return false;
            }
            int before = index - 1;
            int after = index + word.length();
            boolean leftOk = before < 0 || !isWordChar(text.charAt(before));
            boolean rightOk = after >= text.length() || !isWordChar(text.charAt(after));
            if (leftOk && rightOk) {
                return true;
            }
            from = index + 1;
        }
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static boolean intersects(Collection<String> wanted, Collection<String> actual) {
        for (String value : wanted) {
            if (actual.contains(value)) {
                return true;
            }
        }
        return false;
    }
}
