package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 窗口层叠顺序的纯逻辑测试：注册、聚焦提升、移除和任务栏下方上限。 */
public class WindowStackTest {

    @Test
    public void registerKeepsCreationOrderAndRaisesNewest() {
        WindowStack<String> stack = new WindowStack<>();
        stack.add("explorer-1");
        stack.add("settings");
        stack.add("explorer-2");

        assertEquals(List.of("explorer-1", "settings", "explorer-2"), stack.all());
        assertEquals("explorer-2", stack.top());
        assertTrue(stack.zOf("explorer-1") < stack.zOf("settings"));
        assertTrue(stack.zOf("settings") < stack.zOf("explorer-2"));
    }

    @Test
    public void raiseMovesWindowToTopWithoutChangingRegistrationOrder() {
        WindowStack<String> stack = new WindowStack<>();
        stack.add("a");
        stack.add("b");
        stack.add("c");

        assertTrue(stack.raise("a"));

        assertEquals("a", stack.top());
        assertEquals(List.of("a", "b", "c"), stack.all());
        assertEquals(List.of("b", "c", "a"), stack.zOrder());
        assertTrue(stack.zOf("a") > stack.zOf("c"));
    }

    @Test
    public void raiseUnknownWindowIsRejected() {
        WindowStack<String> stack = new WindowStack<>();
        stack.add("a");
        assertFalse(stack.raise("missing"));
        assertEquals("a", stack.top());
    }

    @Test
    public void removeFallsBackToPreviousTop() {
        WindowStack<String> stack = new WindowStack<>();
        stack.add("a");
        stack.add("b");
        assertTrue(stack.remove("b"));
        assertEquals("a", stack.top());
        assertFalse(stack.contains("b"));
        assertFalse(stack.remove("b"));
    }

    @Test
    public void zValuesStayBelowTaskbarEvenWithManyWindows() {
        WindowStack<Integer> stack = new WindowStack<>();
        for (int i = 0; i < 120; i++) {
            stack.add(i);
        }
        for (int i = 0; i < 120; i++) {
            assertTrue(stack.zOf(i) < WindowStack.TASKBAR_Z);
            assertTrue(stack.zOf(i) >= WindowStack.BASE_Z);
        }
    }

    @Test
    public void reRaiseReordersZButKeepsAllWindows() {
        WindowStack<String> stack = new WindowStack<>();
        stack.add("a");
        stack.add("b");
        stack.add("c");
        stack.raise("b");
        stack.raise("a");
        assertEquals(List.of("a", "b", "c"), stack.all());
        assertEquals(List.of("c", "b", "a"), stack.zOrder());
        assertEquals(3, stack.size());
    }
}
