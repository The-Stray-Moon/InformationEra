package cc.sighs.informationera.client;

/**
 * 使用手册的一页：静态 HTML 正文与用于搜索的纯文本索引。
 *
 * <p>正文只来自 AUI 资源里的静态片段，不在这里拼装；{@code text} 由
 * {@link GuideSearch#htmlToText(String)} 从同一份 HTML 提取，避免把手册内容再抄一遍。
 */
record GuidePage(String id, String title, String html, String text) {
}
