package cc.sighs.informationera.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 使用手册的页序与静态资源路径。
 *
 * <p>顺序就是阅读顺序，与 {@code docs/player-guide/zh_cn.md}、{@code docs/player-guide/en_us.md}
 * 各自的 17 个二级标题一一对应。标题和正文都放在对应语言的 HTML 片段里，这里只维护
 * “第几页读哪个文件”。游戏语言为 {@code zh_cn} 时使用中文目录，{@code en_us} 时使用英文目录，
 * 其他语言统一回退到 {@link #FALLBACK_LANGUAGE}，避免中英文目录与正文混用。
 */
final class GuideCatalog {

    static final String LANGUAGE_ZH_CN = "zh_cn";
    static final String LANGUAGE_EN_US = "en_us";
    static final String FALLBACK_LANGUAGE = LANGUAGE_EN_US;

    record Entry(String id, String language, String resource) {
    }

    private static final List<String> PAGE_FILES = List.of(
            "01-handbook-and-version.html",
            "02-quick-start.html",
            "03-desktop-taskbar-devices.html",
            "04-core-items-recipes.html",
            "05-disks-capacity-files.html",
            "06-deposit-withdraw.html",
            "07-organize-copy-trash.html",
            "08-search-filter-sort-view.html",
            "09-path-rules-auto-sort.html",
            "10-generator-chunk-loading.html",
            "11-storage-networks-terminals.html",
            "12-workbench-batch-crafting.html",
            "13-sharing-permissions.html",
            "14-settings-config-saves.html",
            "15-shortcuts.html",
            "16-troubleshooting.html",
            "17-limitations.html"
    );

    private GuideCatalog() {
    }

    /** 精确支持中文与英文；其余语言（包括 en_gb 等变体）使用固定英文回退。 */
    static String resolveLanguage(String selectedCode) {
        if (selectedCode == null) {
            return FALLBACK_LANGUAGE;
        }
        String code = selectedCode.trim().toLowerCase(Locale.ROOT);
        if (LANGUAGE_ZH_CN.equals(code)) {
            return LANGUAGE_ZH_CN;
        }
        if (LANGUAGE_EN_US.equals(code)) {
            return LANGUAGE_EN_US;
        }
        return FALLBACK_LANGUAGE;
    }

    /** 按游戏语言代码解析出该语言的 17 页目录；未知语言回退到英文。 */
    static List<Entry> entries(String selectedCode) {
        String language = resolveLanguage(selectedCode);
        List<Entry> entries = new ArrayList<>(PAGE_FILES.size());
        for (String file : PAGE_FILES) {
            String id = file.substring(0, 2);
            entries.add(new Entry(id, language, "guide/" + language + "/" + file));
        }
        return List.copyOf(entries);
    }
}
