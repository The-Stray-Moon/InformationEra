package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 窗口实例状态机（不挂 DOM）测试：最小化保留最大化、最大化/还原、关闭回调。 */
public class DesktopWindowLifecycleTest {

    private static final ExplorerWindowGeometry.Frame NORMAL =
            new ExplorerWindowGeometry.Frame(120, 90, 680, 600);

    @Test
    public void minimizeRestoreKeepsMaximizeAndNormalFrame() {
        DesktopWindow window = new DesktopWindow(DesktopWindowKind.SETTINGS,
                new DesktopWindow.Delegate() { });
        window.restoreNormalFrame(NORMAL, false);
        assertFalse(window.isMaximized());

        window.toggleMaximize();
        assertTrue(window.isMaximized());
        window.doMinimize();
        assertTrue(window.isMinimized());
        assertTrue(window.isMaximized());
        window.doRestore();
        assertFalse(window.isMinimized());
        assertTrue(window.isMaximized());
        assertEquals(NORMAL, window.normalFrame());

        window.toggleMaximize();
        assertFalse(window.isMaximized());
        assertEquals(NORMAL, window.frame());
    }

    @Test
    public void visibilityAndCloseCallbacksFireOnce() {
        AtomicInteger visibility = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();
        DesktopWindow window = new DesktopWindow(DesktopWindowKind.SHARE,
                new DesktopWindow.Delegate() {
                    @Override
                    public void onVisibilityChanged(boolean visible) {
                        visibility.incrementAndGet();
                    }

                    @Override
                    public void onClosed(DesktopWindow closed) {
                        closes.incrementAndGet();
                    }
                });
        window.restoreNormalFrame(NORMAL, false);
        window.doMinimize();
        window.doMinimize();
        window.doRestore();
        assertEquals(2, visibility.get());
        window.closeNow();
        window.closeNow();
        assertEquals(1, closes.get());
        assertTrue(window.isClosed());
    }

    @Test
    public void taskbarTitleFallsBackToKindAndPrefersOverride() {
        DesktopWindow window = new DesktopWindow(DesktopWindowKind.PATH_RULES,
                new DesktopWindow.Delegate() { });
        assertEquals(DesktopWindowKind.PATH_RULES.title(), window.taskbarTitle());
        window.setTaskbarTitle("My rules");
        assertEquals("My rules", window.taskbarTitle());
        window.setTaskbarSubtitle("disk / folder");
        assertEquals("disk / folder", window.taskbarSubtitle());
    }
}
