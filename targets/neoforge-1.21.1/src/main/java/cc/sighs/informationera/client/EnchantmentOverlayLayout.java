package cc.sighs.informationera.client;

final class EnchantmentOverlayLayout {

    private EnchantmentOverlayLayout() {
    }

    static double fontSize(int iconSize, int lineCount, double widestLineAtDefaultSize) {
        if (iconSize <= 0 || lineCount <= 0 || widestLineAtDefaultSize <= 0.0) {
            return 0.0;
        }
        double available = Math.max(1.0, iconSize - 6.0);
        double widthLimited = 9.0 * available / widestLineAtDefaultSize;
        double heightLimited = available / (lineCount * 1.08);
        return Math.max(0.1, Math.min(9.0, Math.min(widthLimited, heightLimited)));
    }
}
