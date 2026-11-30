package cc.sighs.informationera.server;

import com.ibm.icu.text.Transliterator;

/**
 * 物品名称首字母。
 *
 * <p>英文/拉丁字母直接取大写；CJK 名称用 Minecraft 自带的 ICU4J 转成拼音再取首字母
 * （{@code 石头 -> S}）。ICU 的读音是确定性的但不等同于完整词典注音，多音字按 ICU 默认读音；
 * 名称没有可用字母（纯数字、符号、空名）时返回空串，由路由器安全落到默认目标。
 */
public final class PinyinInitial {

    private static final ThreadLocal<Transliterator> HAN_LATIN = ThreadLocal.withInitial(() -> {
        try {
            return Transliterator.getInstance("Han-Latin/Names; Latin-ASCII");
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    });

    private PinyinInitial() {
    }

    /** 返回 A–Z 中的一个字母；没有可用首字母返回空串。 */
    public static String firstLetter(String text) {
        String clean = stripFormatting(text);
        if (clean.isEmpty()) {
            return "";
        }
        int index = 0;
        while (index < clean.length()) {
            int codePoint = clean.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.isWhitespace(codePoint) || Character.isDigit(codePoint)) {
                continue;
            }
            if (!Character.isLetter(codePoint)) {
                continue;
            }
            if (codePoint < 128) {
                return String.valueOf(Character.toUpperCase((char) codePoint));
            }
            String latin = transliterate(clean.substring(index - Character.charCount(codePoint)));
            if (latin == null) {
                continue;
            }
            for (int i = 0; i < latin.length(); i++) {
                char c = latin.charAt(i);
                if (c >= 'A' && c <= 'Z') {
                    return String.valueOf(c);
                }
                if (c >= 'a' && c <= 'z') {
                    return String.valueOf(Character.toUpperCase(c));
                }
            }
        }
        return "";
    }

    private static String transliterate(String text) {
        Transliterator transliterator = HAN_LATIN.get();
        if (transliterator == null) {
            return null;
        }
        try {
            return transliterator.transliterate(text);
        } catch (RuntimeException failure) {
            return null;
        }
    }

    /** 去掉 Minecraft 的 {@code §x} 格式化序列，避免名字以颜色码开头时没有首字母。 */
    static String stripFormatting(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00a7' && i + 1 < text.length()) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }
}
