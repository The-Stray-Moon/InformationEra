package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DriveKey;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 跨盘真实转移的客户端队列与票据交接点。
 *
 * <p>资源管理器按「源盘 + ItemKey」分组：同一 ItemKey 的多个别名只发一个代表文件，
 * 由服务端重新统计数量，避免多选重复扣减。不同 ItemKey 会分项依次弹出确认框。
 * 复制模式使用数量滑条；剪切/拖动模式请求全部数量并直接显示保留/取消/完全转移。
 */
final class CrossDrivePrompt {

    private static final Deque<Request> QUEUE = new ArrayDeque<>();
    private static Request active;
    private static String activeRequestId = "";
    private static String activeTicket = "";
    private static long available;
    private static int aliasCount;
    private static long maxQuantity;
    private static boolean transferAll;

    private CrossDrivePrompt() {
    }

    /** 跨盘复制：先弹出数量滑条，确认后才真实转移。 */
    static boolean beginCopy(List<VirtualFileSystem.Entry> entries, String targetKey) {
        return begin(entries, targetKey, false);
    }

    /** 跨盘剪切/拖动：请求全部数量，弹出保留/取消/完全转移。 */
    static boolean beginTransfer(List<VirtualFileSystem.Entry> entries, String targetKey) {
        return begin(entries, targetKey, true);
    }

    private static boolean begin(List<VirtualFileSystem.Entry> entries, String targetKey,
                                 boolean transferAllMode) {
        if (entries == null || entries.isEmpty() || targetKey == null) {
            return false;
        }
        // 新的跨盘操作顶掉上一条队列/票据，避免旧确认框对着失效票据操作。
        cancelActive();
        String targetDrive = DriveKey.driveIdOf(targetKey);
        Map<String, Request> groups = new LinkedHashMap<>();
        for (VirtualFileSystem.Entry entry : entries) {
            if (entry == null || entry.folder || entry.itemKey == null) {
                return false;
            }
            String sourceDrive = entry.driveId == null || entry.driveId.isEmpty()
                    ? DriveKey.driveIdOf(entry.id) : entry.driveId;
            if (sourceDrive.equals(targetDrive)) {
                return false;
            }
            PlayerDisk mirror = DiskClient.diskFor(sourceDrive);
            if (mirror == null || mirror.file(DriveKey.strip(entry.id)) == null) {
                return false;
            }
            String groupKey = sourceDrive + '\u001f' + entry.itemKey;
            if (groups.containsKey(groupKey)) {
                continue;
            }
            groups.put(groupKey, new Request(sourceDrive, targetDrive, targetKey, entry.id,
                    entry.itemKey, entry.name));
        }
        if (groups.isEmpty()) {
            return false;
        }
        QUEUE.clear();
        QUEUE.addAll(groups.values());
        active = null;
        activeTicket = "";
        activeRequestId = "";
        transferAll = transferAllMode;
        startNext();
        return true;
    }

    private static void startNext() {
        active = null;
        activeTicket = "";
        activeRequestId = "";
        Request next = QUEUE.poll();
        if (next == null) {
            return;
        }
        active = next;
        activeRequestId = UUID.randomUUID().toString();
        if (transferAll) {
            DiskClient.crossDriveTransfer(next.sourceDrive, next.targetDrive,
                    next.targetFolderKey, activeRequestId, next.sourceFileKey);
        } else {
            DiskClient.crossDriveCopy(next.sourceDrive, next.targetDrive,
                    next.targetFolderKey, activeRequestId, next.sourceFileKey);
        }
    }

    /** 状态包到达：请求标识匹配时消费计划并弹出确认框。 */
    static void onServerState(String requestId, String ticket, String plan) {
        if (requestId == null || requestId.isEmpty()) {
            return;
        }
        if (active == null || !activeRequestId.equals(requestId)) {
            return;
        }
        if (ticket == null || ticket.isEmpty() || plan == null || plan.isEmpty()) {
            active = null;
            activeRequestId = "";
            QUEUE.clear();
            return;
        }
        long[] parsed = parsePlan(plan);
        if (parsed == null) {
            active = null;
            activeRequestId = "";
            QUEUE.clear();
            return;
        }
        activeTicket = ticket;
        available = parsed[0];
        aliasCount = (int) Math.min(Integer.MAX_VALUE, parsed[1]);
        maxQuantity = parsed[2];
        transferAll = parsed[3] != 0L;
        FileExplorerController controller = FileExplorerWindow.focused();
        if (controller == null) {
            cancelActive();
            return;
        }
        controller.showCrossDrivePrompt(active, ticket, available, aliasCount, maxQuantity,
                transferAll);    }

    private static long[] parsePlan(String plan) {
        String[] parts = plan.split("\\|", -1);
        if (parts.length != 4) {
            return null;
        }
        try {
            long availableValue = Long.parseLong(parts[0]);
            long aliasValue = Long.parseLong(parts[1]);
            long maxValue = Long.parseLong(parts[2]);
            long transferValue = Long.parseLong(parts[3]);
            if (availableValue < 0L || aliasValue < 0L || maxValue < 0L) {
                return null;
            }
            return new long[]{availableValue, aliasValue, maxValue, transferValue};
        } catch (NumberFormatException malformed) {
            return null;
        }
    }

    static boolean isTransferAll() {
        return transferAll;
    }

    static long available() {
        return available;
    }

    static int aliasCount() {
        return aliasCount;
    }

    static long maxQuantity() {
        return maxQuantity;
    }

    static String activeTicket() {
        return activeTicket;
    }

    static String itemName() {
        return active == null ? "" : active.name;
    }

    static String sourceDrive() {
        return active == null ? "" : active.sourceDrive;
    }

    static String targetDrive() {
        return active == null ? "" : active.targetDrive;
    }

    /** 提交确认；关闭框与发送是同一个动作。 */
    static void confirm(long quantity, String choice) {
        if (activeTicket.isEmpty()) {
            return;
        }
        String ticket = activeTicket;
        activeTicket = "";
        activeRequestId = "";
        boolean cancel = "cancel".equals(choice);
        DiskClient.confirmCrossDrive(ticket, quantity, choice);
        if (cancel) {
            QUEUE.clear();
            active = null;
            return;
        }
        active = null;
        startNext();
    }

    /** 取消当前项并停止整条队列；已签发的票据会显式作废。 */
    static void cancelActive() {
        if (!activeTicket.isEmpty()) {
            String ticket = activeTicket;
            activeTicket = "";
            DiskClient.confirmCrossDrive(ticket, 0L, "cancel");
        }
        activeRequestId = "";
        active = null;
        QUEUE.clear();
    }

    static void forget() {
        QUEUE.clear();
        active = null;
        activeRequestId = "";
        activeTicket = "";
    }

    record Request(String sourceDrive, String targetDrive, String targetFolderKey,
                   String sourceFileKey, ItemKey key, String name) {
    }
}
