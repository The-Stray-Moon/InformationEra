package cc.sighs.informationera.net;

import cc.sighs.informationera.client.DiskClient;
import cc.sighs.informationera.client.DriveMount;
import cc.sighs.informationera.client.PathRuleChipInitPrompt;
import cc.sighs.informationera.client.PathRulesController;
import cc.sighs.informationera.client.ShareWindowController;
import cc.sighs.informationera.disk.DiskCodec;
import cc.sighs.informationera.item.ModItems;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.util.DeviceSlots;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

/**
 * 客户端侧的权威状态接收端。
 *
 * <p>服务端每次操作成功后都会推一份完整状态：储存卡磁盘镜像、背包磁盘镜像 + 设备插槽。
 * 这里解码成本地只读镜像，再交给 {@link DiskClient} 重建所有已打开窗口的视图。不做增量猜测，
 * 避免界面与服务端不一致。
 */
public final class DiskStateHandler {

    /** 当前客户端持有的磁盘镜像；没插卡或从未收到过状态时为 null。 */
    private static volatile PlayerDisk mirror;
    /** 当前客户端持有的非储存卡磁盘镜像；没有可用磁盘时为空。 */
    private static volatile List<DriveMount> extraDrives = List.of();
    /** 上一份成功应用的非储存卡载荷，用于跳过没有变化的周期刷新，避免每秒重建界面/清空选择。 */
    private static volatile String lastExtraDrives = "";
    private static volatile String lastDevice = "";
    /** 当前客户端持有的设备插槽镜像（插卡区的卡 + 功能模块）。 */
    private static volatile DeviceSlots device = new DeviceSlots();

    private DiskStateHandler() {
    }

    public static void apply(DiskStatePacket packet) {
        // 网络回调不保证在客户端线程上，碰 UI 前先切回客户端线程。
        Minecraft.getInstance().execute(() -> {
            device = DeviceSlots.decode(packet.device(), DiskClient.registryProvider());
            boolean anchorInstalled = device.locatorAnchor().is(ModItems.LOCATOR_ANCHOR.get());
            if (!anchorInstalled) {
                // 锚已卸下：发生器面板不能继续展示旧能力。共享窗口保留，改为显示安装前置，
                // 让玩家在窗口内直接看到缺什么，而不是只在服务端请求后收到报错。
                cc.sighs.informationera.client.GeneratorPanelClient.close();
            }
            ShareWindowController.onLocatorAnchorChanged(anchorInstalled);
            // 空白芯片插入后的初始化提示必须独立于规则窗口：先按当前状态包决定是否弹出，
            // 再让规则窗口接收同一份快照（避免重复弹窗）。
            PathRuleChipInitPrompt.onServerState(packet.chipId(), packet.chipInitialized(), packet.ok(),
                    packet.messageKey(), packet.messageArg());
            PathRulesController.apply(packet.pathRules(), packet.chipId(), packet.chipInitialized(),
                    packet.chipInitMode(), packet.automaticRules(), packet.autoCreateFolders(),
                    packet.rulesRevision(), packet.ok(), packet.messageKey(), packet.messageArg());
            PathRulesController.applyContainers(packet.ruleContainers(), packet.ruleContainer());
            String payload = DiskPayload.decode(packet.payload());
            if (payload == null) {
                // 损坏、截断或超限的快照不能覆盖上一份有效镜像，也不能让界面误以为已更新。
                DiskClient.onStateUpdated(mirror, extraDrives, false,
                        "informationera.msg.disk_state_invalid", "");
                return;
            }
            PlayerDisk decoded = DiskCodec.decode(payload);
            if (decoded == null && !payload.isEmpty()) {
                DiskClient.onStateUpdated(mirror, extraDrives, false,
                        "informationera.msg.disk_state_invalid", "");
                return;
            }
            if (decoded != null) {
                mirror = decoded;
            } else if (device.cardCount() == 0) {
                // 没插卡：镜像清掉，界面不该还挂着上一张卡的内容。
                mirror = null;
            }
            List<DrivePayload.Drive> extra = DrivePayload.decode(packet.backpacks());
            if (extra != null) {
                List<DriveMount> mounts = new ArrayList<>(extra.size());
                for (DrivePayload.Drive drive : extra) {
                    mounts.add(new DriveMount(drive.driveId(), drive.iconKey(),
                            drive.displayName(), drive.disk(), drive.ownerId(), drive.ownerName(),
                            drive.shared(), drive.storageKey()));
                }
                extraDrives = List.copyOf(mounts);
                boolean unchanged = packet.ok() && packet.payload().isEmpty()
                        && packet.backpacks().equals(lastExtraDrives)
                        && packet.device().equals(lastDevice)
                        && (device.cardCount() == 0 || mirror != null);
                lastExtraDrives = packet.backpacks();
                lastDevice = packet.device();
                if (unchanged && (packet.crossRequestId() == null
                        || packet.crossRequestId().isEmpty())) {
                    // 周期刷新没有变化：不重建视图，避免每秒清空选择/滚动位置。
                    return;
                }
            }
            // 插着卡但 payload 为空 = 这只是一次设备状态查询，磁盘镜像保持不动。
            DiskClient.onStateUpdated(mirror, extraDrives, packet.ok(), packet.messageKey(),
                    packet.messageArg());
            // 先应用同一份状态包里的卡/背包镜像，确认框标题才能拿到最新实际磁盘名。
            DiskClient.onCrossDrivePromptState(packet.crossRequestId(), packet.crossTicket(),
                    packet.crossPlan());
            DiskClient.onWithdrawPromptState(packet.withdrawRequestId(),
                    packet.withdrawTicket(), packet.withdrawAliasCount());
            if (!hasAnyDrive()) {
                DiskClient.forgetWithdrawPrompt();
            }
        });
    }

    /** 当前镜像；没插卡或未收到过服务端状态时返回 null。 */
    public static PlayerDisk mirror() {
        return mirror;
    }

    /** 当前非储存卡磁盘镜像（只读）。 */
    public static List<DriveMount> extraDrives() {
        return extraDrives;
    }

    /** 设备插槽镜像：开始菜单据此渲染插卡区与功能模块区。 */
    public static DeviceSlots device() {
        return device;
    }

    /** 设备里是否插着储存卡：资源管理器按钮与开窗都看它。 */
    public static boolean cardInserted() {
        return device.cardCount() > 0;
    }

    /** 是否至少有一块盘可看（卡或背包）。 */
    public static boolean hasAnyDrive() {
        return cardInserted() || !extraDrives.isEmpty();
    }

    /** 当前默认磁盘根（优先卡，其次第一只背包），用于没有显式目标时的落点。 */
    public static String defaultDriveRootKey() {
        if (cardInserted()) {
            return cc.sighs.informationera.disk.DriveKey.rootKey(
                    cc.sighs.informationera.disk.DriveKey.CARD);
        }
        if (!extraDrives.isEmpty()) {
            return cc.sighs.informationera.disk.DriveKey.rootKey(extraDrives.get(0).id());
        }
        return cc.sighs.informationera.disk.DriveKey.rootKey(
                cc.sighs.informationera.disk.DriveKey.CARD);
    }

    public static boolean pathRuleChipInserted() {
        return device.chipCount() > 0;
    }
}
