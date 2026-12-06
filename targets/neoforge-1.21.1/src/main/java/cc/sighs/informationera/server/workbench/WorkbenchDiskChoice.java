package cc.sighs.informationera.server.workbench;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 工作台供料盘候选的纯逻辑：编码、解码、自动选择与显式切换。
 *
 * <p>服务端只把「玩家当前真实持有的本地磁盘」作为候选；每个候选只按自己的真实数量
 * 计算批次数，绝不把多块盘的数量相加，也不会用第一张卡代替真正有料的盘。自动选择取
 * 可合成批次最多的盘，平手按稳定 drive id 排序；客户端显式选中的盘会原样回传并由
 * 服务端重新匹配，匹配不到时不会静默换盘（由服务端的严格模式拒绝）。
 */
public final class WorkbenchDiskChoice {

    /** 字段分隔符；磁盘 id / 名称中的控制字符在编码时替换为空格。 */
    public static final char FIELD_SEPARATOR = '\u001f';
    /** 候选记录分隔符。 */
    public static final char RECORD_SEPARATOR = '\u001e';

    /** 一块候选磁盘：稳定身份、显示名、按当前配方模板能完整合成的批次数。 */
    public record Option(String drive, String name, long max) {

        public Option {
            drive = drive == null ? "" : drive;
            name = name == null ? "" : name;
            max = Math.max(0L, max);
        }
    }

    private WorkbenchDiskChoice() {
    }

    /** 稳定排序：按 drive 的字典序，保证同一份磁盘集合在两端顺序一致。 */
    public static List<Option> sorted(List<Option> options) {
        if (options == null || options.isEmpty()) {
            return List.of();
        }
        List<Option> ordered = new ArrayList<>(options.size());
        for (Option option : options) {
            if (option != null && !option.drive().isEmpty()) {
                ordered.add(option);
            }
        }
        ordered.sort(Comparator.comparing(Option::drive));
        return List.copyOf(ordered);
    }

    /**
     * 选择供料盘：请求的 drive 在候选中时固定用它；否则选批次最多的那一块，平手取
     * drive 字典序最小者。绝不默认取第一张卡，也不把不同磁盘的数量相加。
     */
    public static Option select(List<Option> options, String requestedDrive) {
        List<Option> ordered = sorted(options);
        if (ordered.isEmpty()) {
            return null;
        }
        if (requestedDrive != null && !requestedDrive.isEmpty()) {
            for (Option option : ordered) {
                if (option.drive().equals(requestedDrive)) {
                    return option;
                }
            }
        }
        Option best = null;
        for (Option option : ordered) {
            if (best == null || option.max() > best.max()
                    || (option.max() == best.max()
                    && option.drive().compareTo(best.drive()) < 0)) {
                best = option;
            }
        }
        return best;
    }

    /** 编码为 {@code drive \u001f name \u001f max \u001e ...}；空候选返回空串。 */
    public static String encode(List<Option> options) {
        List<Option> ordered = sorted(options);
        if (ordered.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Option option : ordered) {
            if (sb.length() > 0) {
                sb.append(RECORD_SEPARATOR);
            }
            sb.append(clean(option.drive())).append(FIELD_SEPARATOR)
                    .append(clean(option.name())).append(FIELD_SEPARATOR)
                    .append(option.max());
        }
        return sb.toString();
    }

    /** 解码候选；损坏/负数/缺字段的记录丢弃，不把半截数据当成候选。 */
    public static List<Option> decode(String payload) {
        if (payload == null || payload.isEmpty()) {
            return List.of();
        }
        List<Option> result = new ArrayList<>();
        for (String record : payload.split(String.valueOf(RECORD_SEPARATOR), -1)) {
            String[] parts = record.split(String.valueOf(FIELD_SEPARATOR), -1);
            if (parts.length != 3 || parts[0].isEmpty()) {
                continue;
            }
            long max;
            try {
                max = Long.parseLong(parts[2]);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (max < 0L) {
                continue;
            }
            result.add(new Option(parts[0], parts[1], max));
        }
        return sorted(result);
    }

    private static String clean(String value) {
        return value.replace(FIELD_SEPARATOR, ' ').replace(RECORD_SEPARATOR, ' ');
    }
}
