package cc.sighs.informationera.server;

import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 服务端筛选快照匹配。
 *
 * <p>条件语义与资源管理器一致：模组命名空间、物品标签、创造标签页都是稳定 id；搜索与关键词
 * 使用物品注册 id 加显示名。语言文本由服务端语言决定，因此中文关键词在专用服务器上可能
 * 与客户端本地化不一致——这是已知限制，宁可漏归类也不放宽到误归类。
 *
 * <p>索引记录全部创造标签页（用户规则可以按任意标签页筛选），同时单独标出
 * {@link CreativeModeTab.Type#CATEGORY} 分类页。动态分类只能使用分类页：搜索页包含全部
 * 物品、快捷栏/物品栏页不是分类页，把它们当成类别会把几乎所有物品倒进同一个目录。
 * 重建要么整体成功后才替换旧索引，要么保留旧索引并稍后重试——半成品索引会让它没来得及
 * 收录的物品静默落进根目录。
 */
final class PathRuleMatcher {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long TAB_INDEX_RETRY_MS = 10_000L;
    /** 已发布索引的不可变快照；重建期间不修改，避免读到写了一半的索引。 */
    private static volatile Map<String, Set<String>> tabsByItem = Map.of();
    private static volatile Map<String, String> tabNames = Map.of();
    private static volatile Map<String, Integer> tabItemCounts = Map.of();
    private static volatile Set<String> categoryTabIds = Set.of();
    private static volatile boolean indexReady;
    private static volatile MinecraftServer indexedServer;
    private static volatile long lastTabAttempt;

    private PathRuleMatcher() { }

    /** 某个物品所属的创造标签页：tab id → 服务端语言下的显示名（可能为空）。 */
    static Map<String, String> tabsOf(ResourceLocation itemId) {
        if (itemId == null) {
            return Map.of();
        }
        Set<String> ids = tabsByItem.get(itemId.toString());
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (String id : ids) {
            out.put(id, tabNames.getOrDefault(id, ""));
        }
        return out;
    }

    /** 某个分类标签页收录的物品个数；未知或索引未就绪时为 0。 */
    static int tabItemCount(String tabId) {
        if (tabId == null) {
            return 0;
        }
        return tabItemCounts.getOrDefault(tabId, 0);
    }

    /** 创造分类页（{@link CreativeModeTab.Type#CATEGORY}）的稳定 id 集合。 */
    static Set<String> categoryTabIds() {
        return categoryTabIds;
    }

    /** 索引是否可用（至少成功收录过一个标签页）。 */
    static boolean indexReady() {
        return indexReady;
    }

    static int indexedItemCount() {
        return tabsByItem.size();
    }

    /**
     * 造一个物品 → 创造标签页的反向索引，并标出其中的分类页。
     *
     * <p>服务端的创造标签页内容默认要等有人打开创造物品栏才构建，所以这里主动重建一次。
     * 重建失败或结果为空时保留上一次的完整索引、按 {@link #TAB_INDEX_RETRY_MS} 节流重试，
     * 绝不把半成品索引标记为完成——否则失败的构建会让后续物品缺少标签页信息并静默落根。
     */
    static void prepare(ServerPlayer player) {
        MinecraftServer server = player == null ? null : player.getServer();
        if (server == null) {
            return;
        }
        if (server == indexedServer && indexReady) {
            return;
        }
        synchronized (PathRuleMatcher.class) {
            if (server == indexedServer && indexReady) {
                return;
            }
            long now = System.currentTimeMillis();
            if (now - lastTabAttempt < TAB_INDEX_RETRY_MS) {
                return;
            }
            lastTabAttempt = now;
            boolean rebuilt = false;
            try {
                rebuilt = CreativeModeTabs.tryRebuildTabContents(
                        player.serverLevel().enabledFeatures(), true, player.registryAccess());
            } catch (RuntimeException | LinkageError brokenBuild) {
                // 世界参数还不完整或某个标签页生成器出错：这一轮只构建了一部分，
                // 不能拿半成品覆盖上一次的完整索引。
                LOGGER.warn("Creative tab index rebuild failed; keeping {} indexed items from the previous build",
                        indexedItemCount(), brokenBuild);
                return;
            }
            if (!rebuilt && indexReady) {
                // 展示物品已由别的调用方按相同参数构建过，旧索引仍然有效。
                indexedServer = server;
                return;
            }
            Map<String, Set<String>> nextTabs = new LinkedHashMap<>();
            Map<String, String> nextNames = new LinkedHashMap<>();
            Map<String, Integer> nextCounts = new LinkedHashMap<>();
            Set<String> nextCategoryIds = new LinkedHashSet<>();
            int indexedTabs = 0;
            int indexedItems = 0;
            for (Map.Entry<ResourceLocation, CreativeModeTab> entry : tabs().entrySet()) {
                CreativeModeTab tab = entry.getValue();
                if (tab == null) {
                    continue;
                }
                String tabId = entry.getKey().toString();
                boolean category = tab.getType() == CreativeModeTab.Type.CATEGORY;
                Collection<ItemStack> displayItems;
                try {
                    displayItems = tab.getDisplayItems();
                    nextNames.put(tabId, tab.getDisplayName().getString());
                } catch (RuntimeException brokenTab) {
                    continue;
                }
                if (displayItems == null) {
                    continue;
                }
                indexedTabs++;
                if (category) {
                    nextCategoryIds.add(tabId);
                }
                for (ItemStack display : displayItems) {
                    if (display == null || display.isEmpty()) {
                        continue;
                    }
                    ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(display.getItem());
                    if (itemId == null) {
                        continue;
                    }
                    nextTabs.computeIfAbsent(itemId.toString(), id -> new LinkedHashSet<>()).add(tabId);
                    nextCounts.merge(tabId, 1, Integer::sum);
                    indexedItems++;
                }
            }
            if (indexedTabs == 0 || indexedItems == 0 || nextCategoryIds.isEmpty()) {
                // 一个物品都没索引到：保留旧索引并重试，不能把空索引当成“所有物品都没有标签页”。
                LOGGER.warn("Creative tab index is empty ({} tabs seen, {} category tabs); retrying in {} ms",
                        indexedTabs, nextCategoryIds.size(), TAB_INDEX_RETRY_MS);
                return;
            }
            Map<String, Set<String>> frozenTabs = new LinkedHashMap<>();
            for (Map.Entry<String, Set<String>> item : nextTabs.entrySet()) {
                frozenTabs.put(item.getKey(), Set.copyOf(item.getValue()));
            }
            tabsByItem = Map.copyOf(frozenTabs);
            tabNames = Map.copyOf(nextNames);
            tabItemCounts = Map.copyOf(nextCounts);
            categoryTabIds = Set.copyOf(nextCategoryIds);
            indexedServer = server;
            indexReady = true;
            LOGGER.info("Indexed {} items across {} creative tabs ({} category tabs)",
                    tabsByItem.size(), indexedTabs, nextCategoryIds.size());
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
            Set<String> tabIds = tabsByItem.get(itemId.toString());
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
