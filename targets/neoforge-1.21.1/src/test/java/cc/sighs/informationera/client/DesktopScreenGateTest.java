package cc.sighs.informationera.client;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 桌面只在真正的容器界面上显示；空 Screen 与普通非容器 Screen 都必须被拒绝。 */
public class DesktopScreenGateTest {

    @Test
    public void nullScreenIsNeverADesktopScreen() {
        assertFalse(DesktopScreenGate.isDesktopScreen(null));
    }

    @Test
    public void plainScreenIsNotADesktopScreen() {
        Screen screen = new Screen(Component.literal("test")) { };
        assertFalse(DesktopScreenGate.isDesktopScreen(screen));
    }

    @Test
    public void hiddenDocumentRebuildsHitTestWhenShown() {
        assertTrue(DesktopScreenGate.needsHitTestRebuild(true, false));
        assertTrue(DesktopScreenGate.needsHitTestRebuild(true, true));
        assertTrue(DesktopScreenGate.needsHitTestRebuild(false, false));
    }

    @Test
    public void alreadyShownDocumentSkipsHitTestRebuild() {
        assertFalse(DesktopScreenGate.needsHitTestRebuild(false, true));
    }
}
