package cc.sighs.informationera.client;

import com.sighs.apricityui.layout.Size;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 窗口种类元数据的纯逻辑测试：单实例策略、持久化槽位与默认尺寸。 */
public class DesktopWindowKindTest {

    @Test
    public void explorerAndPathRulesAreMultiInstanceKinds() {
        assertFalse(DesktopWindowKind.EXPLORER.singleton());
        assertFalse(DesktopWindowKind.PATH_RULES.singleton());
        for (DesktopWindowKind kind : DesktopWindowKind.values()) {
            if (kind != DesktopWindowKind.EXPLORER && kind != DesktopWindowKind.PATH_RULES) {
                assertTrue(kind.singleton(), kind + " should be singleton");
            }
            assertEquals(kind.id(), kind.appId());
        }
    }

    @Test
    public void geometrySlotsAreUniqueAndStable() {
        java.util.Set<String> slots = new java.util.HashSet<>();
        for (DesktopWindowKind kind : DesktopWindowKind.values()) {
            assertTrue(slots.add(kind.geometrySlot()), "duplicate slot " + kind.geometrySlot());
            assertEquals(kind.id(), kind.geometrySlot());
        }
        assertEquals(DesktopWindowKind.SETTINGS, DesktopWindowKind.byId("settings"));
        assertEquals(DesktopWindowKind.GUIDE, DesktopWindowKind.byId("guide"));
        assertEquals("informationera.guide.title", DesktopWindowKind.GUIDE.titleKey());
        assertTrue(DesktopWindowKind.GUIDE.singleton());
        assertEquals(null, DesktopWindowKind.byId("missing"));
    }

    @Test
    public void explorerGeometryIsPersistedByItsOwnOwnerRule() {
        assertFalse(DesktopWindowKind.EXPLORER.persistsGeometry());
        assertTrue(DesktopWindowKind.START_MENU.persistsGeometry());
        assertTrue(DesktopWindowKind.PATH_RULES.persistsGeometry());
        assertTrue(DesktopWindowKind.SETTINGS.persistsGeometry());
        assertTrue(DesktopWindowKind.DISK_SETTINGS.persistsGeometry());
        assertTrue(DesktopWindowKind.SHARE.persistsGeometry());
    }

    @Test
    public void everyKindHasUsablePreferredAndMinimumSize() {
        Size desktop = new Size(1463, 822);
        for (DesktopWindowKind kind : DesktopWindowKind.values()) {
            assertTrue(kind.preferredWidth() > 0 && kind.preferredHeight() > 0, kind + " preferred");
            assertTrue(kind.minWidth() > 0 && kind.minHeight() > 0, kind + " minimum");
            assertTrue(kind.minWidth() <= kind.preferredWidth(), kind + " min width");
            assertTrue(kind.minHeight() <= kind.preferredHeight(), kind + " min height");
            ExplorerWindowGeometry.Frame frame = ExplorerWindowGeometry.initialFrame(
                    desktop, 0, kind.preferredWidth(), kind.preferredHeight());
            assertTrue(frame.width() > 0 && frame.height() > 0);
            assertTrue(frame.x() >= 0 && frame.y() >= 0);
            assertTrue(frame.x() + frame.width() <= desktop.width() + 0.001);
            assertTrue(frame.y() + frame.height() <= desktop.height() + 0.001);
        }
    }

    @Test
    public void titleKeysResolveForEveryKind() {
        for (DesktopWindowKind kind : DesktopWindowKind.values()) {
            assertNotNull(kind.titleKey());
            assertFalse(kind.titleKey().isBlank());
        }
    }
}
