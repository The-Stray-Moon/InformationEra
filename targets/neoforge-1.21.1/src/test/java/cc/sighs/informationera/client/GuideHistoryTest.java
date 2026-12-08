package cc.sighs.informationera.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 手册历史：同主题去重、后退/前进恢复小节、新导航截断前进分支。 */
public class GuideHistoryTest {

    @Test
    public void duplicateTopicDoesNotCreateAnotherEntry() {
        GuideHistory history = new GuideHistory();
        assertTrue(history.visit(0, ""));
        assertTrue(history.visit(7, "sorting"));
        assertFalse(history.visit(7, "sorting"));
        assertEquals(2, history.size());
        assertEquals(new GuideHistory.Entry(7, "sorting"), history.current());
    }

    @Test
    public void nullSectionIsNormalizedToEmpty() {
        GuideHistory history = new GuideHistory();
        assertTrue(history.visit(3, null));
        assertEquals(new GuideHistory.Entry(3, ""), history.current());
        assertFalse(history.visit(3, ""));
    }

    @Test
    public void backAndForwardRestoreSections() {
        GuideHistory history = new GuideHistory();
        history.visit(0, "");
        history.visit(7, "sorting");
        history.visit(7, "grouping");
        assertTrue(history.canGoBack());
        assertFalse(history.canGoForward());

        assertEquals(new GuideHistory.Entry(7, "sorting"), history.back());
        assertEquals(new GuideHistory.Entry(7, "sorting"), history.current());
        assertEquals(new GuideHistory.Entry(0, ""), history.back());
        assertNull(history.back());
        assertEquals(new GuideHistory.Entry(0, ""), history.current());

        assertTrue(history.canGoForward());
        assertEquals(new GuideHistory.Entry(7, "sorting"), history.forward());
        assertEquals(new GuideHistory.Entry(7, "grouping"), history.forward());
        assertNull(history.forward());
    }

    @Test
    public void newVisitAfterGoingBackDropsForwardBranch() {
        GuideHistory history = new GuideHistory();
        history.visit(0, "");
        history.visit(5, "");
        history.visit(8, "");
        history.back();
        assertTrue(history.canGoForward());
        assertTrue(history.visit(3, ""));
        assertFalse(history.canGoForward());
        assertEquals(3, history.size());
        assertEquals(new GuideHistory.Entry(3, ""), history.current());
    }

    @Test
    public void clearResetsEverything() {
        GuideHistory history = new GuideHistory();
        history.visit(0, "");
        history.visit(4, "");
        history.clear();
        assertEquals(0, history.size());
        assertNull(history.current());
        assertFalse(history.canGoBack());
        assertFalse(history.canGoForward());
    }
}
