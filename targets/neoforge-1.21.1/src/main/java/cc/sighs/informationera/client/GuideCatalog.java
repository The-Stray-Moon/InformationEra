package cc.sighs.informationera.client;

import java.util.List;

/**
 * 使用手册的页序与静态资源路径。
 *
 * <p>顺序就是阅读顺序，与 {@code docs/player-guide/zh_cn.md} 的 17 个二级标题一一对应。
 * 标题和正文都放在对应的 HTML 片段里，这里只维护“第几页读哪个文件”。
 */
final class GuideCatalog {

    record Entry(String id, String resource) {
    }

    private static final List<Entry> ENTRIES = List.of(
            new Entry("01", "guide/zh_cn/01-handbook-and-version.html"),
            new Entry("02", "guide/zh_cn/02-quick-start.html"),
            new Entry("03", "guide/zh_cn/03-desktop-taskbar-devices.html"),
            new Entry("04", "guide/zh_cn/04-core-items-recipes.html"),
            new Entry("05", "guide/zh_cn/05-disks-capacity-files.html"),
            new Entry("06", "guide/zh_cn/06-deposit-withdraw.html"),
            new Entry("07", "guide/zh_cn/07-organize-copy-trash.html"),
            new Entry("08", "guide/zh_cn/08-search-filter-sort-view.html"),
            new Entry("09", "guide/zh_cn/09-path-rules-auto-sort.html"),
            new Entry("10", "guide/zh_cn/10-generator-chunk-loading.html"),
            new Entry("11", "guide/zh_cn/11-storage-networks-terminals.html"),
            new Entry("12", "guide/zh_cn/12-workbench-batch-crafting.html"),
            new Entry("13", "guide/zh_cn/13-sharing-permissions.html"),
            new Entry("14", "guide/zh_cn/14-settings-config-saves.html"),
            new Entry("15", "guide/zh_cn/15-shortcuts.html"),
            new Entry("16", "guide/zh_cn/16-troubleshooting.html"),
            new Entry("17", "guide/zh_cn/17-limitations.html")
    );

    private GuideCatalog() {
    }

    static List<Entry> entries() {
        return ENTRIES;
    }
}
