package cc.sighs.informationera.client;

import java.util.Objects;

/**
 * 任务栏命中区域的状态签名。
 *
 * <p>任务栏文档在按钮还是 {@code display:none} 时创建，按钮之后才显示；AUI 的命中缓存
 * 不会因为隐藏期间缺失的条目自动补全，点击会全部落到文档根元素。这里只在真正会影响
 * 命中区域的状态（按钮显隐、按钮组位置、组内子元素数量）变化时才报告变化，调用方据此
 * 标脏一次，避免每 tick 全量重建。
 */
final class TaskbarHitSignature {

    private String current;

    /** @return 与上次记录不同时为 true；首次调用返回 true，让初始布局后的缓存重建一次。 */
    boolean update(String next) {
        if (Objects.equals(current, next)) {
            return false;
        }
        current = next;
        return true;
    }
}
