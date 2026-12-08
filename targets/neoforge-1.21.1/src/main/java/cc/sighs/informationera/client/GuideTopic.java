package cc.sighs.informationera.client;

import java.util.Locale;

/**
 * 手册的稳定入口：页 ID 加可选的静态小节 ID。
 *
 * <p>菜单和窗口只能引用这里的枚举，不直接写页码。小节 ID 必须与两种语言 HTML 里的
 * {@code data-guide-section} 一致；它不依赖浏览器锚点或 {@code :target}，因此 AUI 重新
 * 渲染正文后仍然有效。
 */
public enum GuideTopic {

    HANDBOOK("01", null, "informationera.guide.help.title"),
    START_MENU("03", "start-menu", "informationera.guide.help.start"),
    STORAGE_CARD("04", "storage-card", "informationera.guide.help.storage_card"),
    DISKS("05", null, "informationera.guide.help.disk"),
    ZERO_STOCK("05", "zero-stock", "informationera.guide.help.zero_stock"),
    FILE_ACTIONS("07", "same-disk", "informationera.guide.help.file_actions"),
    CROSS_DRIVE("07", "cross-disk", "informationera.guide.help.cross_drive"),
    RECYCLE_BIN("07", "recycle-bin", "informationera.guide.help.recycle_bin"),
    SEARCH("08", "search", "informationera.guide.help.search"),
    FILTERS("08", "filters", "informationera.guide.help.filters"),
    SORTING("08", "sorting", "informationera.guide.help.sorting"),
    GROUPING("08", "grouping", "informationera.guide.help.grouping"),
    VIEWS("08", "views", "informationera.guide.help.views"),
    COLUMNS("08", "columns", "informationera.guide.help.columns"),
    PATH_RULES("09", null, "informationera.guide.help.rules"),
    GENERATOR("10", null, "informationera.guide.help.generator"),
    NETWORKS("11", null, "informationera.guide.help.networks"),
    WORKBENCH("12", null, "informationera.guide.help.workbench"),
    SHARING("13", null, "informationera.guide.help.sharing"),
    PERMISSIONS("13", "permissions", "informationera.guide.help.permissions"),
    SETTINGS("14", null, "informationera.guide.help.settings"),
    DISK_SETTINGS("14", "disk-settings", "informationera.guide.help.disk_settings");

    private final String pageId;
    private final String sectionId;
    private final String labelKey;

    GuideTopic(String pageId, String sectionId, String labelKey) {
        this.pageId = pageId;
        this.sectionId = sectionId;
        this.labelKey = labelKey;
    }

    public String pageId() {
        return pageId;
    }

    public String sectionId() {
        return sectionId;
    }

    public String labelKey() {
        return labelKey;
    }

    /** HTML {@code data-guide-topic} 使用的稳定文本，例如 {@code 08:sorting}。 */
    public String token() {
        return sectionId == null ? pageId : pageId + ":" + sectionId;
    }

    /** 解析静态 HTML 里的主题文本；未知或空值返回 {@code null}。 */
    public static GuideTopic byToken(String token) {
        if (token == null) {
            return null;
        }
        String value = token.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            return null;
        }
        for (GuideTopic topic : values()) {
            if (topic.token().equals(value)) {
                return topic;
            }
        }
        return null;
    }
}
