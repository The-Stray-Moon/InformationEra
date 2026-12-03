package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.CrossDriveTransfer;
import cc.sighs.informationera.disk.DriveKey;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 跨盘真实转移的客户端队列与票据交接点。
 *
 * <p>真正单个文件保留旧流程：同一 ItemKey 的多个别名只发一个代表文件，不同物品分项
 * 依次确认；复制用数量滑条，剪切/拖动处理源别名。多选（即使去重后只有一种物品）或
 * 任何文件夹选择一律走一次批量预检、一次确认：复制只转移目标缺失种类的一半，
 * 剪切/拖动转移全部数量，客户端不再逐项弹窗，也没有滑条。
 */
final class CrossDrivePrompt {

    private static final Deque<Request> QUEUE = new ArrayDeque<>();
    private static Request active;
    private static BatchRequest activeBatch;
    private static String activeRequestId = "";
    private static String activeTicket = "";
    private static String activeBatchTicket = "";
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
        boolean batch = entries.size() > 1;
        String batchSourceDrive = null;
        for (VirtualFileSystem.Entry entry : entries) {
            if (entry == null) {
                return false;
            }
            if (entry.folder) {
                batch = true;
            }
            String sourceDrive = entry.driveId == null || entry.driveId.isEmpty()
                    ? DriveKey.driveIdOf(entry.id) : entry.driveId;
            if (sourceDrive.equals(targetDrive)) {
                return false;
            }
            if (batchSourceDrive == null) {
                batchSourceDrive = sourceDrive;
            } else if (!batchSourceDrive.equals(sourceDrive)) {
                return false;
            }
        }
        if (batch) {
            return beginBatch(entries, targetKey, targetDrive, batchSourceDrive, transferAllMode);
        }
        Map<String, Request> groups = new LinkedHashMap<>();
        for (VirtualFileSystem.Entry entry : entries) {
            if (entry.folder || entry.itemKey == null) {
                return false;
            }
            String sourceDrive = entry.driveId == null || entry.driveId.isEmpty()
                    ? DriveKey.driveIdOf(entry.id) : entry.driveId;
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

    /** 多选/文件夹：一次批量预检，不在客户端按 ItemKey 分项。 */
    private static boolean beginBatch(List<VirtualFileSystem.Entry> entries, String targetKey,
                                      String targetDrive, String sourceDrive,
                                      boolean transferAllMode) {
        if (sourceDrive == null || sourceDrive.equals(targetDrive)) {
            return false;
        }
        PlayerDisk mirror = DiskClient.diskFor(sourceDrive);
        if (mirror == null) {
            return false;
        }
        Set<String> keys = new LinkedHashSet<>();
        for (VirtualFileSystem.Entry entry : entries) {
            if (entry == null || entry.id == null || entry.id.isEmpty()) {
                return false;
            }
            String nodeId = DriveKey.strip(entry.id);
            if (entry.folder) {
                if (!mirror.isFolder(nodeId) || mirror.isUnderRecycleBin(nodeId)) {
                    return false;
                }
            } else if (mirror.file(nodeId) == null || mirror.isUnderRecycleBin(nodeId)) {
                return false;
            }
            keys.add(entry.id);
        }
        if (keys.isEmpty() || keys.size() > CrossDriveTransfer.MAX_BATCH_SELECTIONS) {
            return false;
        }
        activeBatch = new BatchRequest(sourceDrive, targetDrive, targetKey,
                new ArrayList<>(keys), transferAllMode);
        activeRequestId = UUID.randomUUID().toString();
        activeTicket = "";
        activeBatchTicket = "";
        active = null;
        QUEUE.clear();
        if (transferAllMode) {
            DiskClient.crossDriveBatchTransfer(sourceDrive, targetDrive, targetKey,
                    activeRequestId, activeBatch.sourceKeys());
        } else {
            DiskClient.crossDriveBatchCopy(sourceDrive, targetDrive, targetKey,
                    activeRequestId, activeBatch.sourceKeys());
        }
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
        if (requestId == null || requestId.isEmpty()
                || !activeRequestId.equals(requestId)) {
            return;
        }
        if (activeBatch != null) {
            onBatchServerState(ticket, plan);
            return;
        }
        if (active == null) {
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
        // 别名去留由来源盘设置决定，客户端永远不展示“保留哪一个”的选择。
        aliasCount = 0;
        maxQuantity = parsed[2];
        transferAll = parsed[3] != 0L;
        FileExplorerController controller = focusController();
        if (controller == null) {
            cancelActive();
            return;
        }
        controller.showCrossDrivePrompt(active, ticket, available, aliasCount, maxQuantity,
                transferAll);
    }

    private static void onBatchServerState(String ticket, String plan) {
        BatchPlan parsed = BatchPlan.parse(plan);
        if (parsed == null || ticket == null || ticket.isEmpty()) {
            activeBatch = null;
            activeRequestId = "";
            return;
        }
        activeBatchTicket = ticket;
        PromptPolicy.Decision policy = activeBatch.transferAll()
                ? ExplorerPreferences.prompts().crossDriveBatchTransfer()
                : ExplorerPreferences.prompts().crossDriveBatchCopy();
        if (policy != PromptPolicy.Decision.ASK) {
            confirm(0L, policy == PromptPolicy.Decision.CONFIRM ? "remove" : "cancel");
            return;
        }
        FileExplorerController controller = focusController();
        if (controller == null) {
            cancelActive();
            return;
        }
        controller.showCrossDriveBatchPrompt(activeBatch, ticket, parsed);
    }

    private static FileExplorerController focusController() {
        FileExplorerController controller = FileExplorerWindow.focused();
        if (controller != null) {
            // 多个资源管理器窗口时，确认框所在 Document 必须先置前；AUI 的 z-index 跨不了
            // Document，只有提高 body translateZ 才能保证列表里的独立 item 绘制不会盖住弹窗。
            FileExplorerWindow.focus(controller);
        }
        return controller;
    }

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

    /** 提交确认；关闭框与发送是同一个动作。 */
    static void confirm(long quantity, String choice) {
        boolean cancel = "cancel".equals(choice);
        if (activeBatch != null) {
            if (activeBatchTicket.isEmpty()) {
                activeBatch = null;
                activeRequestId = "";
                return;
            }
            String ticket = activeBatchTicket;
            activeBatchTicket = "";
            activeRequestId = "";
            activeBatch = null;
            DiskClient.confirmCrossDrive(ticket, 0L, choice);
            return;
        }
        if (activeTicket.isEmpty()) {
            return;
        }
        String ticket = activeTicket;
        activeTicket = "";
        activeRequestId = "";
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
        if (!activeBatchTicket.isEmpty()) {
            String ticket = activeBatchTicket;
            activeBatchTicket = "";
            DiskClient.confirmCrossDrive(ticket, 0L, "cancel");
        }
        if (!activeTicket.isEmpty()) {
            String ticket = activeTicket;
            activeTicket = "";
            DiskClient.confirmCrossDrive(ticket, 0L, "cancel");
        }
        activeRequestId = "";
        active = null;
        activeBatch = null;
        QUEUE.clear();
    }

    static void forget() {
        QUEUE.clear();
        active = null;
        activeBatch = null;
        activeRequestId = "";
        activeTicket = "";
        activeBatchTicket = "";
    }

    record Request(String sourceDrive, String targetDrive, String targetFolderKey,
                   String sourceFileKey, ItemKey key, String name) {
    }

    record BatchRequest(String sourceDrive, String targetDrive, String targetFolderKey,
                        List<String> sourceKeys, boolean transferAll) {
    }

    /** 服务端批量计划：只包含数量，不包含可被客户端改写的物品清单。 */
    record BatchPlan(boolean copy, long missingKinds, long existingKinds, long plannedTotal,
                     long availableTotal, long sourceFiles) {
        static BatchPlan parse(String plan) {
            if (plan == null || !plan.startsWith("b1|")) {
                return null;
            }
            String[] parts = plan.split("\\|", -1);
            if (parts.length != 7) {
                return null;
            }
            try {
                int copy = Integer.parseInt(parts[1]);
                long missing = Long.parseLong(parts[2]);
                long existing = Long.parseLong(parts[3]);
                long planned = Long.parseLong(parts[4]);
                long available = Long.parseLong(parts[5]);
                long files = Long.parseLong(parts[6]);
                if ((copy != 0 && copy != 1) || missing < 0L || existing < 0L
                        || planned < 0L || available < 0L || files < 0L) {
                    return null;
                }
                return new BatchPlan(copy == 1, missing, existing, planned, available, files);
            } catch (NumberFormatException malformed) {
                return null;
            }
        }
    }
}
