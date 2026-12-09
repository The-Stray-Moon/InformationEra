package cc.sighs.informationera.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 使用手册的纯 Java 搜索与 HTML 文本工具，不依赖 AUI 或 Minecraft，可直接独立验证。
 *
 * <p>匹配规则：
 * <ul>
 *   <li>不区分大小写的连续子串；</li>
 *   <li>按顺序出现即可的有序子序列（中文与英文同样适用）；</li>
 *   <li>标题命中优先于正文命中，完全相同的标题分最高；</li>
 *   <li>同分时按手册页序排列，保证结果稳定。</li>
 * </ul>
 */
final class GuideSearch {

    static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 50;
    private static final Pattern TITLE_ATTRIBUTE =
            Pattern.compile("data-guide-title\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern FIRST_HEADING =
            Pattern.compile("(?is)<h1\\b[^>]*>.*?</h1>");
    private static final Pattern FIRST_HEADING_TEXT =
            Pattern.compile("(?is)<h1\\b[^>]*>(.*?)</h1>");
    private static final Pattern SCRIPT =
            Pattern.compile("(?is)<script\\b[^>]*>.*?</script>");
    private static final Pattern STYLE =
            Pattern.compile("(?is)<style\\b[^>]*>.*?</style>");
    private static final Pattern LINE_BREAK = Pattern.compile("(?i)<br\\s*/?>");
    private static final Pattern BLOCK_END = Pattern.compile(
            "(?i)</(p|div|li|h[1-6]|pre|blockquote|tr|table|ul|ol|section|article)>");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]*>");
    private static final Pattern ENTITY =
            Pattern.compile("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);");

    /** 单条命中：页码、标题、摘要（纯文本，渲染时必须转义）和排序分。 */
    record Result(int pageIndex, String title, String snippet, int score) {
    }

    private GuideSearch() {
    }

    static List<Result> search(List<GuidePage> pages, String query, int limit) {
        String needle = normalize(query);
        if (pages == null || pages.isEmpty() || needle.isEmpty() || limit <= 0) {
            return List.of();
        }
        int effectiveLimit = Math.min(limit, MAX_LIMIT);
        List<Result> results = new ArrayList<>();
        for (int index = 0; index < pages.size(); index++) {
            GuidePage page = pages.get(index);
            if (page == null) {
                continue;
            }
            String title = normalize(page.title());
            String rawText = collapseWhitespace(page.text());
            String text = rawText.toLowerCase(Locale.ROOT);
            int bodyHit = text.indexOf(needle);
            int score;
            if (title.equals(needle)) {
                score = 1200;
            } else if (title.startsWith(needle)) {
                score = 1100;
            } else if (title.contains(needle)) {
                score = 1000;
            } else if (bodyHit >= 0) {
                score = 700;
            } else if (containsSubsequence(title, needle)) {
                score = 800;
            } else if (containsSubsequence(text, needle)) {
                score = 300;
            } else {
                continue;
            }
            int snippetAt = bodyHit >= 0
                    ? bodyHit
                    : Math.max(0, findSubsequenceStart(text, needle));
            String snippet = snippet(rawText, snippetAt, needle.length());
            results.add(new Result(index, page.title(), snippet, score));
        }
        results.sort(Comparator.comparingInt(Result::score).reversed()
                .thenComparingInt(Result::pageIndex));
        if (results.size() > effectiveLimit) {
            return List.copyOf(results.subList(0, effectiveLimit));
        }
        return List.copyOf(results);
    }

    /** 标题优先写在 HTML 的 {@code data-guide-title} 上；旧片段回退到第一个 h1。 */
    static String extractTitle(String html) {
        if (html == null) {
            return "";
        }
        Matcher attribute = TITLE_ATTRIBUTE.matcher(html);
        if (attribute.find()) {
            return decodeEntities(attribute.group(1)).trim();
        }
        Matcher heading = FIRST_HEADING_TEXT.matcher(html);
        if (heading.find()) {
            return htmlToText(heading.group(1));
        }
        return "";
    }

    /** 去掉页面自己的标题，正文索引和摘要不再重复标题文字。 */
    static String withoutFirstHeading(String html) {
        if (html == null) {
            return "";
        }
        return FIRST_HEADING.matcher(html).replaceFirst(" ");
    }

