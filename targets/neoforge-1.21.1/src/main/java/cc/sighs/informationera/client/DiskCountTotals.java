package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.net.DiskStateHandler;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 物品提示里的「磁盘数量」：玩家当前可见、可读的全部磁盘上同一物品（完整组件）的总和。
 *
 * <p>只使用服务端下发的只读镜像：主储存卡镜像与 extra 列表（本地盘 + 合法共享投影）。
 * 共享盘在服务端已经按 ACL 投影，客户端读不到隐藏别名；这里不做任何权限推断，也不
 * 读取玩家没有收到的盘。
 *
 * <p>同一份真实储存可能以不同 drive id 出现（例如附加卡与共享条目、发生器网络与无线
 * 终端），因此按服务端给出的 {@code storageKey} 去重；没有身份时才退回 drive id。
 * 累计使用饱和加法，避免多块大数量盘相加溢出成负数。
 */
final class DiskCountTotals {

    /** 一块参与合计的只读镜像。 */
    record Source(String identity, PlayerDisk disk) {
    }

    private DiskCountTotals() {
    }

    /** 当前客户端能看到的全部磁盘；主卡镜像只有一份，附加盘含共享投影。 */
    static List<Source> visibleSources() {
        List<Source> sources = new ArrayList<>();
        PlayerDisk card = DiskStateHandler.mirror();
        if (card != null) {
            sources.add(new Source("card", card));
        }
        for (DriveMount mount : DiskStateHandler.extraDrives()) {
            if (mount == null || mount.disk() == null) {
                continue;
            }
            String identity = mount.storageKey();
            if (identity == null || identity.isEmpty()) {
                identity = mount.id();
            }
            sources.add(new Source(identity, mount.disk()));
        }
        return List.copyOf(sources);
    }

    /** 合计某种物品在所有可见磁盘上的数量；同一储存身份只统计一次。 */
    static long sum(List<Source> sources, ItemKey key) {
        if (sources == null || sources.isEmpty() || key == null) {
            return 0L;
        }
        Set<String> seen = new HashSet<>();
        long total = 0L;
        for (Source source : sources) {
            if (source == null || source.disk() == null) {
                continue;
            }
            String identity = source.identity();
            if (identity != null && !identity.isEmpty() && !seen.add(identity)) {
                continue;
            }
            long quantity = source.disk().quantityOf(key);
            if (quantity <= 0L) {
                continue;
            }
            total = saturatingAdd(total, quantity);
        }
        return total;
    }

    static long saturatingAdd(long left, long right) {
        if (right <= 0L) {
            return left;
        }
        return left > Long.MAX_VALUE - right ? Long.MAX_VALUE : left + right;
    }
}
