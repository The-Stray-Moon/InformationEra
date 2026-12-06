package cc.sighs.informationera.server.workbench;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 工作台批次算术：磁盘上限、单次执行上限与滑条映射。 */
public class WorkbenchBatchMathTest {

    @Test
    public void maxBatchesUsesEveryMaterialAndRejectsUnknownStock() {
        assertEquals(12L, WorkbenchBatchMath.maxBatches(
                new long[]{64L, 25L, 100L}, new long[]{1L, 1L, 8L}));
        assertEquals(0L, WorkbenchBatchMath.maxBatches(
                new long[]{64L, 0L}, new long[]{1L, 1L}));
        assertEquals(0L, WorkbenchBatchMath.maxBatches(
                new long[]{64L, -1L}, new long[]{1L, 1L}));
        assertEquals(0L, WorkbenchBatchMath.maxBatches(new long[]{}, new long[]{}));
        assertEquals(0L, WorkbenchBatchMath.maxBatches(null, null));
    }

    @Test
    public void repeatedCellsRequireOnePerCellPerBatch() {
        // 同一物品占 5 个格子：每批需要 5 件，而不是 1 件。
        assertEquals(4L, WorkbenchBatchMath.maxBatches(new long[]{23L}, new long[]{5L}));
    }

    @Test
    public void requestedBatchesAreClampedByMaterialsAndCap() {
        assertEquals(10L, WorkbenchBatchMath.requestedBatches(10L, 100L, 1024L));
        assertEquals(100L, WorkbenchBatchMath.requestedBatches(500L, 100L, 1024L));
        assertEquals(1024L, WorkbenchBatchMath.requestedBatches(5000L, 5000L, 1024L));
        assertEquals(0L, WorkbenchBatchMath.requestedBatches(0L, 100L, 1024L));
        assertEquals(0L, WorkbenchBatchMath.requestedBatches(-3L, 100L, 1024L));
        assertEquals(0L, WorkbenchBatchMath.requestedBatches(10L, 0L, 1024L));
    }

    @Test
    public void sliderMapsOneToLeftEdgeAndMaxToRightEdge() {
        assertEquals(0, WorkbenchBatchMath.sliderPercent(1L, 10L));
        assertEquals(100, WorkbenchBatchMath.sliderPercent(10L, 10L));
        assertEquals(50, WorkbenchBatchMath.sliderPercent(6L, 11L));
        assertEquals(100, WorkbenchBatchMath.sliderPercent(1L, 1L));
        assertEquals(0, WorkbenchBatchMath.sliderPercent(0L, 0L));

        assertEquals(1L, WorkbenchBatchMath.sliderValue(0.0d, 10L));
        assertEquals(10L, WorkbenchBatchMath.sliderValue(1.0d, 10L));
        assertEquals(1L, WorkbenchBatchMath.sliderValue(-4.0d, 10L));
        assertEquals(10L, WorkbenchBatchMath.sliderValue(9.0d, 10L));
        assertEquals(1L, WorkbenchBatchMath.sliderValue(0.5d, 1L));
        assertEquals(0L, WorkbenchBatchMath.sliderValue(0.5d, 0L));
    }
}
