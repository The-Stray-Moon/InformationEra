package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnchantmentOverlayLayoutTest {

    @Test
    void widestLongEnchantmentControlsScale() {
        double size = EnchantmentOverlayLayout.fontSize(64, 2, 180);

        assertTrue(size > 0.0);
        assertTrue(size < EnchantmentOverlayLayout.fontSize(64, 2, 60));
        assertTrue(180 * size / 9.0 <= 58.0);
    }

    @Test
    void allLinesFitWithinMediumAndLargeIcons() {
        for (int iconSize : new int[]{64, 96}) {
            double size = EnchantmentOverlayLayout.fontSize(iconSize, 12, 90);
            double available = iconSize - 6.0;

            assertTrue(size > 0.0);
            assertTrue(12 * size * 1.08 <= available + 0.001);
            assertTrue(90 * size / 9.0 <= available + 0.001);
        }
    }

    @Test
    void emptyOrInvalidMetricsDoNotCreateText() {
        assertEquals(0.0, EnchantmentOverlayLayout.fontSize(64, 0, 10));
        assertEquals(0.0, EnchantmentOverlayLayout.fontSize(64, 1, 0));
    }
}
