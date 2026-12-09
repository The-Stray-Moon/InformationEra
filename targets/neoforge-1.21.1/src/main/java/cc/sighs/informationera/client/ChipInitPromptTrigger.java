package cc.sighs.informationera.client;

/**
 * 芯片初始化自动提示的触发状态机。
 *
 * <p>自动提示只由“用户主动打开资源管理器”置位；服务端状态包、tick、进世界、设备变动和
 * 打开其它窗口都只更新状态，不会自行置位。一次置位最多消费一个空白芯片状态；取消后同一
 * 枚芯片的迟到状态包不会再次触发，只有下一次显式打开资源管理器才会重新评估。
 *
 * <p>纯逻辑，不依赖 DOM，可直接独立验证。
 */
final class ChipInitPromptTrigger {

    private boolean armed;
    private String lastChipId = "";
    private String dismissedChipId = "";

    /** 用户主动打开资源管理器：允许下一次空白芯片状态触发一次自动提示。 */
    void explorerOpened() {
        armed = true;
        dismissedChipId = "";
    }

    /** 记录服务端当前芯片；芯片变化时上一枚芯片的取消记录不能串到新芯片。 */
    boolean rememberChip(String chipId) {
        String normalized = normalize(chipId);
        boolean changed = !normalized.equals(lastChipId);
        lastChipId = normalized;
        if (changed) {
            dismissedChipId = "";
        }
        return changed;
    }

    String lastChipId() {
        return lastChipId;
    }

    boolean isArmed() {
        return armed;
    }

    /**
     * 消费一次自动提示机会。
     *
     * <p>无论是否真的显示，置位都会在本方法内清除：状态包迟到、芯片已初始化、用户已取消
     * 都不会让同一枚芯片循环弹窗。
     *
     * @return true 表示这次空白芯片状态应继续走配置策略/弹窗
     */
    boolean consumeAutoPrompt(String chipId) {
        if (!armed) {
            return false;
        }
        armed = false;
        String normalized = normalize(chipId);
        return !normalized.isEmpty() && !normalized.equals(dismissedChipId);
    }

    /** 用户取消当前芯片：记住，后续迟到状态不再弹。 */
    void dismiss(String chipId) {
        dismissedChipId = normalize(chipId);
        armed = false;
    }

    /** 手动初始化入口不受取消记录影响。 */
    void clearDismissal() {
        dismissedChipId = "";
    }

    void disarm() {
        armed = false;
    }

    void reset() {
        armed = false;
        lastChipId = "";
        dismissedChipId = "";
    }

    String dismissedChipId() {
        return dismissedChipId;
    }

    private static String normalize(String chipId) {
        return chipId == null ? "" : chipId.trim();
    }
}
