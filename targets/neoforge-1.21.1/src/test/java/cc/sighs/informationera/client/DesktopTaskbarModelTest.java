package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 任务栏应用分组模型：预览只列本应用实例，点击语义按最小化状态选择。 */
public class DesktopTaskbarModelTest {

    private static DesktopWindow window(DesktopWindowKind kind) {
        return new DesktopWindow(kind, new DesktopWindow.Delegate() { });
    }

    @Test
    public void groupsSplitApplicationsAndKeepFrontToBackOrder() {
        DesktopWindow rules1 = window(DesktopWindowKind.PATH_RULES);
        DesktopWindow explorer1 = window(DesktopWindowKind.EXPLORER);
        DesktopWindow rules2 = window(DesktopWindowKind.PATH_RULES);
        DesktopWindow settings = window(DesktopWindowKind.SETTINGS);

        List<DesktopTaskbarModel.Group> groups = DesktopTaskbarModel.groups(
                List.of(rules2, settings, rules1, explorer1));

        assertEquals(3, groups.size());
        assertEquals(DesktopWindowKind.EXPLORER,
                groups.get(0).app());
        assertEquals(List.of(explorer1), groups.get(0).windows());
        assertEquals(DesktopWindowKind.PATH_RULES, groups.get(1).app());
        assertEquals(List.of(rules2, rules1), groups.get(1).windows());
        assertEquals(DesktopWindowKind.SETTINGS, groups.get(2).app());
    }

    @Test
    public void explorerPreviewNeverContainsAnotherApplication() {
        DesktopWindow explorer = window(DesktopWindowKind.EXPLORER);
        DesktopWindow settings = window(DesktopWindowKind.SETTINGS);
        DesktopWindow share = window(DesktopWindowKind.SHARE);

        DesktopTaskbarModel.Group group = DesktopTaskbarModel.group(
                DesktopWindowKind.EXPLORER, List.of(settings, explorer, share));

        assertEquals(1, group.count());
        assertEquals(explorer, group.mostRecent());
        assertTrue(group.windows().stream()
                .allMatch(window -> window.kind() == DesktopWindowKind.EXPLORER));
    }

    @Test
    public void activationUsesOnlyTheGivenApplicationGroup() {
        DesktopWindow explorer = window(DesktopWindowKind.EXPLORER);
        DesktopWindow rules = window(DesktopWindowKind.PATH_RULES);

        assertEquals(DesktopTaskbarModel.Activation.OPEN_DEFAULT,
                DesktopTaskbarModel.activation(DesktopTaskbarModel.group(
                        DesktopWindowKind.SETTINGS, List.of(explorer, rules))));

        assertEquals(DesktopTaskbarModel.Activation.SHOW_PREVIEW,
                DesktopTaskbarModel.activation(DesktopTaskbarModel.group(
                        DesktopWindowKind.EXPLORER, List.of(explorer, rules))));

        explorer.doMinimize();
        assertEquals(DesktopTaskbarModel.Activation.RESTORE,
                DesktopTaskbarModel.activation(DesktopTaskbarModel.group(
                        DesktopWindowKind.EXPLORER, List.of(explorer, rules))));
    }

    @Test
    public void eachWindowGetsItsOwnInstanceId() {
        DesktopWindow first = window(DesktopWindowKind.PATH_RULES);
        DesktopWindow second = window(DesktopWindowKind.PATH_RULES);
        assertNotEquals(first.instanceId(), second.instanceId());
        assertTrue(first.instanceId().startsWith(DesktopWindowKind.PATH_RULES.appId()));
        assertFalse(first.instanceId().isBlank());
    }

    @Test
    public void screenApplicationIsAlwaysOpenedAndNeverPreviewsOtherApps() {
        DesktopWindow explorer = window(DesktopWindowKind.EXPLORER);
        DesktopTaskbarModel.Group group = DesktopTaskbarModel.group(
                DesktopWindowKind.WORKBENCH, List.of(explorer));
        assertTrue(group.isEmpty());
        assertEquals(DesktopTaskbarModel.Activation.OPEN_DEFAULT,
                DesktopTaskbarModel.activation(group));
        assertTrue(DesktopTaskbarModel.groups(List.of(explorer)).stream()
                .noneMatch(existing -> existing.app() == DesktopWindowKind.WORKBENCH));
    }
}