    /** 把静态 HTML 片段转成用于搜索和摘要的纯文本，实体按 HTML 规则还原。 */
    static String htmlToText(String html) {
        if (html == null) {
            return "";
        }
        String text = SCRIPT.matcher(html).replaceAll(" ");
        text = STYLE.matcher(text).replaceAll(" ");
        text = LINE_BREAK.matcher(text).replaceAll(" ");
        text = BLOCK_END.matcher(text).replaceAll(" ");
        text = TAG.matcher(text).replaceAll(" ");
        text = decodeEntities(text);
        return text.replaceAll("\\s+", " ").trim();
    }

    static String normalize(String value) {
        return collapseWhitespace(value).toLowerCase(Locale.ROOT);
    }

    private static String collapseWhitespace(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("\\s+", " ").trim();
    }

    /** 有序子序列匹配；空白不参与比较，因此“user guide”和“userguide”等价。 */
    static boolean containsSubsequence(String haystack, String needle) {
        if (needle == null || needle.isEmpty()) {
            return true;
        }
        if (haystack == null || haystack.isEmpty()) {
            return false;
        }
        int matched = 0;
        for (int index = 0; index < haystack.length(); index++) {
            char value = haystack.charAt(index);
            if (Character.isWhitespace(value)) {
                continue;
            }
            while (matched < needle.length() && Character.isWhitespace(needle.charAt(matched))) {
                matched++;
            }
            if (matched >= needle.length()) {
                return true;
            }
            if (value == needle.charAt(matched)) {
                matched++;
            }
        }
        while (matched < needle.length() && Character.isWhitespace(needle.charAt(matched))) {
            matched++;
        }
        return matched >= needle.length();
    }

    /** 动态文本进入 innerHTML 前必须经过这里。 */
    static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private static int findSubsequenceStart(String haystack, String needle) {
        if (haystack.isEmpty() || needle.isEmpty()) {
            return -1;
        }
        int matched = 0;
        int first = -1;
        for (int index = 0; index < haystack.length(); index++) {
            char value = haystack.charAt(index);
            if (Character.isWhitespace(value)) {
                continue;
            }
            while (matched < needle.length() && Character.isWhitespace(needle.charAt(matched))) {
                matched++;
            }
            if (matched >= needle.length()) {
                break;
            }
            if (value == needle.charAt(matched)) {
                if (first < 0) {
                    first = index;
                }
                matched++;
            }
        }
        while (matched < needle.length() && Character.isWhitespace(needle.charAt(matched))) {
            matched++;
        }
        return matched >= needle.length() ? first : -1;
    }

    private static String snippet(String text, int at, int queryLength) {
        if (text.isEmpty()) {
            return "";
        }
        int length = text.length();
        int index = at < 0 ? 0 : Math.min(at, length);
        int start = Math.max(0, index - 32);
        int end = Math.min(length, index + Math.max(1, queryLength) + 88);
        if (start > 0 && Character.isLowSurrogate(text.charAt(start))) {
            start--;
        }
        if (end < length && Character.isHighSurrogate(text.charAt(end - 1))) {
            end++;
        }
        String body = text.substring(start, end);
        if (start > 0) {
            body = "…" + body;
        }
        if (end < length) {
            body = body + "…";
        }
        return body;
    }

    private static String decodeEntities(String value) {
        Matcher matcher = ENTITY.matcher(value);
        StringBuilder out = new StringBuilder(value.length());
        int last = 0;
        while (matcher.find()) {
            out.append(value, last, matcher.start());
            String body = matcher.group(1);
            String decoded = switch (body.toLowerCase(Locale.ROOT)) {
                case "amp" -> "&";
                case "lt" -> "<";
                case "gt" -> ">";
                case "quot" -> "\"";
                case "apos" -> "'";
                case "nbsp" -> " ";
                default -> numericEntity(body);
            };
            out.append(decoded == null ? matcher.group() : decoded);
            last = matcher.end();
        }
        out.append(value, last, value.length());
        return out.toString();
    }

    private static String numericEntity(String body) {
        if (!body.startsWith("#")) {
            return null;
        }
        try {
            int codePoint;
            if (body.startsWith("#x") || body.startsWith("#X")) {
                codePoint = Integer.parseInt(body.substring(2), 16);
            } else {
                codePoint = Integer.parseInt(body.substring(1));
            }
            if (!Character.isValidCodePoint(codePoint)) {
                return null;
            }
            return new String(Character.toChars(codePoint));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
