package cc.sighs.informationera.server.workbench;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 工作台供料盘选择：不误用第一张卡、不求和、显式选中与稳定排序。 */
public class WorkbenchDiskChoiceTest {

    private static final WorkbenchDiskChoice.Option PRIMARY =
            new WorkbenchDiskChoice.Option("card", "main", 0L);
    private static final WorkbenchDiskChoice.Option SECONDARY =
            new WorkbenchDiskChoice.Option("informationera:card/1abd", "1abd", 9L);

    @Test
    public void autoSelectsTheDiskThatActuallyHasMaterialsNotTheFirstCard() {
        assertEquals(SECONDARY, WorkbenchDiskChoice.select(List.of(PRIMARY, SECONDARY), ""));
        assertEquals(SECONDARY, WorkbenchDiskChoice.select(List.of(SECONDARY, PRIMARY), null));
        assertEquals(PRIMARY, WorkbenchDiskChoice.select(List.of(PRIMARY, SECONDARY), "card"));
        assertEquals(SECONDARY,
                WorkbenchDiskChoice.select(List.of(PRIMARY, SECONDARY),
                        "informationera:card/1abd"));
    }

    @Test
    public void tiesAreDeterministicByDriveAndNeverSumDisks() {
        WorkbenchDiskChoice.Option a = new WorkbenchDiskChoice.Option("b:disk", "B", 4L);
        WorkbenchDiskChoice.Option b = new WorkbenchDiskChoice.Option("a:disk", "A", 4L);
        assertEquals(b, WorkbenchDiskChoice.select(List.of(a, b), ""));
        assertEquals(4L, WorkbenchDiskChoice.select(List.of(a, b), "").max());
    }

    @Test
    public void encodingRoundTripsAndSanitizesSeparators() {
        WorkbenchDiskChoice.Option weird = new WorkbenchDiskChoice.Option(
                "informationera:card/x", "name\u001fwith\u001eseparators", 12L);
        String encoded = WorkbenchDiskChoice.encode(List.of(SECONDARY, PRIMARY, weird));
        List<WorkbenchDiskChoice.Option> decoded = WorkbenchDiskChoice.decode(encoded);
        assertEquals(3, decoded.size());
        // 稳定按 drive 排序；card 在 informationera:... 之前。
        assertEquals("card", decoded.get(0).drive());
        assertEquals(0L, decoded.get(0).max());
        assertEquals(SECONDARY.drive(), decoded.get(1).drive());
        assertEquals(9L, decoded.get(1).max());
        assertEquals("name with separators", decoded.get(2).name());
        assertEquals(12L, decoded.get(2).max());
    }

    @Test
    public void malformedPayloadsAreDropped() {
        assertEquals(List.of(), WorkbenchDiskChoice.decode(""));
        assertEquals(List.of(), WorkbenchDiskChoice.decode("only-one-field"));
        assertEquals(List.of(), WorkbenchDiskChoice.decode("drive\u001fname\u001f-2"));
        assertEquals(List.of(), WorkbenchDiskChoice.decode("drive\u001fname\u001fNaN"));
        assertEquals(1, WorkbenchDiskChoice.decode("drive\u001fname\u001f3").size());
    }

    @Test
    public void emptyOptionsSelectNothing() {
        assertNull(WorkbenchDiskChoice.select(List.of(), "card"));
        assertNull(WorkbenchDiskChoice.select(null, ""));
        assertEquals("", WorkbenchDiskChoice.encode(List.of()));
    }
}
