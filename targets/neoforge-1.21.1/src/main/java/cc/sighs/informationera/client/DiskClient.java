package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.DriveKey;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.net.DiskRequestPacket;
import cc.sighs.informationera.net.DiskStateHandler;
import cc.sighs.informationera.net.PathRuleRequest;
import cc.sighs.informationera.net.RequestType;
import cc.sighs.informationera.server.PathRule;
import com.sighs.apricityui.ui.ToastManager;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 客户端与服务端之间的唯一通道。
 *
 * <p>界面任何「写」动作都走这里发请求，然后等服务端回推权威状态。本类同时负责在状态
 * 到达时重建所有已打开窗口的视图模型，因此界面不需要关心同步细节。
 *
 * <p>这里刻意不缓存任何可变的业务状态：唯一的状态是服务端镜像
 * （{@link DiskStateHandler#mirror()}），视图由它每次重新投影。
 */
public final class DiskClient {

    /** 最近一次被操作聚焦的文件夹，作为「资源管理器当前显示文件夹」的记录。 */
    private static volatile String focusedFolderId = DiskFolder.HOST_ID;
    /** 是否至少打开过一个窗口。用于判断「当前没有打开资源管理器」。 */
    private static volatile boolean anyWindowOpen;

    private DiskClient() {
    }

    // ---------------------------------------------------------------- 请求发送

    public static void open() {
        send(new DiskRequestPacket(RequestType.OPEN));
    }

    public static void createFolder(String parentId, String name) {
        send(new DiskRequestPacket(RequestType.CREATE_FOLDER, nz(parentId, DiskFolder.ROOT_ID), nz(name, "")));
    }

    public static void rename(String nodeId, String newName) {
        send(new DiskRequestPacket(RequestType.RENAME, nz(nodeId, ""), nz(newName, "")));
    }

    public static void move(List<String> nodeIds, String targetFolderId) {
        send(withTarget(RequestType.MOVE, targetFolderId, nodeIds));
    }

    public static void copy(List<String> nodeIds, String targetFolderId) {
        send(withTarget(RequestType.COPY, targetFolderId, nodeIds));
    }

    public static void toRecycleBin(List<String> nodeIds) {
        send(new DiskRequestPacket(RequestType.TO_RECYCLE, nodeIds));
    }

    public static void restore(String nodeId) {
        send(new DiskRequestPacket(RequestType.RESTORE, List.of(nz(nodeId, ""))));
    }

    public static void restoreAll() {
        restoreAll(DriveKey.CARD);
    }

    /** 还原指定磁盘回收站里的全部顶层条目。 */
    public static void restoreAll(String driveId) {
        String prefix = DriveKey.CARD.equals(driveId) ? "" : driveId + ":";
        List<String> ids = new ArrayList<>();
        PlayerDisk disk = diskFor(driveId);
        if (disk != null) {
            for (String id : disk.childrenOf(DiskFolder.RECYCLE_ID)) {
                ids.add(prefix + id);
            }
        }
        send(new DiskRequestPacket(RequestType.RESTORE, ids));
    }

    /** 按磁盘身份取客户端镜像；卡盘与背包盘共用一套只读投影。 */
    public static PlayerDisk diskFor(String driveId) {
        if (driveId == null || DriveKey.CARD.equals(driveId)) {
            return DiskStateHandler.mirror();
        }
        for (DriveMount mount : DiskStateHandler.extraDrives()) {
            if (mount.id().equals(driveId)) {
                return mount.disk();
            }
        }
        return null;
    }

    public static void purge(List<String> nodeIds) {
        send(new DiskRequestPacket(RequestType.PURGE, nodeIds));
    }

    public static void emptyRecycleBin() {
        emptyRecycleBin(DriveKey.CARD);
    }

    /** 清空指定磁盘的回收站；多磁盘时必须带身份，不能误清另一块盘。 */
    public static void emptyRecycleBin(String driveId) {
        send(new DiskRequestPacket(RequestType.EMPTY_RECYCLE, nz(driveId, DriveKey.CARD)));
    }

    /** 修改指定磁盘的名称；背包磁盘会改背包物品的自定义名。 */
    public static void renameDisk(String driveId, String newName) {
        send(new DiskRequestPacket(RequestType.RENAME_DISK, nz(driveId, DriveKey.CARD),
                nz(newName, "")));
    }

    /**
     * 把指定槽位的物品存入磁盘。
     *
     * @param folderId 目标文件夹；null 表示用聚焦文件夹，再回退到下载目录
     * @param slots    槽位索引列表（玩家当前菜单的 slot index）
     */
    /**
     * 把指定槽位的物品存入磁盘。
     *
     * <p>参数按「槽位索引, 物品显示名」成对传递。名称由客户端提供，因为物品的本地化名
     * 只有客户端知道（服务端拿不到玩家的语言）；服务端把它当作新文件的显示名。
     *
     * @param folderId 目标文件夹；null 表示用聚焦文件夹，再回退到根目录
     * @param slots    槽位索引列表（玩家当前菜单的 slot index）
     * @param names    与 slots 一一对应的显示名；可为 null 或元素为空
     */
    public static void deposit(String folderId, List<Integer> slots, List<String> names) {
        if (slots == null || slots.isEmpty()) {
            return;
        }
        List<String> args = new ArrayList<>(slots.size() * 2 + 1);
        args.add(resolveTargetFolder(folderId));
        for (int i = 0; i < slots.size(); i++) {
            args.add(String.valueOf(slots.get(i)));
            String name = names != null && i < names.size() ? names.get(i) : null;
            args.add(name == null ? "" : name);
        }
        send(new DiskRequestPacket(RequestType.DEPOSIT, args));
    }

    /** 不带显示名的入库。 */
    public static void deposit(String folderId, List<Integer> slots) {
        deposit(folderId, slots, null);
    }

    /**
     * 把菜单当前 carried 物品直接存入指定文件夹。
     *
     * <p>客户端只声明「点击时看到的是哪一堆」：item、组件、数量和菜单 id 都只是陈旧性
     * 校验的输入；服务端重新读取真实 carried 并以此为准，部分接收时只扣实际入库量。
     */
    public static void depositCarried(String folderId, ItemKey key, int count, String displayName,
                                      int menuId) {
        if (key == null || count <= 0) {
            return;
        }
        send(new DiskRequestPacket(RequestType.DEPOSIT_CARRIED,
                resolveTargetFolder(folderId), key.itemId(), key.nbt(),
                String.valueOf(count), String.valueOf(menuId),
                nz(displayName, "")));
    }

    /** 把磁盘里的一种物品取出到某个槽位；数量由服务端按槽位上限决定。 */
    public static void withdraw(ItemKey key, int slotIndex, long wanted) {
        withdraw(key, slotIndex, wanted, null);
    }

    /**
     * 把磁盘里的一种物品取出到某个槽位，并带上玩家点选的文件 id。
     *
     * <p>文件 id 只用于让服务端判断「这次取出会不会清空多个别名」以及确认时保留哪一个；
     * 服务端会重新验证归属，客户端伪造没有意义。
     */
    public static void withdraw(ItemKey key, int slotIndex, long wanted, String fileId) {
        withdraw(key, slotIndex, wanted, fileId, DriveKey.CARD);
    }

    /**
     * 把磁盘里的一种物品取出到某个槽位，并带上玩家点选的文件 id 与来源磁盘身份。
     *
     * <p>文件 id 只用于让服务端判断「这次取出会不会清空多个别名」以及确认时保留哪一个；
     * 服务端会重新验证归属，客户端伪造没有意义。磁盘身份用于在卡盘和背包盘之间路由。
     */
    public static void withdraw(ItemKey key, int slotIndex, long wanted, String fileId, String driveId) {
        if (key == null || slotIndex < 0) {
            return;
        }
        String requestId = WithdrawAliasPrompt.expect(fileId, driveId);
        send(new DiskRequestPacket(RequestType.WITHDRAW,
                key.itemId(), key.nbt(), String.valueOf(slotIndex), String.valueOf(Math.max(1L, wanted)),
                nz(fileId, ""), requestId, nz(driveId, DriveKey.CARD)));
    }

    /**
     * 把磁盘里的一种物品取出到玩家物品栏（自动合并进已有堆叠）。
     *
     * @param wanted 想取出的数量；传 0 表示由服务端按该物品的一个堆叠上限决定
     */
    public static void withdrawToInventory(ItemKey key, long wanted) {
        withdrawToInventory(key, wanted, null);
    }

    /**
     * 把磁盘里的一种物品取出到玩家物品栏，并带上玩家点选的文件 id。
     *
     * <p>如果这次取出会清空库存且存在多个文件别名，服务端不移动物品，而是返回确认票据；
     * 客户端随后弹出一个确认框，由 {@link #confirmWithdrawAlias} 提交选择。
     */
    public static void withdrawToInventory(ItemKey key, long wanted, String fileId) {
        withdrawToInventory(key, wanted, fileId, DriveKey.CARD);
    }

    /**
     * 把磁盘里的一种物品取出到玩家物品栏，并带上玩家点选的文件 id 与来源磁盘身份。
     *
     * <p>如果这次取出会清空库存且存在多个文件别名，服务端不移动物品，而是返回确认票据；
     * 客户端随后弹出一个确认框，由 {@link #confirmWithdrawAlias} 提交选择。
     */
    public static void withdrawToInventory(ItemKey key, long wanted, String fileId, String driveId) {
        if (key == null) {
            return;
        }
        String requestId = WithdrawAliasPrompt.expect(fileId, driveId);
        send(new DiskRequestPacket(RequestType.WITHDRAW_TO_INVENTORY,
                key.itemId(), key.nbt(), String.valueOf(Math.max(0L, wanted)), nz(fileId, ""),
                requestId, nz(driveId, DriveKey.CARD)));
    }

    /**
     * 提交确认：{@code choice} 为 {@code remove} / {@code keep} / {@code cancel}。
     *
     * <p>票据由服务端一次性校验；双击确认时只有第一次会生效。
     */
    public static void confirmWithdrawAlias(String ticket, String choice, String keepFileId) {
        if (ticket == null || ticket.isEmpty() || choice == null || choice.isEmpty()) {
            return;
        }
        send(new DiskRequestPacket(RequestType.WITHDRAW_CONFIRM,
                ticket, choice, nz(keepFileId, "")));
    }

    // ---------------------------------------------------------------- 跨盘真实转移

    /** 跨盘复制预检：只签发票据和数量计划，不移动物品。 */
    public static void crossDriveCopy(String sourceDrive, String targetDrive,
                                      String targetFolderKey, String requestId,
                                      String sourceFileKey) {
        crossDrivePreflight(RequestType.CROSS_DRIVE_COPY, sourceDrive, targetDrive,
                targetFolderKey, requestId, sourceFileKey);
    }

    /** 跨盘剪切/拖动预检：请求全部数量，只签发票据。 */
    public static void crossDriveTransfer(String sourceDrive, String targetDrive,
                                          String targetFolderKey, String requestId,
                                          String sourceFileKey) {
        crossDrivePreflight(RequestType.CROSS_DRIVE_TRANSFER, sourceDrive, targetDrive,
                targetFolderKey, requestId, sourceFileKey);
    }

    private static void crossDrivePreflight(int kind, String sourceDrive, String targetDrive,
                                            String targetFolderKey, String requestId,
                                            String sourceFileKey) {
        if (sourceDrive == null || sourceDrive.isEmpty() || targetDrive == null
                || targetDrive.isEmpty() || targetFolderKey == null || targetFolderKey.isEmpty()
                || requestId == null || requestId.isEmpty() || sourceFileKey == null
                || sourceFileKey.isEmpty()) {
            return;
        }
        send(new DiskRequestPacket(kind, sourceDrive, targetDrive, targetFolderKey,
                requestId, sourceFileKey));
    }

    /** 多选/文件夹整批复制预检；服务端枚举子树并返回一个批量票据。 */
    public static void crossDriveBatchCopy(String sourceDrive, String targetDrive,
                                           String targetFolderKey, String requestId,
                                           List<String> sourceKeys) {
        crossDriveBatchPreflight(RequestType.CROSS_DRIVE_BATCH_COPY, sourceDrive, targetDrive,
                targetFolderKey, requestId, sourceKeys);
    }

    /** 多选/文件夹整批剪切/拖动预检；一次确认，不逐项提示。 */
    public static void crossDriveBatchTransfer(String sourceDrive, String targetDrive,
                                               String targetFolderKey, String requestId,
                                               List<String> sourceKeys) {
        crossDriveBatchPreflight(RequestType.CROSS_DRIVE_BATCH_TRANSFER, sourceDrive, targetDrive,
                targetFolderKey, requestId, sourceKeys);
    }

    private static void crossDriveBatchPreflight(int kind, String sourceDrive, String targetDrive,
                                                 String targetFolderKey, String requestId,
                                                 List<String> sourceKeys) {
        if (sourceDrive == null || sourceDrive.isEmpty() || targetDrive == null
                || targetDrive.isEmpty() || targetFolderKey == null || targetFolderKey.isEmpty()
                || requestId == null || requestId.isEmpty()
                || sourceKeys == null || sourceKeys.isEmpty()) {
            return;
        }
        List<String> args = new ArrayList<>(5 + sourceKeys.size());
        args.add(sourceDrive);
        args.add(targetDrive);
        args.add(targetFolderKey);
        args.add(requestId);
        args.add("");
        for (String key : sourceKeys) {
            if (key != null && !key.isEmpty()) {
                args.add(key);
            }
        }
        if (args.size() <= 5) {
            return;
        }
        send(new DiskRequestPacket(kind, args));
    }

    /**
     * 确认跨盘票据。
     *
     * @param quantity 复制时滑条选择的数量；剪切/拖动会忽略它
     * @param choice   {@code keep} / {@code remove} / {@code cancel}
     */
    public static void confirmCrossDrive(String ticket, long quantity, String choice) {
        if (ticket == null || ticket.isEmpty() || choice == null || choice.isEmpty()) {
            return;
        }
        send(new DiskRequestPacket(RequestType.CROSS_DRIVE_CONFIRM, ticket,
                String.valueOf(Math.max(0L, quantity)), choice));
    }

    // ---------------------------------------------------------------- 设备插槽

    /**
     * 问一次设备与磁盘状态。
     *
     * <p>不产生任何变更、也不会报错（没插卡时只是回一份空状态），所以可以放心地在进世界、
     * 开容器界面时随手调用，用不着担心弹提示。
     */
    public static void requestStatus() {
        send(new DiskRequestPacket(RequestType.STATUS));
    }

    /** 轻量刷新：只更新设备插槽和背包磁盘列表，不重传储存卡正文。 */
    public static void requestDrives() {
        send(new DiskRequestPacket(RequestType.DRIVES));
    }

    /**
     * 把设备插槽与玩家物品栏的一个槽位整体互换。
     *
     * <p>这是唯一一个没插卡也能发的请求——插卡本身就是这么插进去的。
     *
     * @param slotId         设备槽位标识：{@code card} 或 {@code module0}/{@code module1}
     * @param inventoryIndex 玩家物品栏自己的容器下标（0–35 是快捷栏与主物品栏）
     */
    public static void swapSlot(String slotId, int inventoryIndex) {
        swapSlot(slotId, inventoryIndex, "");
    }

    /**
     * 换槽并携带客户端看到的槽位物品令牌。服务端在槽位已被其它操作改变时拒绝，
     * 避免陈旧请求把另一件卡/芯片换走。
     */
    public static void swapSlot(String slotId, int inventoryIndex, String expectedToken) {
        if (slotId == null || slotId.isEmpty() || inventoryIndex < 0) {
            return;
        }
        send(new DiskRequestPacket(RequestType.SWAP_SLOT, slotId,
                String.valueOf(inventoryIndex), expectedToken == null ? "" : expectedToken));
    }

    /**
     * 保存自动归类规则与开关；线上格式由 {@link PathRuleRequest} 统一生成。
     *
     * @param chipId           当前设备里芯片的稳定身份；服务端要求它与真实芯片一致
     * @param revision         面板载入时的服务端版本；过期提交会被整份拒绝
     * @param rootDestination  根目录兜底规则的目标；其它字段由服务端固定
     * @param rootPath         根目标的恢复名称链
     */
    public static void updatePathRules(UUID chipId, boolean enabled, boolean autoCreateFolders,
                                       int revision, String rootDiskId, String rootDestination,
                                       List<String> rootPath, boolean specialEnabled, String specialMode,
                                       boolean specialUseAutoCategorizationFolder, String specialDiskId,
                                       List<PathRule> rules) {
        send(new DiskRequestPacket(RequestType.PATH_RULES,
                PathRuleRequest.encode(enabled, autoCreateFolders, revision, chipId, rootDiskId,
                        rootDestination, rootPath, specialEnabled, specialMode,
                        specialUseAutoCategorizationFolder, specialDiskId, rules)));
    }

    /** 初始化当前已装空白芯片；chip id 必须来自服务端下发的设备状态。 */
    public static void initializePathRuleChip(UUID chipId, String mode,
                                              boolean useAutoCategorizationFolder) {
        if (chipId == null || mode == null || mode.isBlank()) {
            return;
        }
        send(new DiskRequestPacket(RequestType.PATH_RULE_INIT, chipId.toString(), mode,
                useAutoCategorizationFolder ? "1" : "0"));
    }

    /** 请求把指定芯片/磁盘规则容器载入编辑器；不会写入任何规则。 */
    public static void requestRuleContainer(String containerKey) {
        if (containerKey == null || containerKey.isBlank()) {
            return;
        }
        send(new DiskRequestPacket(RequestType.PATH_RULE_LOAD, containerKey));
    }

    /** 保存可移植路径规则到指定容器；来源容器用于授权和目标 revision 独立校验。 */
    public static void savePathRules(String sourceKey, String targetKey, boolean enabled,
                                     boolean autoCreateFolders, int targetRevision, int sourceRevision,
                                     List<String> rootPath, boolean specialEnabled, String specialMode,
                                     boolean specialUseAutoCategorizationFolder,
                                     List<PathRule> rules) {
        send(new DiskRequestPacket(RequestType.PATH_RULES,
                PathRuleRequest.encodeContainer(sourceKey, targetKey, enabled, autoCreateFolders,
                        targetRevision, sourceRevision, rootPath, specialEnabled, specialMode,
                        specialUseAutoCategorizationFolder, rules)));
    }

    /**
     * 目标文件夹决议：显式指定 &gt; 聚焦窗口当前文件夹 &gt; 根目录。
     *
     * <p>最后那一条就是「没打开资源管理器窗口时物品进入根目录」的落地处。
     */
    public static String resolveTargetFolder(String explicit) {
        if (explicit != null && !explicit.isEmpty()) {
            return DiskFolder.HOST_ID.equals(explicit) ? DiskStateHandler.defaultDriveRootKey() : explicit;
        }
        String focused = focusedFolderId;
        if (anyWindowOpen && focused != null && !focused.isEmpty()
                && !DiskFolder.HOST_ID.equals(focused)) {
            return focused;
        }
        return DiskStateHandler.defaultDriveRootKey();
    }

    /** 界面导航到某文件夹时记录焦点。 */
    public static void setFocusedFolder(String folderId) {
        if (folderId != null && !folderId.isEmpty()) {
            focusedFolderId = folderId;
        }
    }

    public static String focusedFolder() {
        return focusedFolderId;
    }

    public static void setAnyWindowOpen(boolean open) {
        anyWindowOpen = open;
    }

    public static boolean anyWindowOpen() {
        return anyWindowOpen;
    }

    // ---------------------------------------------------------------- 状态接收

    /**
     * 服务端状态到达：重建所有窗口的视图。
     * 由 {@link InformationEraClientEvents} 在客户端初始化时注册到网络层。
     */
    public static void onStateUpdated(PlayerDisk mirror, List<DriveMount> extraDrives,
                                      boolean ok, String messageKey, String messageArg) {
        // 一块盘都没有之后资源管理器就没内容可看，把窗口一并收掉，免得留个空壳在屏幕上。
        if (!DiskStateHandler.hasAnyDrive() && FileExplorerWindow.windowCount() > 0) {
            FileExplorerWindow.closeAll();
        }
        HolderLookup.Provider registries = registryProvider();
        Set<String> cut = FileExplorerWindow.cutIds();
        VirtualFileSystem view = VirtualFileSystem.project(mirror, extraDrives, registries, cut);
        FileExplorerWindow.applyView(view);
        PathRulesController.onViewReplaced();
        if (!ok && messageKey != null && !messageKey.isEmpty()) {
            showMessage(messageKey, messageArg);
        }
    }

    /** 状态包里的确认票据：只有请求标识匹配当前取出操作时才弹确认框。 */
    public static void onWithdrawPromptState(String requestId, String ticket, int aliasCount) {
        WithdrawAliasPrompt.onServerState(requestId, ticket, aliasCount);
    }

    /** 跨盘票据/计划到达：匹配客户端请求标识后弹出确认框。 */
    public static void onCrossDrivePromptState(String requestId, String ticket, String plan) {
        CrossDrivePrompt.onServerState(requestId, ticket, plan);
    }

    /** 离开世界/拔卡时丢弃尚未完成的确认上下文。 */
    public static void forgetWithdrawPrompt() {
        WithdrawAliasPrompt.forget();
        CrossDrivePrompt.forget();
        FileExplorerWindow.discardCrossDrivePrompts();
    }

    /** 提示消息：优先走 AUI 的 Toast，避免依赖界面是否打开。 */
    public static void showMessage(String messageKey, String messageArg) {
        String text = messageArg == null || messageArg.isEmpty()
                ? FileExplorerText.t(messageKey)
                : FileExplorerText.t(messageKey, messageArg);
        ToastManager.show(text);
    }

    public static void showStatus(String text) {
        if (text != null && !text.isEmpty()) {
            ToastManager.show(text);
        }
    }

    public static HolderLookup.Provider registryProvider() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) {
            return mc.level.registryAccess();
        }
        if (mc.player != null) {
            return mc.player.registryAccess();
        }
        return null;
    }

    private static DiskRequestPacket withTarget(int kind, String targetFolderId, List<String> nodeIds) {
        List<String> args = new ArrayList<>(nodeIds == null ? 1 : nodeIds.size() + 1);
        args.add(resolveTargetFolder(targetFolderId));
        if (nodeIds != null) {
            args.addAll(nodeIds);
        }
        return new DiskRequestPacket(kind, args);
    }

    private static void send(DiskRequestPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        packet.sendToServer();
    }

    private static String nz(String value, String fallback) {
        return value == null ? fallback : value;
    }

    /** 供界面判断是否已经拿到过服务端状态。 */
    public static boolean hasState() {
        return DiskStateHandler.mirror() != null;
    }
}
