package cc.sighs.informationera.server.workbench;

/**
 * 工作台批量合成的纯算术规则，不依赖任何 Minecraft 类型，便于单元测试。
 *
 * <p>每一批消耗「模板合成格里每个非空格子各 1 件」；因此同一物品占多个格子时，
 * 每批需求是该物品占用的格子数。可用数量必须来自真实磁盘库存；读不出来的库存
 * 传 {@code -1}，绝不能当成 0 或无限。
 */
public final class WorkbenchBatchMath {

    /** 单次请求最多真实执行的批次数；滑块上限仍显示真实材料上限。 */
    public static final long MAX_BATCHES_PER_REQUEST = 1024L;

    private WorkbenchBatchMath() {
    }

    /**
     * 返回材料允许的最大整批次数。
     *
     * @param available       每种材料的真实可用数量；负数表示无法读取
     * @param requiredPerBatch 每种材料每批需要的数量；必须为正
     * @return 最大批次数；无法证明时返回 0
     */
    public static long maxBatches(long[] available, long[] requiredPerBatch) {
        if (available == null || requiredPerBatch == null
                || available.length == 0 || available.length != requiredPerBatch.length) {
            return 0L;
        }
        long max = Long.MAX_VALUE;
        for (int i = 0; i < available.length; i++) {
            if (available[i] < 0L || requiredPerBatch[i] <= 0L) {
                return 0L;
            }
            max = Math.min(max, available[i] / requiredPerBatch[i]);
            if (max <= 0L) {
                return 0L;
            }
        }
        return max == Long.MAX_VALUE ? 0L : max;
    }

    /** 客户端请求的批次数：只接受正数，并按材料上限与单次执行上限收窄。 */
    public static long requestedBatches(long requested, long maxBatches, long perRequestCap) {
        if (requested <= 0L || maxBatches <= 0L) {
            return 0L;
        }
        long cap = perRequestCap <= 0L ? MAX_BATCHES_PER_REQUEST : perRequestCap;
        return Math.min(Math.min(requested, maxBatches), cap);
    }

    /**
     * 滑块位置：批次 1 在左端、最大批次在右端。
     *
     * @return 0..100 的百分比；没有可用批次时为 0
     */
    public static int sliderPercent(long selected, long maxBatches) {
        if (maxBatches <= 0L) {
            return 0;
        }
        long value = Math.max(1L, Math.min(maxBatches, selected));
        if (maxBatches <= 1L) {
            return 100;
        }
        return (int) Math.round((value - 1L) * 100.0d / (maxBatches - 1L));
    }

    /** 把指针比例映射成 1..max 的批次；没有可用批次时返回 0。 */
    public static long sliderValue(double fraction, long maxBatches) {
        if (maxBatches <= 0L) {
            return 0L;
        }
        if (maxBatches == 1L) {
            return 1L;
        }
        double clamped = Double.isFinite(fraction) ? Math.max(0.0d, Math.min(1.0d, fraction)) : 0.0d;
        return 1L + Math.round(clamped * (maxBatches - 1L));
    }
}
