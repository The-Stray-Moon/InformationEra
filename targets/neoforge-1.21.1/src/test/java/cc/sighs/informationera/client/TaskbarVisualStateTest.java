package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 任务栏每 tick 重算的状态只在真正变化时报告变化，避免重复 DOM 写入。 */
class TaskbarVisualStateTest {

    @Test
    void unchangedButtonStateIsNotReported() {
        TaskbarVisualState state = new TaskbarVisualState();
        TaskbarVisualState.Button button =
                new TaskbarVisualState.Button(true, false, false, 1);

        assertTrue(state.updateButton(DesktopWindowKind.EXPLORER, button));
        assertFalse(state.updateButton(DesktopWindowKind.EXPLORER,
                new TaskbarVisualState.Button(true, false, false, 1)));
    }

    @Test
    void eachButtonFieldChangeIsReported() {
        TaskbarVisualState state = new TaskbarVisualState();
        state.updateButton(DesktopWindowKind.EXPLORER,
                new TaskbarVisualState.Button(true, false, false, 1));

        assertTrue(state.updateButton(DesktopWindowKind.EXPLORER,
                new TaskbarVisualState.Button(false, false, false, 1)));
        assertTrue(state.updateButton(DesktopWindowKind.EXPLORER,
                new TaskbarVisualState.Button(false, true, false, 1)));
        assertTrue(state.updateButton(DesktopWindowKind.EXPLORER,
                new TaskbarVisualState.Button(false, true, true, 1)));
        assertTrue(state.updateButton(DesktopWindowKind.EXPLORER,
                new TaskbarVisualState.Button(false, true, true, 2)));
    }

    @Test
    void labelChangesOnLanguageSwitchButNotOnRepeat() {
        TaskbarVisualState state = new TaskbarVisualState();

        assertTrue(state.updateLabel(DesktopWindowKind.EXPLORER, "File Explorer"));
        assertFalse(state.updateLabel(DesktopWindowKind.EXPLORER, "File Explorer"));
        assertTrue(state.updateLabel(DesktopWindowKind.EXPLORER, "资源管理器"));
    }

    @Test
    void badgeOnlyChangesWhenCountOrVisibilityChanges() {
        TaskbarVisualState state = new TaskbarVisualState();

        assertTrue(state.updateBadge(1, false));
        assertFalse(state.updateBadge(1, false));
        assertTrue(state.updateBadge(2, true));
        assertFalse(state.updateBadge(2, true));
        assertTrue(state.updateBadge(3, true));
        assertTrue(state.updateBadge(3, false));
    }

    @Test
    void positionOnlyChangesWhenCoordinatesChange() {
        TaskbarVisualState state = new TaskbarVisualState();

        assertTrue(state.updatePosition(8, 8));
        assertFalse(state.updatePosition(8, 8));
        assertTrue(state.updatePosition(9, 8));
        assertTrue(state.updatePosition(9, 10));
    }
}
