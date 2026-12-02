package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DiskFile;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;

import java.util.UUID;

/**
 * 「取出并移出库存」确认框的客户端交接点。
 *
 * <p>资源管理器发出取出请求前在这里登记被点选的文件（以及一个随机请求标识）。服务端若判定
 * 需要确认，会在状态包里带回票据、受影响引用数和同一个请求标识；只有标识匹配时才弹出确认框，
 * 因此乱序到达的旧状态包不会把票据弹到新的操作上。
 *
 * <p>这里不保存任何可被篡改的业务决定：保留文件只作为请求上下文用于显示，服务端仍以票据里
 * 绑定的文件为准。
 */
final class WithdrawAliasPrompt {

    private static Pending pending;

    private WithdrawAliasPrompt() {
    }

    /**
     * 登记一次取出操作的上下文，并返回要随请求发送的随机标识。
     *
     * <p>没有文件 id（例如旧调用点）时不登记，也就不可能触发别名确认。
     */
    static String expect(String fileId) {
        return expect(fileId, cc.sighs.informationera.disk.DriveKey.CARD);
    }

    static String expect(String fileId, String driveId) {
        String drive = driveId == null || driveId.isEmpty()
                ? cc.sighs.informationera.disk.DriveKey.CARD : driveId;
        // 新的取出动作会顶掉服务端的旧票据；旧确认框必须先收起，避免玩家对着失效票据点确认。
        FileExplorerWindow.discardWithdrawAliasPrompts();
        pending = null;
        if (fileId == null || fileId.isEmpty()) {
            return "";
        }
        PlayerDisk mirror = DiskClient.diskFor(drive);
        DiskFile file = mirror == null ? null
                : mirror.file(cc.sighs.informationera.disk.DriveKey.strip(fileId));
        if (file == null) {
            return "";
        }
        String requestId = UUID.randomUUID().toString();
        pending = new Pending(requestId, fileId, drive, file.key(), file.name(),
                mirror.quantityOf(file.key()));
        return requestId;
    }

    /**
     * 状态包到达：请求标识匹配时才消费上下文并弹出确认框。
     *
     * <p>票据为空表示服务端直接执行了取出（不需要确认），这里只负责清掉上下文。
     */
    static void onServerState(String requestId, String ticket, int aliasCount) {
        if (requestId == null || requestId.isEmpty()) {
            return;
        }
        Pending context = pending;
        if (context == null || !context.requestId.equals(requestId)) {
            return;
        }
        pending = null;
        if (ticket == null || ticket.isEmpty()) {
            return;
        }
        PlayerDisk mirror = DiskClient.diskFor(context.driveId);
        if (mirror == null || mirror.file(
                cc.sighs.informationera.disk.DriveKey.strip(context.fileId)) == null) {
            // 点选文件在状态包到达前已经被删除/移走：票据已无意义，交给服务端过期。
            return;
        }
        FileExplorerController controller = FileExplorerWindow.focused();
        if (controller != null) {
            controller.showWithdrawAliasPrompt(ticket, aliasCount, context);
        }
    }

    /** 客户端离开世界/窗口全部关闭时丢弃未完成的上下文。 */
    static void forget() {
        pending = null;
    }

    /** 一次取出请求的显示上下文；只用于确认框文案，不参与服务端判定。 */
    static final class Pending {
        final String requestId;
        final String fileId;
        final String driveId;
        final ItemKey key;
        final String name;
        final long count;

        Pending(String requestId, String fileId, String driveId, ItemKey key, String name, long count) {
            this.requestId = requestId;
            this.fileId = fileId;
            this.driveId = driveId;
            this.key = key;
            this.name = name;
            this.count = count;
        }
    }
}
