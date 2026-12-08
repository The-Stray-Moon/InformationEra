package cc.sighs.informationera.disk;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 磁盘显示名规则：服务端与客户端预检共用同一套边界。 */
class DiskNameRulesTest {

    @Test
    void trimsSurroundingWhitespace() {
        assertEquals("My Disk", DiskNameRules.normalize("  My Disk \t"));
        assertEquals("", DiskNameRules.normalize(null));
        assertEquals("", DiskNameRules.normalize("   "));
    }

    @Test
    void acceptsOrdinaryNames() {
        assertTrue(DiskNameRules.isValid("Storage 1"));
        assertTrue(DiskNameRules.isValid("存储卡·备份"));
        assertTrue(DiskNameRules.isValid("a"));
        assertTrue(DiskNameRules.isValid("x".repeat(DiskNameRules.MAX_LENGTH)));
    }

    @Test
    void rejectsEmptyTooLongAndPathCharacters() {
        assertEquals(DiskNameRules.ERROR_EMPTY, DiskNameRules.validate("   "));
        assertEquals(DiskNameRules.ERROR_EMPTY, DiskNameRules.validate(null));
        assertEquals(DiskNameRules.ERROR_TOO_LONG,
                DiskNameRules.validate("x".repeat(DiskNameRules.MAX_LENGTH + 1)));
        for (String invalid : new String[]{"/", "\\", ":", "*", "?", "\"", "<", ">", "|"}) {
            assertEquals(DiskNameRules.ERROR_INVALID,
                    DiskNameRules.validate("disk" + invalid), invalid);
        }
        assertEquals(DiskNameRules.ERROR_INVALID, DiskNameRules.validate("line\nbreak"));
        assertEquals(DiskNameRules.ERROR_INVALID, DiskNameRules.validate("tab\tname"));
    }

    @Test
    void countsCodePointsNotUtf16Units() {
        // 64 个补充平面字符 = 128 个 char，但仍是 64 个字符。
        String emoji = "😀".repeat(DiskNameRules.MAX_LENGTH);
        assertTrue(DiskNameRules.isValid(emoji));
        assertFalse(DiskNameRules.isValid(emoji + "😀"));
    }
}
