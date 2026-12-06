package cc.sighs.informationera.net;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.CrossDriveTransfer;
import cc.sighs.informationera.disk.DiskCodec;
import cc.sighs.informationera.disk.DiskFile;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.DiskService;
import cc.sighs.informationera.disk.DriveKey;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.disk.WithdrawAliasConfirmation;
import cc.sighs.informationera.item.PathRuleChipData;
import cc.sighs.informationera.item.StorageCardItem;
import cc.sighs.informationera.server.PathRuleRouter;
import cc.sighs.informationera.server.PathRuleSpecial;
import cc.sighs.informationera.server.PathRuleStore;
import cc.sighs.informationera.server.RuleContainerKey;
import cc.sighs.informationera.server.RuleContainerService;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.server.disk.DiskBackend;
import cc.sighs.informationera.server.disk.PlayerDiskService;
import cc.sighs.informationera.util.ContainerTransferRules;
import cc.sighs.informationera.util.DeviceSlots;
import cc.sighs.informationera.util.DiskAccess;
import cc.sighs.informationera.util.ItemStacks;
import com.sighs.apricityui.network.api.INetworkContext;
import com.sighs.apricityui.network.api.NetworkManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.SlotItemHandler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 服务端业务入口：把客户端的意图翻译成对玩家磁盘的变更，然后回推权威状态。
 *
 * <p>这里是唯一可以改动物品库存的地方。客户端发来的参数一律重新校验（归属、数量、
 * 目标是否存在、槽位是否可放置），校验不过只回错误消息、不动数据。
 *
 * <p>磁盘不按玩家分片，而是按**设备里那张储存卡的 uuid** 分片：插了哪张卡，看到的就是
 * 哪块盘。因此除了换槽（插卡、装卸模块）和状态查询，所有请求都要求设备里插着卡。
 */
public final class DiskRequestDispatcher {

    /** 插卡区的槽位标识。 */
    private static final String SLOT_CARD = "card";
    /** 第三行唯一的定位锚槽位。 */
    private static final String SLOT_ANCHOR = "anchor";
    /** 功能模块区槽位标识的前缀，后面直接跟槽位号。 */
    private static final String SLOT_MODULE = "module";
    /** 服务端票据：每个玩家同时只有一张，短时有效，取用即失效。 */
    private static final WithdrawAliasConfirmation.Tickets WITHDRAW_TICKETS =
            new WithdrawAliasConfirmation.Tickets();
    private static final CrossDriveTransfer.Tickets CROSS_DRIVE_TICKETS =
            new CrossDriveTransfer.Tickets();
    private static final CrossDriveTransfer.BatchTickets CROSS_DRIVE_BATCH_TICKETS =
            new CrossDriveTransfer.BatchTickets();
    /** 每个玩家当前在规则编辑器里选择的容器；只影响下发快照，不是授权凭据。 */
    private static final Map<UUID, String> SELECTED_RULE_CONTAINER = new HashMap<>();

    private DiskRequestDispatcher() {
    }

    /**
     * 解析一块磁盘。返回 null 表示卡没插、磁盘已经不在玩家身上，或第三方磁盘已不可用。
     */
    private static DiskBackend resolveRef(ServerPlayer player, String driveOrKey) {
        return PlayerDiskService.resolveByDriveKey(player, driveOrKey);
    }

    /** 解析储存卡磁盘（规则保存/自动归类等固定作用于卡盘的操作）。 */
    private static PlayerDisk resolveCardDisk(ServerPlayer player) {
        DiskBackend backend = PlayerDiskService.resolveLocal(player, DiskId.CARD);
        return backend == null ? null : backend.disk();
    }

    /** 一组节点 key 必须属于同一块磁盘，避免一次操作跨盘改错。 */
    private static boolean sameDrive(List<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return true;
        }
        String drive = PlayerDiskService.normalizeDriveId(keys.get(0));
        if (drive == null) {
            return false;
        }
        for (String key : keys) {
            if (!drive.equals(PlayerDiskService.normalizeDriveId(key))) {
                return false;
            }
        }
        return true;
    }

    private static String inner(String key) {
        return DriveKey.strip(key);
    }

    public static void handle(DiskRequestPacket packet, INetworkContext context) {
        ServerPlayer player = context.sender();
        if (player == null) {
            // 客户端误收到 C2S 包，忽略。
            return;
        }
        MinecraftServer server = player.getServer();
        PlayerDiskStore store = PlayerDiskStore.get(server);
        if (store == null) {
            reply(player, null, null, OpResult.fail("informationera.msg.no_disk"), new ReplyInfo());
            return;
        }
        DeviceSlots device = store.deviceOf(player.getUUID());
        ensureChipIdentity(player, store, device);
        ReplyInfo info = new ReplyInfo();
        OpResult result;
        try {
            result = dispatch(packet, player, store, device, info);
        } catch (RuntimeException e) {
            // 单个坏请求不应该让界面彻底失去响应。
            result = OpResult.fail("informationera.msg.internal_error", e.getClass().getSimpleName());
        }
        PlayerDisk cardDisk = null;
        // 状态/轻量刷新只回设备与磁盘列表，不把整张储存卡正文再推一遍。
        if (result.isOk() && packet.kind() != RequestType.STATUS
                && packet.kind() != RequestType.DRIVES && device.cardCount() > 0) {
            DiskBackend card = resolveRef(player, DriveKey.CARD);
            if (card != null) {
                cardDisk = card.disk();
                applyCardNames(device, store);
                if (!info.noMutation) {
                    cardDisk.purgeExpiredRecycleEntries(System.currentTimeMillis());
                }
            }
        }
        if (result.isOk() && !info.noMutation) {
            store.markPlayerDirty(player.getUUID());
        }
        // 取出/换槽会把物品放进物品栏：把当前状态当作自动归类的新基线，否则玩家刚取出来的
        // 物品会在下一轮扫描被自动存回去。入库、删改等只会减少物品的请求不需要重置。
        if (result.isOk() && !info.noMutation && addsItemsToInventory(packet.kind())) {
            cc.sighs.informationera.server.PathRuleAutomation.resync(player);
        }
        reply(player, store, device, result, info);
    }

    /**
     * 一次请求的附加回包信息：确认票据、受影响引用数，以及客户端预检请求标识。
     *
     * <p>{@code noMutation} 用于预检和取消：这两种请求只读或只丢弃票据，不能顺手清理回收站、
     * 标记玩家脏数据或重置自动归类基线。
     */
    private static final class ReplyInfo {
        private String ticket = "";
        private int aliasCount;
        private String requestId = "";
        private boolean noMutation;
        /** 只回设备/磁盘列表，不回储存卡正文；用于周期刷新，避免大磁盘每秒重传。 */
        private boolean skipCard;
        /** 跨盘真实转移预检结果。 */
        private String crossTicket = "";
        private String crossPlan = "";
        private String crossRequestId = "";
    }

    private static boolean addsItemsToInventory(int kind) {
        return kind == RequestType.WITHDRAW
                || kind == RequestType.WITHDRAW_TO_INVENTORY
                || kind == RequestType.WITHDRAW_CONFIRM
                || kind == RequestType.SWAP_SLOT
                || kind == RequestType.PATH_RULES;
    }

    /**
     * 服务端在 tick 里主动改动了磁盘或物品栏时，把权威状态推回客户端。
     *
     * <p>自动归类发生在请求之外；不推这一份，资源管理器镜像和开始菜单会一直显示旧内容。
     */
    public static void pushState(ServerPlayer player) {
        if (player == null) {
            return;
        }
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return;
        }
        DeviceSlots device = store.deviceOf(player.getUUID());
        ensureChipIdentity(player, store, device);
        if (device.cardCount() > 0) {
            DiskBackend card = resolveRef(player, DriveKey.CARD);
            if (card != null) {
                applyCardNames(device, store);
            }
        }
        reply(player, store, device, OpResult.ok(""), new ReplyInfo());
    }

    /**
     * 保证设备里的每一枚芯片都有服务端分配的稳定身份，并把旧存档中该玩家的规则迁到它上面。
     *
     * <p>身份只在服务端生成：外部装入的新芯片即使客户端同时提交了任意 chip id，也会在这里
     * 得到自己的 UUID；之后客户端提交的 chip id 必须与真实安装的某一枚一致才可能读写规则。
     */
    private static void ensureChipIdentity(ServerPlayer player, PlayerDiskStore store, DeviceSlots device) {
        PathRuleStore rules = PathRuleStore.get(player.getServer());
        boolean dirty = false;
        for (int i = 0; i < device.chipCount(); i++) {
            ItemStack chip = device.chipAt(i);
            boolean assigned = !PathRuleChipData.hasUuid(chip);
            UUID chipId = PathRuleChipData.ensureUuid(chip);
            if (chipId == null) {
                continue;
            }
            dirty |= assigned;
            if (rules != null) {
                rules.migrateLegacy(chipId, player.getUUID());
            }
        }
        if (dirty) {
            store.markPlayerDirty(player.getUUID());
        }
    }

    /** 当前设备里的芯片身份（只包含真实安装、且已有 UUID 的芯片）。 */
    private static Set<UUID> installedChipIds(DeviceSlots device) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (int i = 0; i < device.chipCount(); i++) {
            UUID id = PathRuleChipData.uuid(device.chipAt(i));
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    /** 兼容旧协议的「当前芯片」：第一枚真实芯片。 */
    private static UUID installedChipId(DeviceSlots device) {
        return PathRuleChipData.uuid(device.pathRuleChip());
    }

    /**
     * 状态包里的「当前芯片」：优先第一枚尚未初始化的真实芯片，让多芯片时每一枚
     * 空白芯片都能触发初始化提示；全部初始化后再回到第一枚芯片。
     */
    private static UUID activeChipId(ServerPlayer player, DeviceSlots device) {
        UUID primary = installedChipId(device);
        PathRuleStore rules = PathRuleStore.get(player.getServer());
        if (rules == null) {
            return primary;
        }
        for (int i = 0; i < device.chipCount(); i++) {
            UUID id = PathRuleChipData.uuid(device.chipAt(i));
            if (id != null && !rules.containerState(RuleContainerKey.chip(id)).initialized()) {
                return id;
            }
        }
        return primary;
    }

    /** 把磁盘名同步到每一张真实卡上；tooltip 上的名字跟着磁盘改名走。 */
    private static void applyCardNames(DeviceSlots device, PlayerDiskStore store) {
        if (device == null || store == null) {
            return;
        }
        for (int i = 0; i < device.cardCount(); i++) {
            ItemStack card = device.cardAt(i);
            UUID cardId = StorageCardItem.ensureDiskId(card);
            if (cardId == null) {
                continue;
            }
            PlayerDisk disk = store.diskOfCard(cardId, StorageCardItem.defaultDiskName(cardId));
            StorageCardItem.applyDiskName(card, disk.diskName());
        }
        store.setDirty();
    }

    private static OpResult dispatch(DiskRequestPacket packet, ServerPlayer player,
                                     PlayerDiskStore store, DeviceSlots device, ReplyInfo info) {
        List<String> args = packet.args() == null ? List.of() : packet.args();
        // 「玩家名」是客户端视图造的虚拟目录，服务端不认识它：以它为目标的操作一律落到根目录。
        if (!args.isEmpty() && cc.sighs.informationera.disk.DiskFolder.HOST_ID.equals(args.get(0))) {
            List<String> normalized = new ArrayList<>(args);
            normalized.set(0, cc.sighs.informationera.disk.DiskFolder.ROOT_ID);
            args = normalized;
        }
        // 换槽与状态查询是仅有的两个「没插卡也要能用」的请求——不然第一张卡永远插不进去。
        if (packet.kind() == RequestType.SWAP_SLOT) {
            return swapSlot(player, store, device, args);
        }
        if (packet.kind() == RequestType.STATUS) {
            info.noMutation = true;
            return OpResult.ok("informationera.msg.opened");
        }
        if (packet.kind() == RequestType.DRIVES) {
            info.noMutation = true;
            info.skipCard = true;
            return OpResult.ok("informationera.msg.opened");
        }
        if (packet.kind() == RequestType.PATH_RULES) {
            return updatePathRules(player, store, device, args);
        }
        if (packet.kind() == RequestType.PATH_RULE_LOAD) {
            info.noMutation = true;
            return loadRuleContainer(player, args);
        }
        if (packet.kind() == RequestType.PATH_RULE_INIT) {
            return initializePathRules(player, store, device, args);
        }
        if (packet.kind() == RequestType.WITHDRAW_CONFIRM) {
            return confirmWithdraw(player, store, device, args, info);
        }
        if (packet.kind() == RequestType.CROSS_DRIVE_COPY
                || packet.kind() == RequestType.CROSS_DRIVE_TRANSFER) {
            info.noMutation = true;
            return preflightCrossDrive(player, packet.kind() == RequestType.CROSS_DRIVE_TRANSFER,
                    args, info);
        }
        if (packet.kind() == RequestType.CROSS_DRIVE_BATCH_COPY
                || packet.kind() == RequestType.CROSS_DRIVE_BATCH_TRANSFER) {
            info.noMutation = true;
            return preflightCrossDriveBatch(player,
                    packet.kind() == RequestType.CROSS_DRIVE_BATCH_TRANSFER, args, info);
        }
        if (packet.kind() == RequestType.CROSS_DRIVE_CONFIRM) {
            return confirmCrossDrive(player, args, info);
        }
        if (packet.kind() == RequestType.OPEN) {
            return OpResult.ok("informationera.msg.opened");
        }

        switch (packet.kind()) {
            case RequestType.CREATE_FOLDER: {
                String target = arg(args, 0, DriveKey.rootKey(DriveKey.CARD));
                DiskBackend ref = resolveRef(player, target);
                if (ref == null) {
                    return missing(refDrive(target));
                }
                return ref.createFolder(inner(target), arg(args, 1, "New folder"));
            }
            case RequestType.RENAME: {
                String node = arg(args, 0, "");
                DiskBackend ref = resolveRef(player, node);
                if (ref == null) {
                    return missing(refDrive(node));
                }
                return ref.renameNode(inner(node), arg(args, 1, ""));
            }
            case RequestType.RENAME_DISK: {
                String drive;
                String name;
                if (args.size() >= 2 && isDriveToken(args.get(0))) {
                    drive = args.get(0);
                    name = args.get(1);
                } else {
                    drive = DriveKey.CARD;
                    name = arg(args, 0, "");
                }
                DiskBackend ref = resolveRef(player, drive);
                if (ref == null) {
                    return missing(refDrive(drive));
                }
                return ref.rename(name)
                        ? OpResult.ok("informationera.msg.renamed", name)
                        : OpResult.fail("informationera.msg.rename_rejected");
            }
            case RequestType.MOVE:
            case RequestType.COPY: {
                String target = arg(args, 0, DriveKey.rootKey(DriveKey.CARD));
                List<String> nodes = tail(args);
                if (!sameDrive(join(target, nodes))) {
                    return OpResult.fail("informationera.msg.cross_drive");
                }
                DiskBackend ref = resolveRef(player, target);
                if (ref == null) {
                    return missing(refDrive(target));
                }
                setInner(nodes);
                return ref.transfer(nodes, inner(target), packet.kind() == RequestType.COPY);
            }
            case RequestType.TO_RECYCLE:
            case RequestType.RESTORE:
            case RequestType.PURGE: {
                if (!sameDrive(args)) {
                    return OpResult.fail("informationera.msg.cross_drive");
                }
                String first = arg(args, 0, DriveKey.rootKey(DriveKey.CARD));
                DiskBackend ref = resolveRef(player, first);
                if (ref == null) {
                    return missing(refDrive(first));
                }
                List<String> nodes = new ArrayList<>(args);
                setInner(nodes);
                if (packet.kind() == RequestType.TO_RECYCLE) {
                    return ref.toRecycleBin(nodes);
                }
                if (packet.kind() == RequestType.RESTORE) {
                    return ref.restoreFromRecycleBin(nodes);
                }
                return ref.purge(nodes);
            }
            case RequestType.EMPTY_RECYCLE: {
                String drive = args.isEmpty() ? DriveKey.CARD : args.get(0);
                DiskBackend ref = resolveRef(player, drive);
                if (ref == null) {
                    return missing(refDrive(drive));
                }
                return ref.emptyRecycleBin();
            }
            case RequestType.DEPOSIT: {
                String target = arg(args, 0, DriveKey.rootKey(DriveKey.CARD));
                DiskBackend ref = resolveRef(player, target);
                if (ref == null) {
                    return missing(refDrive(target));
                }
                String folderKey = inner(arg(args, 0, DriveKey.rootKey(ref.driveId())));
                if (!ref.nodeVisible(folderKey) || !ref.accessLevel(folderKey).canWrite()) {
                    return OpResult.fail("informationera.msg.shared_write_required");
                }
                if (ref.hasRealStorage()) {
                    return depositItemDisk(player, ref, args);
                }
                if (!ref.isRestricted() && !DiskAccess.canConvert(player)) {
                    return OpResult.fail("informationera.msg.no_reactor");
                }
                return deposit(player, ref, device, args);
            }
            case RequestType.DEPOSIT_CARRIED: {
                String target = arg(args, 0, DriveKey.rootKey(DriveKey.CARD));
                DiskBackend ref = resolveRef(player, target);
                if (ref == null) {
                    return missing(refDrive(target));
                }
                String folderKey = inner(arg(args, 0, DriveKey.rootKey(ref.driveId())));
                if (!ref.nodeVisible(folderKey) || !ref.accessLevel(folderKey).canWrite()) {
                    return OpResult.fail("informationera.msg.shared_write_required");
                }
                if (!ref.hasRealStorage() && !ref.isRestricted() && !DiskAccess.canConvert(player)) {
                    return OpResult.fail("informationera.msg.no_reactor");
                }
                return depositCarried(player, ref, device, args);
            }
            case RequestType.WITHDRAW: {
                String drive = arg(args, 6, DriveKey.CARD);
                DiskBackend ref = resolveRef(player, drive);
                if (ref == null) {
                    return missing(refDrive(drive));
                }
                if (ref.hasRealStorage()) {
                    return withdrawItemDiskToSlot(player, ref, args, info);
                }
                if (!ref.isRestricted() && !DiskAccess.canConvert(player)) {
                    return OpResult.fail("informationera.msg.no_reactor");
                }
                return withdraw(player, ref, args, info);
            }
            case RequestType.WITHDRAW_TO_INVENTORY: {
                String drive = arg(args, 5, DriveKey.CARD);
                DiskBackend ref = resolveRef(player, drive);
                if (ref == null) {
                    return missing(refDrive(drive));
                }
                if (ref.hasRealStorage()) {
                    return withdrawItemDiskToInventory(player, ref, args, info);
                }
                if (!ref.isRestricted() && !DiskAccess.canConvert(player)) {
                    return OpResult.fail("informationera.msg.no_reactor");
                }
                return withdrawToInventory(player, ref, args, info);
            }
            default:
                return OpResult.fail("informationera.msg.unknown_request", String.valueOf(packet.kind()));
        }
    }

    private static String refDrive(String key) {
        return PlayerDiskService.normalizeDriveId(key);
    }

    private static OpResult missing(String driveId) {
        if (driveId == null) {
            return OpResult.fail("informationera.msg.disk_missing");
        }
        if (DriveKey.isBackpack(driveId)) {
            return OpResult.fail("informationera.msg.backpack_missing");
        }
        if (DriveKey.CARD.equals(driveId)) {
            return OpResult.fail("informationera.msg.no_card");
        }
        return OpResult.fail("informationera.msg.disk_missing");
    }

    private static OpResult slotFailure(ContainerTransferRules.SlotCheck check) {
        return switch (check) {
            case SAME_STORAGE -> OpResult.fail("informationera.msg.slot_same_storage");
            case OCCUPIED -> OpResult.fail("informationera.msg.slot_occupied");
            case FULL -> OpResult.fail("informationera.msg.slot_full");
            default -> OpResult.fail("informationera.msg.slot_rejected");
        };
    }

    /** 槽位背后的真实 handler；普通 Container 槽位返回 null。 */
    private static IItemHandler slotHandler(Slot slot) {
        if (slot instanceof SlotItemHandler itemSlot) {
            return itemSlot.getItemHandler();
        }
        if (slot != null && slot.container instanceof IItemHandler handler) {
            return handler;
        }
        return null;
    }

    /** 槽位是否与磁盘共用同一份真实储存；命中时禁止取出倒回自身。 */
    private static boolean slotSharesStorage(DiskBackend ref, Slot slot) {
        return slot != null
                && (ref.sharesStorageWith(slotHandler(slot)) || ref.sharesStorageWith(slot.container));
    }

    private static boolean isDriveToken(String raw) {
        if (raw == null) {
            return false;
        }
        String normalized = PlayerDiskService.normalizeDriveId(raw);
        return normalized != null && normalized.equals(raw);
    }

    private static List<String> join(String first, List<String> rest) {
        List<String> all = new ArrayList<>((rest == null ? 0 : rest.size()) + 1);
        all.add(first);
        if (rest != null) {
            all.addAll(rest);
        }
        return all;
    }

    private static void setInner(List<String> keys) {
        for (int i = 0; i < keys.size(); i++) {
            keys.set(i, inner(keys.get(i)));
        }
    }

    private static OpResult loadRuleContainer(ServerPlayer player, List<String> args) {
        PathRuleStore pathStore = PathRuleStore.get(player.getServer());
        if (pathStore == null) {
            return OpResult.fail("informationera.msg.no_disk");
        }
        String key = arg(args, 0, "");
        RuleContainerService.Authorized source = RuleContainerService.resolve(player, pathStore, key);
        if (source == null) {
            return OpResult.fail("informationera.msg.rules_container_missing");
        }
        SELECTED_RULE_CONTAINER.put(player.getUUID(), source.info().key());
        return OpResult.ok("informationera.msg.rules_loaded");
    }

    private static OpResult updateRuleContainer(ServerPlayer player, List<String> args) {
        PathRuleRequest.Parsed5 parsed = PathRuleRequest.decodeContainer(args);
        if (parsed == null) {
            return OpResult.fail("informationera.msg.rules_rejected");
        }
        PathRuleStore pathStore = PathRuleStore.get(player.getServer());
        if (pathStore == null) {
            return OpResult.fail("informationera.msg.no_disk");
        }
        RuleContainerService.Authorized target = RuleContainerService.resolve(player, pathStore,
                parsed.targetKey());
        if (target == null) {
            return OpResult.fail("informationera.msg.rules_target_missing");
        }
        RuleContainerService.Authorized source = RuleContainerService.resolve(player, pathStore,
                parsed.sourceKey());
        if (source == null) {
            return OpResult.fail("informationera.msg.rules_source_missing");
        }
        if (source.info().revision() != parsed.sourceRevision()) {
            return OpResult.fail("informationera.msg.rules_source_stale");
        }
        boolean saved = pathStore.saveContainer(target.info().key(), source.info().key(),
                parsed.revision(), parsed.enabled(), parsed.autoCreateFolders(), parsed.rootPath(),
                parsed.specialEnabled(), parsed.specialMode(),
                parsed.specialUseAutoCategorizationFolder(), parsed.rules());
        if (!saved) {
            return OpResult.fail("informationera.msg.rules_rejected");
        }
        SELECTED_RULE_CONTAINER.put(player.getUUID(), target.info().key());
        return OpResult.ok("informationera.msg.rules_saved");
    }

    /**
     * 保存规则与自动整理/自动建目录开关。参数格式见 {@link PathRuleRequest}。
     *
     * <p>结构解析、芯片身份校验与语义校验（模板、目标文件夹、优先级）都在服务端完成；
     * 客户端发来的任何内容都不被直接信任。请求里的 chip id 必须等于设备里当前芯片的身份，
     * 因此不能借一台设备改写另一枚芯片的规则。
     */
    private static OpResult updatePathRules(ServerPlayer player, PlayerDiskStore store, DeviceSlots device,
                                            List<String> args) {
        if (!args.isEmpty() && "5".equals(args.get(0))) {
            return updateRuleContainer(player, args);
        }
        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(args);
        if (parsed == null) {
            return OpResult.fail("informationera.msg.rules_rejected");
        }
        UUID installed = parsed.chipId();
        if (installed == null || !installedChipIds(device).contains(installed)) {
            return OpResult.fail("informationera.msg.rules_chip_mismatch");
        }
        PathRuleStore pathStore = PathRuleStore.get(player.getServer());
        if (pathStore == null) {
            return OpResult.fail("informationera.msg.no_disk");
        }
        pathStore.migrateLegacy(installed, player.getUUID());
        // 每条规则按自己绑定的稳定磁盘身份重新解析；不可用的盘返回 null，绝不改绑到卡或别的盘。
        Map<String, DiskBackend> resolved = new HashMap<>();
        java.util.function.Function<String, DiskBackend> backends = raw -> {
            DiskId id = DiskId.parse(raw);
            if (id == null) {
                return null;
            }
            String key = id.wire();
            if (resolved.containsKey(key)) {
                return resolved.get(key);
            }
            DiskBackend backend = PlayerDiskService.resolveLocal(player, id);
            resolved.put(key, backend);
            return backend;
        };
        java.util.function.Function<String, PlayerDisk> disks = raw -> {
            DiskBackend backend = backends.apply(raw);
            return backend == null ? null : backend.disk();
        };
        boolean filled = pathStore.fillPaths(installed, disks);
        boolean saved = pathStore.update(installed, disks, parsed.enabled(), parsed.autoCreateFolders(),
                parsed.revision(), parsed.rootDiskId(), parsed.rootDestination(), parsed.rootPath(),
                parsed.specialEnabled(), parsed.specialMode(),
                parsed.specialUseAutoCategorizationFolder(), parsed.specialDiskId(), parsed.rules());
        if (!saved) {
            if (filled) {
                for (DiskBackend backend : resolved.values()) {
                    if (backend != null) {
                        backend.save();
                    }
                }
            }
            return OpResult.fail("informationera.msg.rules_rejected");
        }
        for (DiskBackend backend : resolved.values()) {
            if (backend != null) {
                backend.save();
            }
        }
        return OpResult.ok("informationera.msg.rules_saved");
    }

    /**
     * 初始化空白芯片：只能绑定当前设备里真实安装的芯片，且同一 UUID 重复调用幂等。
     * 参数：{@code chipId}, {@code mode}（tag/mod/tab/initial）, 可选 {@code useAutoCategorizationFolder}
     * （{@code 1}/{@code 0}；旧客户端缺省为 0，保持分类树直接在磁盘根）。
     */
    private static OpResult initializePathRules(ServerPlayer player, PlayerDiskStore store, DeviceSlots device,
                                                List<String> args) {
        String rawChipId = arg(args, 0, "");
        String mode = arg(args, 1, "");
        boolean useAutoCategorizationFolder = "1".equals(arg(args, 2, "0"));
        UUID requested;
        try {
            requested = UUID.fromString(rawChipId.trim());
        } catch (IllegalArgumentException malformed) {
            return OpResult.fail("informationera.msg.rules_chip_mismatch");
        }
        UUID installed = requested;
        if (!installedChipIds(device).contains(installed)) {
            return OpResult.fail("informationera.msg.rules_chip_mismatch");
        }
        if (!PathRuleSpecial.isValid(mode)) {
            return OpResult.fail("informationera.msg.rules_init_mode");
        }
        PathRuleStore pathStore = PathRuleStore.get(player.getServer());
        if (pathStore == null) {
            return OpResult.fail("informationera.msg.no_disk");
        }
        pathStore.migrateLegacy(installed, player.getUUID());
        if (!pathStore.initializeChip(installed, mode, useAutoCategorizationFolder)) {
            return OpResult.fail("informationera.msg.rules_rejected");
        }
        pathStore.migrateChipContainer(RuleContainerKey.chip(installed),
                RuleContainerService.disks(player)::get);
        pathStore.initializeContainer(RuleContainerKey.chip(installed), mode,
                useAutoCategorizationFolder);
        // 勾选自动归类时，初始化阶段就把根节点建好；没有储存卡或自动建目录关闭时跳过，
        // 规则本身仍然初始化成功，之后按同一开关在执行阶段安全解析/创建。
        if (pathStore.specialUseAutoCategorizationFolder(installed)
                && pathStore.autoCreateFolders(installed) && device.cardCount() > 0) {
            PlayerDisk disk = resolveCardDisk(player);
            if (disk != null) {
                PathRuleRouter.ensurePath(disk, cc.sighs.informationera.disk.DiskFolder.ROOT_ID,
                        List.of(PathRuleRouter.AUTO_CATEGORIZATION_FOLDER), true);
            }
        }
        return OpResult.ok("informationera.msg.rules_initialized");
    }

    // ---------------------------------------------------------------- 换槽

    /**
     * 换槽：把设备某个插槽与玩家物品栏的一个槽位整体互换。
     *
     * <p>参数：{@code slotId}（{@code card}/{@code cardN}、{@code path}/{@code pathN}、
     * {@code module0}/{@code module1}）、{@code inventoryIndex}、可选的 {@code expectedToken}。
     * 下标使用玩家物品栏自己的容器下标（0–35），不是当前容器菜单的槽位下标。
     *
     * <p>设备槽列表紧凑：{@code cardN} 的 N == 当前安装数时表示右侧追加空位；点击物品栏里的
     * 非空物品会追加/替换，空物品会删除该槽并前移后续槽。{@code expectedToken} 是客户端
     * 打开选择器时看到的槽位物品令牌；若设备已被其它操作改变，服务端拒绝这次陈旧请求，
     * 不移动任何物品。
     */
    private static OpResult swapSlot(ServerPlayer player, PlayerDiskStore store,
                                     DeviceSlots device, List<String> args) {
        String slotId = arg(args, 0, "");
        int cardIndex = cardSlotIndexOf(slotId);
        int chipIndex = chipSlotIndexOf(slotId);
        boolean anchorSlot = SLOT_ANCHOR.equals(slotId);
        int moduleIndex = cardIndex < 0 && chipIndex < 0 && !anchorSlot
                ? moduleIndexOf(slotId) : -1;
        if (cardIndex < 0 && chipIndex < 0 && moduleIndex < 0 && !anchorSlot) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        int inventoryIndex = parseInt(arg(args, 1, "-1"), -1);
        Inventory inventory = player.getInventory();
        if (inventoryIndex < 0 || inventoryIndex >= inventory.getContainerSize()) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        ItemStack incoming = inventory.getItem(inventoryIndex);
        ItemStack current;
        if (cardIndex >= 0) {
            if (cardIndex > device.cardCount()) {
                return OpResult.fail("informationera.msg.slot_stale");
            }
            current = device.cardAt(cardIndex);
        } else if (chipIndex >= 0) {
            if (chipIndex > device.chipCount()) {
                return OpResult.fail("informationera.msg.slot_stale");
            }
            current = device.chipAt(chipIndex);
        } else if (anchorSlot) {
            current = device.locatorAnchor();
        } else {
            current = device.module(moduleIndex);
        }

        String expected = arg(args, 2, "");
        if (DeviceSlots.APPEND_TOKEN.equals(expected)) {
            if (anchorSlot) {
                return OpResult.fail("informationera.msg.slot_stale");
            }
            int size = cardIndex >= 0 ? device.cardCount() : chipIndex >= 0 ? device.chipCount() : -1;
            if (size < 0 || cardIndex != size && chipIndex != size) {
                return OpResult.fail("informationera.msg.slot_stale");
            }
        } else if (!expected.isEmpty()) {
            String actualToken = ItemStacks.tokenOf(current, player.registryAccess());
            if (!expected.equals(actualToken)) {
                // 陈旧请求：槽位内容已经被别的操作换掉，拒绝而不是错换。
                return OpResult.fail("informationera.msg.slot_stale");
            }
        }

        // 插卡区只收储存卡；芯片槽只收单独一枚规则芯片；模块区不限制。
        if (cardIndex >= 0 && !incoming.isEmpty() && !(incoming.getItem() instanceof StorageCardItem)) {
            return OpResult.fail("informationera.msg.not_a_card");
        }
        if (chipIndex >= 0 && !incoming.isEmpty()
                && (!incoming.is(cc.sighs.informationera.item.ModItems.PATH_RULE_CHIP.get())
                || incoming.getCount() != 1)) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        if (anchorSlot && !incoming.isEmpty()
                && (!incoming.is(cc.sighs.informationera.item.ModItems.LOCATOR_ANCHOR.get())
                || incoming.getCount() != 1)) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        if (cardIndex >= 0 && !incoming.isEmpty()) {
            UUID incomingCardId = StorageCardItem.diskId(incoming);
            if (incomingCardId != null) {
                for (int i = 0; i < device.cardCount(); i++) {
                    if (i != cardIndex && incomingCardId.equals(StorageCardItem.diskId(device.cardAt(i)))) {
                        return OpResult.fail("informationera.msg.slot_duplicate");
                    }
                }
            }
        }
        if (chipIndex >= 0 && !incoming.isEmpty()) {
            UUID incomingChipId = PathRuleChipData.uuid(incoming);
            if (incomingChipId != null) {
                for (int i = 0; i < device.chipCount(); i++) {
                    if (i != chipIndex && incomingChipId.equals(PathRuleChipData.uuid(device.chipAt(i)))) {
                        return OpResult.fail("informationera.msg.slot_duplicate");
                    }
                }
            }
        }

        if (incoming.isEmpty() && current.isEmpty()) {
            return OpResult.ok("informationera.msg.slot_swapped");
        }
        if (cardIndex >= 0) {
            device.setCardAt(cardIndex, incoming);
        } else if (chipIndex >= 0) {
            device.setChipAt(chipIndex, incoming);
        } else if (anchorSlot) {
            device.setLocatorAnchor(incoming);
        } else {
            device.setModule(moduleIndex, incoming);
        }
        inventory.setItem(inventoryIndex, current);
        inventory.setChanged();
        if (chipIndex >= 0) {
            // 新装入的每一枚芯片都由服务端生成身份；换下来的芯片保留自己的 UUID。
            ensureChipIdentity(player, store, device);
        }
        AbstractContainerMenu menu = player.containerMenu;
        if (menu != null) {
            menu.broadcastChanges();
        }
        store.markPlayerDirty(player.getUUID());
        return OpResult.ok("informationera.msg.slot_swapped");
    }

    /** {@code card} / {@code cardN} -> 槽位下标；不是卡槽返回 -1。 */
    private static int cardSlotIndexOf(String slotId) {
        return deviceSlotIndexOf(slotId, SLOT_CARD);
    }

    /** {@code path} / {@code pathN} -> 槽位下标；不是芯片槽返回 -1。 */
    private static int chipSlotIndexOf(String slotId) {
        return deviceSlotIndexOf(slotId, "path");
    }

    private static int deviceSlotIndexOf(String slotId, String prefix) {
        if (slotId == null || !slotId.startsWith(prefix)) {
            return -1;
        }
        if (slotId.length() == prefix.length()) {
            return 0;
        }
        int index = parseInt(slotId.substring(prefix.length()), -1);
        return index >= 0 ? index : -1;
    }

    private static int moduleIndexOf(String slotId) {
        if (slotId == null || !slotId.startsWith(SLOT_MODULE)) {
            return -1;
        }
        int index = parseInt(slotId.substring(SLOT_MODULE.length()), -1);
        return index >= 0 && index < DeviceSlots.MODULE_SLOTS ? index : -1;
    }

    // ---------------------------------------------------------------- 入库

    /**
     * 入库参数：{@code folderId}，随后是若干槽位索引。
     *
     * <p>客户端只报「哪些槽位」，数量与物品内容一律由服务端从玩家背包重新读取，
     * 因此伪造数量没有意义。
     */
    private static OpResult deposit(ServerPlayer player, DiskBackend ref, DeviceSlots device, List<String> args) {
        PlayerDisk disk = ref.disk();
        String folderId = inner(arg(args, 0, disk.defaultDropFolderId()));
        if (folderId == null || !disk.exists(folderId)) {
            folderId = disk.defaultDropFolderId();
        }
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null) {
            return OpResult.fail("informationera.msg.no_container");
        }

        // 第一步：只读地收集，不碰任何槽位。
        // 参数从下标 1 起是「槽位索引, 显示名」成对出现。
        List<DiskService.Deposit> deposits = new ArrayList<>();
        List<Slot> sources = new ArrayList<>();
        for (int i = 1; i < args.size(); i += 2) {
            int slotIndex = parseInt(args.get(i), -1);
            if (slotIndex < 0 || slotIndex >= menu.slots.size()) {
                continue;
            }
            String displayName = i + 1 < args.size() ? args.get(i + 1) : null;
            Slot slot = menu.getSlot(slotIndex);
            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || !slot.mayPickup(player)) {
                continue;
            }
            ItemKey key = ItemStacks.keyOf(stack, player.registryAccess());
            if (key == null) {
                continue;
            }
            deposits.add(new DiskService.Deposit(key, stack.getCount(), displayName));
            sources.add(slot);
        }
        if (deposits.isEmpty()) {
            return OpResult.fail("informationera.msg.nothing_to_deposit");
        }

        // 容量校验：储存空间由储存卡提供。整批超出就整批拒绝，不做部分入库——否则客户端
        // 会以为「都存进去了」，而服务端只收了一部分，两边对不上。
        // 设备里插着的那张卡也算额度：卡插进去就不在物品栏里了。
        long incoming = 0L;
        for (DiskService.Deposit entry : deposits) {
            incoming += entry.amount();
        }
        long used = disk.totalQuantity();
        if (!ref.isRestricted()) {
            long capacity = DiskAccess.capacity(player, device.cardCount());
            if (used + incoming > capacity) {
                return OpResult.fail("informationera.msg.disk_full", used + " / " + capacity);
            }
        }

        // 第二步：先全部入账。只有这一步完全成功，才去扣槽位——
        // 反过来做的话，中途失败就需要「还回物品」，稍有不慎就会复制。
        OpResult result = DiskService.depositAll(disk, folderId, deposits);
        if (!result.isOk()) {
            return result;
        }

        // 第三步：入账成功后扣空来源槽位。
        for (Slot slot : sources) {
            // 取走的数量就是当初读到的槽内数量（最多一堆），直接清空该槽。
            slot.remove(slot.getItem().getCount());
            slot.setChanged();
        }
        menu.broadcastChanges();
        return result;
    }

    /**
     * 把菜单里的 carried 物品直接存入磁盘，不经过物品栏中转。
     *
     * <p>客户端只带点击时看到的 item/组件/数量/菜单 id，服务端重新读取真实 carried；
     * 数量或组件一变就拒绝，避免把另一堆物品存进去。槽位型磁盘按真实 handler 实际接收量
     * 扣 carried；数量型磁盘整批入账，容量不足整批拒绝。
     */
    private static OpResult depositCarried(ServerPlayer player, DiskBackend ref, DeviceSlots device,
                                           List<String> args) {
        String folderKey = inner(arg(args, 0, DriveKey.rootKey(ref.driveId())));
        if (folderKey.isEmpty() || !ref.disk().exists(folderKey)) {
            folderKey = cc.sighs.informationera.disk.DiskFolder.ROOT_ID;
        }
        String itemId = arg(args, 1, "");
        String nbt = arg(args, 2, "");
        long expectedCount = parseLong(arg(args, 3, "-1"), -1L);
        int menuId = parseInt(arg(args, 4, "-1"), -1);
        String displayName = arg(args, 5, "");
        if (itemId.isEmpty() || expectedCount <= 0L) {
            return OpResult.fail("informationera.msg.invalid_amount");
        }
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null) {
            return OpResult.fail("informationera.msg.no_container");
        }
        if (!ContainerTransferRules.menuMatches(menuId, menu.containerId, menu.stillValid(player))) {
            return OpResult.fail("informationera.msg.container_changed");
        }
        ItemStack carried = menu.getCarried();
        if (carried.isEmpty()) {
            return OpResult.fail("informationera.msg.nothing_to_deposit");
        }
        ItemKey key = ItemStacks.keyOf(carried, player.registryAccess());
        ItemKey expected = new ItemKey(itemId, nbt);
        if (!ContainerTransferRules.carriedMatches(expected, key, expectedCount, carried.getCount())) {
            return OpResult.fail("informationera.msg.carried_changed");
        }
        if (!ref.allowsDeposit(player, carried)) {
            return OpResult.fail("informationera.msg.backpack_self_nesting");
        }

        long requested = carried.getCount();
        PlayerDisk.Snapshot snapshot = ref.snapshot();
        long accepted;
        if (ref.hasRealStorage()) {
            accepted = ref.insert(key, requested, displayName, folderKey);
        } else {
            if (!ref.isRestricted()) {
                long capacity = DiskAccess.capacity(player, device.cardCount());
                if (ref.disk().totalQuantity() + requested > capacity) {
                    ref.restore(snapshot);
                    return OpResult.fail("informationera.msg.disk_full",
                            ref.disk().totalQuantity() + " / " + capacity);
                }
            }
            OpResult deposited = ref.disk().deposit(folderKey, key, requested, displayName);
            if (!deposited.isOk()) {
                ref.restore(snapshot);
                return deposited;
            }
            accepted = requested;
        }
        accepted = ContainerTransferRules.accepted(requested, accepted);
        if (accepted <= 0L) {
            ref.restore(snapshot);
            return OpResult.fail("informationera.msg.disk_target_full");
        }

        // 真实库存已经改变；再读一次 carried，只有它仍是同一堆且数量足够才扣减。
        ItemStack current = menu.getCarried();
        ItemKey currentKey = ItemStacks.keyOf(current, player.registryAccess());
        if (current.isEmpty() || currentKey == null || !currentKey.equals(key)
                || current.getCount() < accepted) {
            if (ref.hasRealStorage()) {
                ref.reinsert(ItemStacks.stackOf(key, accepted, player.registryAccess()));
            }
            ref.restore(snapshot);
            ref.save();
            return OpResult.fail("informationera.msg.carried_changed");
        }
        int remaining = (int) (current.getCount() - accepted);
        menu.setCarried(remaining <= 0 ? ItemStack.EMPTY : current.copyWithCount(remaining));
        menu.broadcastChanges();
        ref.save();
        if (accepted < requested) {
            return OpResult.ok("informationera.msg.carried_partial", accepted + "|" + requested);
        }
        return OpResult.ok("informationera.msg.deposited", String.valueOf(accepted));
    }

    /**
     * 取出参数：{@code itemId}, {@code nbt}, {@code slotIndex}, {@code wanted},
     * 可选 {@code keepFileId}, {@code requestId}。
     *
     * <p>按目标槽位的上限取出（不可堆叠物品一次一个），放不下的部分留在磁盘。
     * 如果这次取出会把库存清零、且该物品有多个文件别名，则先签发确认票据、不移动任何物品。
     */
    private static OpResult withdraw(ServerPlayer player, DiskBackend ref,
                                     List<String> args, ReplyInfo info) {
        PlayerDisk disk = ref.disk();
        info.requestId = arg(args, 5, "");
        String itemId = arg(args, 0, "");
        String nbt = arg(args, 1, "");
        int slotIndex = parseInt(arg(args, 2, "-1"), -1);
        long wanted = parseLong(arg(args, 3, "1"), 1L);
        if (itemId.isEmpty() || wanted <= 0L) {
            return OpResult.fail("informationera.msg.invalid_amount");
        }
        ItemKey key = new ItemKey(itemId, nbt);
        if (!ref.canWithdraw(key, null)) {
            return OpResult.fail("informationera.msg.shared_withdraw_denied");
        }

        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null || slotIndex < 0 || slotIndex >= menu.slots.size()) {
            return OpResult.fail("informationera.msg.no_container");
        }
        Slot slot = menu.getSlot(slotIndex);
        ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", itemId);
        }
        ItemStack existing = slot.getItem();
        boolean existingEmpty = existing.isEmpty();
        boolean existingSame = !existingEmpty && key.equals(
                ItemStacks.keyOf(existing, player.registryAccess()));
        int max = slot.getMaxStackSize(existingEmpty ? probe : existing);
        int room = Math.max(0, max - existing.getCount());
        ContainerTransferRules.SlotCheck check = ContainerTransferRules.checkSlot(
                slot.isActive(), slot.isFake(), slot.allowModification(player),
                slot.mayPlace(probe), slotSharesStorage(ref, slot),
                existingEmpty, existingSame, room);
        if (check != ContainerTransferRules.SlotCheck.OK) {
            return slotFailure(check);
        }
        long want = Math.min(wanted, room);

        long taken = ref.withdrawStored(key, want, null);
        if (taken <= 0L) {
            return OpResult.fail("informationera.msg.not_enough", key.itemId());
        }
        ItemStack produced = ItemStacks.stackOf(key, taken, player.registryAccess());
        if (produced.isEmpty()) {
            // 兜底：物品构造失败就把数量还回磁盘。
            disk.deposit(null, key, taken);
            return OpResult.fail("informationera.msg.unknown_item", itemId);
        }
        slot.setByPlayer(existingEmpty ? produced : existing.copyWithCount(
                (int) Math.min(Integer.MAX_VALUE, existing.getCount() + taken)));
        slot.setChanged();
        menu.broadcastChanges();
        return OpResult.ok("informationera.msg.withdrawn", String.valueOf(taken));
    }

    /**
     * 取出到玩家物品栏：参数 {@code itemId}, {@code nbt}，可选 {@code wanted},
     * {@code keepFileId}, {@code requestId}。
     *
     * <p>用原版的 {@code Player#addItem(ItemStack)} 完成插入——它内部会**先并入已有堆叠、
     * 再找空槽**，合并行为与拾取物品完全一致，不需要自己遍历槽位。
     *
     * <p>顺序上**先试着放进物品栏、再按实际放入的数量从磁盘扣**，而不是反过来：
     * {@code withdraw} 在把库存取空时会一并移除所有引用它的文件（文件是库存的别名），
     * 若先取后放、放不下再退回，退回时会因「已无文件」而在根目录新建一个——
     * 物品就会从原文件夹跳走，多个别名也会被合并掉。先试放就不存在退回这一步。
     *
     * <p>数量默认取该物品的一个堆叠上限（和拖到容器槽位时「按槽位上限取」是同一套语义）。
     * 若这次会取空库存且存在多个别名，先返回票据让客户端确认；真正移动发生在
     * {@link #confirmWithdraw}。
     */
    private static OpResult withdrawToInventory(ServerPlayer player, DiskBackend ref,
                                                List<String> args, ReplyInfo info) {
        PlayerDisk disk = ref.disk();
        info.requestId = arg(args, 4, "");
        String itemId = arg(args, 0, "");
        String nbt = arg(args, 1, "");
        if (itemId.isEmpty()) {
            return OpResult.fail("informationera.msg.invalid_amount");
        }
        ItemKey key = new ItemKey(itemId, nbt);
        if (!ref.canWithdraw(key, null)) {
            return OpResult.fail("informationera.msg.shared_withdraw_denied");
        }

        ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", itemId);
        }
        int maxStack = Math.max(1, probe.getMaxStackSize());

        long available = disk.quantityOf(key);
        if (available <= 0L) {
            return OpResult.fail("informationera.msg.not_enough", key.itemId());
        }
        // 一次取出一个堆叠的量；不可堆叠物品就是 1。
        long requested = parseLong(arg(args, 2, "0"), 0L);
        if (requested <= 0L) {
            requested = maxStack;
        }
        long takeLimit = Math.min(requested, maxStack);
        long room = inventoryRoom(player, key, probe, available);

        long wanted = Math.min(takeLimit, available);
        ItemStack produced = ItemStacks.stackOf(key, wanted, player.registryAccess());
        if (produced.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", itemId);
        }
        produced.setCount((int) wanted);

        // 试着放进物品栏：addItem 会就地改写传入的栈，调用后它的数量就是没能放进去的部分。
        player.addItem(produced);
        long moved = wanted - produced.getCount();
        if (moved <= 0L) {
            return OpResult.fail("informationera.msg.inventory_full");
        }

        // 只从磁盘扣掉真正进了物品栏的数量。
        // 上面已确认 available >= wanted >= moved，所以这里必定取足；取不足则说明库存被
        // 并发改动过，此时把多发出去的部分丢掉是不可能的，只能记下来——但同一 tick 内不会发生。
        long taken = ref.withdrawStored(key, moved, null);
        return OpResult.ok("informationera.msg.withdrawn", String.valueOf(taken));
    }

    // ---------------------------------------------------------------- 槽位型磁盘库存

    /** 一次槽位型磁盘入库的来源槽。 */
    private record DepositSource(Slot slot, ItemKey key, String name, int count) {
    }

    /**
     * 存入槽位型磁盘（精妙背包或第三方 provider）：先让真实 handler 接收，
     * 只有实际接收的数量才从来源槽扣除并写入布局。
     * 磁盘满/过滤导致只接收一部分时，剩余物品留在原槽，绝不伪造成功。
     */
    private static OpResult depositItemDisk(ServerPlayer player, DiskBackend ref, List<String> args) {
        String folderKey = arg(args, 0, DriveKey.rootKey(ref.driveId()));
        String folder = inner(folderKey);
        if (folder.isEmpty() || !ref.disk().exists(folder)) {
            folder = cc.sighs.informationera.disk.DiskFolder.ROOT_ID;
        }
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null) {
            return OpResult.fail("informationera.msg.no_container");
        }
        List<DepositSource> sources = new ArrayList<>();
        for (int i = 1; i + 1 < args.size(); i += 2) {
            int slotIndex = parseInt(args.get(i), -1);
            if (slotIndex < 0 || slotIndex >= menu.slots.size()) {
                continue;
            }
            Slot slot = menu.getSlot(slotIndex);
            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || !slot.mayPickup(player)) {
                continue;
            }
            ItemKey key = ItemStacks.keyOf(stack, player.registryAccess());
            if (key == null) {
                continue;
            }
            if (!ref.allowsDeposit(player, stack)) {
                return OpResult.fail("informationera.msg.backpack_self_nesting");
            }
            String displayName = i + 1 < args.size() ? args.get(i + 1) : null;
            sources.add(new DepositSource(slot, key, displayName, stack.getCount()));
        }
        if (sources.isEmpty()) {
            return OpResult.fail("informationera.msg.nothing_to_deposit");
        }

        int kinds = 0;
        long total = 0L;
        long acceptedTotal = 0L;
        for (DepositSource source : sources) {
            long accepted = ref.insert(source.key(), source.count(), source.name(), folder);
            if (accepted <= 0L) {
                continue;
            }
            ItemStack current = source.slot().getItem();
            ItemKey currentKey = ItemStacks.keyOf(current, player.registryAccess());
            if (currentKey == null || !currentKey.equals(source.key())
                    || current.getCount() < accepted) {
                // 同一 tick 内槽位被替换/减少：把刚存进去的数量退回，保持两边一致。
                ref.reinsert(ItemStacks.stackOf(source.key(), accepted,
                        player.registryAccess()));
                continue;
            }
            current.shrink((int) accepted);
            source.slot().setChanged();
            acceptedTotal += accepted;
            total += source.count();
            kinds++;
        }
        if (acceptedTotal <= 0L) {
            return OpResult.fail("informationera.msg.disk_target_full");
        }
        ref.save();
        menu.broadcastChanges();
        if (acceptedTotal < total) {
            return OpResult.ok("informationera.msg.disk_partial",
                    acceptedTotal + "|" + total);
        }
        return OpResult.ok("informationera.msg.deposited_kinds", acceptedTotal + "|" + kinds);
    }

    /** 取到容器槽位：只有真实取出并成功放入槽位后，才按实际数量扣布局。 */
    private static OpResult withdrawItemDiskToSlot(ServerPlayer player, DiskBackend ref,
                                                   List<String> args, ReplyInfo info) {
        info.requestId = arg(args, 5, "");
        String itemId = arg(args, 0, "");
        String nbt = arg(args, 1, "");
        int slotIndex = parseInt(arg(args, 2, "-1"), -1);
        long wanted = parseLong(arg(args, 3, "1"), 1L);
        if (itemId.isEmpty() || wanted <= 0L) {
            return OpResult.fail("informationera.msg.invalid_amount");
        }
        ItemKey key = new ItemKey(itemId, nbt);
        if (!ref.canWithdraw(key, null)) {
            return OpResult.fail("informationera.msg.shared_withdraw_denied");
        }
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null || slotIndex < 0 || slotIndex >= menu.slots.size()) {
            return OpResult.fail("informationera.msg.no_container");
        }
        Slot slot = menu.getSlot(slotIndex);
        ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", itemId);
        }
        ItemStack existing = slot.getItem();
        boolean existingEmpty = existing.isEmpty();
        boolean existingSame = !existingEmpty && key.equals(
                ItemStacks.keyOf(existing, player.registryAccess()));
        int max = slot.getMaxStackSize(existingEmpty ? probe : existing);
        int room = Math.max(0, max - existing.getCount());
        ContainerTransferRules.SlotCheck check = ContainerTransferRules.checkSlot(
                slot.isActive(), slot.isFake(), slot.allowModification(player),
                slot.mayPlace(probe), slotSharesStorage(ref, slot),
                existingEmpty, existingSame, room);
        if (check != ContainerTransferRules.SlotCheck.OK) {
            return slotFailure(check);
        }
        long want = Math.min(wanted, room);

        PlayerDisk.Snapshot snapshot = ref.snapshot();
        ItemStack taken = ref.extract(key, want, null);
        if (taken.isEmpty()) {
            ref.restore(snapshot);
            return OpResult.fail("informationera.msg.not_enough", key.itemId());
        }
        // 真实提取后再复核一次槽位；同一 tick 内槽位被替换时把物品放回真实库存并还原布局。
        ItemStack current = slot.getItem();
        boolean currentEmpty = current.isEmpty();
        boolean currentSame = !currentEmpty && key.equals(
                ItemStacks.keyOf(current, player.registryAccess()));
        int currentMax = slot.getMaxStackSize(currentEmpty ? taken : current);
        if (!slot.isActive() || slot.isFake() || !slot.allowModification(player)
                || !slot.mayPlace(taken) || slotSharesStorage(ref, slot)
                || (!currentEmpty && !currentSame)
                || current.getCount() + taken.getCount() > currentMax) {
            ref.reinsert(taken);
            ref.restore(snapshot);
            ref.save();
            return slotFailure(currentEmpty || currentSame
                    ? ContainerTransferRules.SlotCheck.REJECTED
                    : ContainerTransferRules.SlotCheck.OCCUPIED);
        }
        slot.setByPlayer(currentEmpty
                ? taken
                : current.copyWithCount(current.getCount() + taken.getCount()));
        slot.setChanged();
        menu.broadcastChanges();
        ref.save();
        return OpResult.ok("informationera.msg.withdrawn", String.valueOf(taken.getCount()));
    }

    /** 取到玩家物品栏：先按可放下的数量从真实磁盘取，放不下的部分原样退回。 */
    private static OpResult withdrawItemDiskToInventory(ServerPlayer player, DiskBackend ref,
                                                        List<String> args, ReplyInfo info) {
        info.requestId = arg(args, 4, "");
        String itemId = arg(args, 0, "");
        String nbt = arg(args, 1, "");
        if (itemId.isEmpty()) {
            return OpResult.fail("informationera.msg.invalid_amount");
        }
        ItemKey key = new ItemKey(itemId, nbt);
        if (!ref.canWithdraw(key, null)) {
            return OpResult.fail("informationera.msg.shared_withdraw_denied");
        }
        ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", itemId);
        }
        int maxStack = Math.max(1, probe.getMaxStackSize());
        long available = realQuantity(ref, key);
        if (available < 0L) {
            return OpResult.fail("informationera.msg.cross_drive_unknown_identity");
        }
        if (available <= 0L) {
            return OpResult.fail("informationera.msg.not_enough", key.itemId());
        }
        long requested = parseLong(arg(args, 2, "0"), 0L);
        if (requested <= 0L) {
            requested = maxStack;
        }
        long takeLimit = Math.min(requested, maxStack);
        long room = inventoryRoom(player, key, probe, available);
        long wanted = Math.min(Math.min(takeLimit, available), room);
        if (wanted <= 0L) {
            return OpResult.fail("informationera.msg.inventory_full");
        }
        PlayerDisk.Snapshot snapshot = ref.snapshot();
        ItemStack extracted = ref.extract(key, wanted, null);
        if (extracted.isEmpty()) {
            ref.restore(snapshot);
            return OpResult.fail("informationera.msg.not_enough", key.itemId());
        }
        ItemStack remaining = extracted.copy();
        player.addItem(remaining);
        long moved = extracted.getCount() - remaining.getCount();
        if (moved <= 0L) {
            ref.reinsert(extracted);
            ref.restore(snapshot);
            return OpResult.fail("informationera.msg.inventory_full");
        }
        if (moved < available) {
            if (!remaining.isEmpty()) {
                ref.reinsert(remaining);
            }
            ref.restore(snapshot);
            long taken = WithdrawAliasConfirmation.withdrawPartial(ref.disk(), key, moved);
            if (taken != moved) {
                ref.reinsert(extracted);
                ref.restore(snapshot);
                return OpResult.fail("informationera.msg.internal_error");
            }
            player.getInventory().setChanged();
            broadcastInventory(player);
            ref.save();
            return OpResult.ok("informationera.msg.withdraw_alias_partial", String.valueOf(taken));
        }
        player.getInventory().setChanged();
        broadcastInventory(player);
        ref.save();
        return OpResult.ok("informationera.msg.withdrawn", String.valueOf(moved));
    }

    private static OpResult confirmItemDiskInventory(ServerPlayer player, DiskBackend ref,
                                                     WithdrawAliasConfirmation.Ticket ticket,
                                                     WithdrawAliasConfirmation.Choice choice,
                                                     String keepFileId, ReplyInfo info) {
        ItemKey key = ticket.key();
        ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", key.itemId());
        }
        long available = ticket.available();
        long room = inventoryRoom(player, key, probe, available);
        if (room <= 0L) {
            return OpResult.fail("informationera.msg.inventory_full");
        }
        PlayerDisk.Snapshot diskSnapshot = ref.snapshot();
        ItemStack[] inventorySnapshot = captureInventory(player);
        long take = Math.min(available, room);
        ItemStack extracted = ref.extractRaw(key, take);
        if (extracted.isEmpty()) {
            ref.restore(diskSnapshot);
            return OpResult.fail("informationera.msg.not_enough", key.itemId());
        }
        ItemStack remaining = extracted.copy();
        player.addItem(remaining);
        long moved = extracted.getCount() - remaining.getCount();
        if (moved <= 0L) {
            ref.reinsert(extracted);
            restoreInventory(player, inventorySnapshot);
            ref.restore(diskSnapshot);
            return OpResult.fail("informationera.msg.inventory_full");
        }
        if (moved < available) {
            if (!remaining.isEmpty()) {
                ref.reinsert(remaining);
            }
            // 物品已经真实放进物品栏，不能回滚物品栏；只回滚布局再按实际放入量部分取出，
            // 这样多个别名不会被误清掉。
            ref.restore(diskSnapshot);
            long taken = WithdrawAliasConfirmation.withdrawPartial(ref.disk(), key, moved);
            if (taken != moved) {
                ref.reinsert(extracted);
                ref.restore(diskSnapshot);
                return OpResult.fail("informationera.msg.internal_error");
            }
            ref.save();
            broadcastInventory(player);
            return OpResult.ok("informationera.msg.withdraw_alias_partial", String.valueOf(taken));
        }
        int affected = WithdrawAliasConfirmation.settle(ref.disk(), ticket, choice, keepFileId,
                ref.visibleAliases(ticket.key()), ref.preservedAliases(ticket.key()));
        if (affected < 0) {
            restoreInventory(player, inventorySnapshot);
            ref.reinsert(extracted);
            ref.restore(diskSnapshot);
            return OpResult.fail(choice == WithdrawAliasConfirmation.Choice.KEEP_ONE
                    ? "informationera.msg.withdraw_alias_mismatch"
                    : "informationera.msg.withdraw_ticket_invalid");
        }
        info.aliasCount = ticket.aliasCount();
        ref.save();
        broadcastInventory(player);
        return OpResult.ok(choice == WithdrawAliasConfirmation.Choice.KEEP_ONE
                ? "informationera.msg.withdraw_alias_kept"
                : "informationera.msg.withdraw_alias_removed", String.valueOf(moved));
    }

    private static OpResult confirmItemDiskSlot(ServerPlayer player, DiskBackend ref,
                                                WithdrawAliasConfirmation.Ticket ticket,
                                                WithdrawAliasConfirmation.Choice choice,
                                                String keepFileId, ReplyInfo info) {
        int slotIndex = ticket.slotIndex();
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null || menu.containerId != ticket.containerId()
                || slotIndex < 0 || slotIndex >= menu.slots.size()) {
            return OpResult.fail("informationera.msg.no_container");
        }
        Slot slot = menu.getSlot(slotIndex);
        if (!slot.isActive()) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        ItemKey key = ticket.key();
        ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", key.itemId());
        }
        if (!slot.mayPlace(probe)) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        ItemStack existing = slot.getItem();
        if (!existing.isEmpty()) {
            ItemKey existingKey = ItemStacks.keyOf(existing, player.registryAccess());
            if (existingKey == null || !existingKey.equals(key)) {
                return OpResult.fail("informationera.msg.slot_occupied");
            }
        }
        int max = slot.getMaxStackSize(existing.isEmpty() ? probe : existing);
        int room = Math.max(0, max - existing.getCount());
        if (room <= 0) {
            return OpResult.fail("informationera.msg.slot_full");
        }
        long available = ticket.available();
        long take = Math.min(available, room);
        PlayerDisk disk = ref.disk();

        // 只能部分放入：按实际取出量走普通取出，库存不会被清空，别名全部保留。
        if (take < available) {
            ItemStack extracted = ref.extract(key, take, keepFileId);
            if (extracted.isEmpty()) {
                return OpResult.fail("informationera.msg.not_enough", key.itemId());
            }
            if (existing.isEmpty()) {
                slot.set(extracted);
            } else {
                existing.grow(extracted.getCount());
                slot.set(existing);
            }
            slot.setChanged();
            menu.broadcastChanges();
            ref.save();
            return OpResult.ok("informationera.msg.withdraw_alias_partial",
                    String.valueOf(extracted.getCount()));
        }

        // 完整取空：先把物品真实取出并放进槽位，再结算别名；任何失败原样退回。
        PlayerDisk.Snapshot diskSnapshot = disk.snapshot();
        ItemStack slotSnapshot = existing.copy();
        ItemStack extracted = ref.extractRaw(key, available);
        if (extracted.isEmpty()) {
            disk.restore(diskSnapshot);
            return OpResult.fail("informationera.msg.not_enough", key.itemId());
        }
        if (extracted.getCount() < available) {
            // 真实库存与布局不同步（例如槽位被升级临时封住）：退回后按实际数量走部分取出，
            // 绝不在只取出一部分时清掉全部别名。
            ref.reinsert(extracted);
            disk.restore(diskSnapshot);
            ItemStack partial = ref.extract(key, extracted.getCount(), keepFileId);
            if (partial.isEmpty()) {
                disk.restore(diskSnapshot);
                return OpResult.fail("informationera.msg.not_enough", key.itemId());
            }
            if (existing.isEmpty()) {
                slot.set(partial);
            } else {
                existing.grow(partial.getCount());
                slot.set(existing);
            }
            slot.setChanged();
            menu.broadcastChanges();
            ref.save();
            return OpResult.ok("informationera.msg.withdraw_alias_partial",
                    String.valueOf(partial.getCount()));
        }
        if (existing.isEmpty()) {
            slot.set(extracted);
        } else {
            existing.grow(extracted.getCount());
            slot.set(existing);
        }
        slot.setChanged();

        int affected = WithdrawAliasConfirmation.settle(disk, ticket, choice, keepFileId,
                ref.visibleAliases(ticket.key()), ref.preservedAliases(ticket.key()));
        if (affected < 0) {
            slot.set(slotSnapshot);
            ref.reinsert(extracted);
            disk.restore(diskSnapshot);
            menu.broadcastChanges();
            return OpResult.fail(choice == WithdrawAliasConfirmation.Choice.KEEP_ONE
                    ? "informationera.msg.withdraw_alias_mismatch"
                    : "informationera.msg.withdraw_ticket_invalid");
        }
        info.aliasCount = ticket.aliasCount();
        menu.broadcastChanges();
        ref.save();
        return OpResult.ok(choice == WithdrawAliasConfirmation.Choice.KEEP_ONE
                ? "informationera.msg.withdraw_alias_kept"
                : "informationera.msg.withdraw_alias_removed", String.valueOf(extracted.getCount()));
    }

    private static OpResult issueWithdrawTicket(ServerPlayer player, DiskBackend ref,
                                                WithdrawAliasConfirmation.Preflight preflight,
                                                ItemKey key, WithdrawAliasConfirmation.Target target,
                                                int slotIndex, int containerId, ReplyInfo info) {
        String storageId = ref == null ? "" : ref.ticketStorageId();
        if (storageId.isEmpty()) {
            return OpResult.fail("informationera.msg.no_card");
        }
        WithdrawAliasConfirmation.Ticket ticket = WITHDRAW_TICKETS.issue(
                player.getUUID(), storageId, key,
                preflight.keepFileId(), preflight.available(), preflight.aliasCount(),
                preflight.fingerprint(), target, slotIndex, containerId,
                System.currentTimeMillis());
        if (ticket == null) {
            return OpResult.fail("informationera.msg.internal_error");
        }
        info.ticket = ticket.token();
        info.aliasCount = preflight.aliasCount();
        info.noMutation = true;
        // 预检不改磁盘，也不弹错误提示：客户端会根据票据显示确认框。
        return OpResult.ok("");
    }

    /**
     * 确认「取出并移出库存」：票据一次性、绑定玩家/储存身份/物品/点选文件。
     *
     * <p>确认时重新读取库存与物品栏空间，并在磁盘快照中完成别名清理。若实际只能放进一部分，
     * 只执行部分取出并保留全部别名；任何失败都会回滚磁盘与已放入的物品。
     */
    private static OpResult confirmWithdraw(ServerPlayer player, PlayerDiskStore store, DeviceSlots device,
                                            List<String> args, ReplyInfo info) {
        String token = arg(args, 0, "");
        WithdrawAliasConfirmation.Choice choice = parseWithdrawChoice(arg(args, 1, ""));
        String keepFileId = arg(args, 2, "");
        if (choice == null) {
            return OpResult.fail("informationera.msg.withdraw_ticket_invalid");
        }
        WithdrawAliasConfirmation.Ticket ticket =
                WITHDRAW_TICKETS.take(player.getUUID(), token, System.currentTimeMillis());
        if (ticket == null) {
            return OpResult.fail("informationera.msg.withdraw_ticket_invalid");
        }
        if (choice == WithdrawAliasConfirmation.Choice.CANCEL) {
            // 取消永远无状态变化，也不因库存/切盘过期而报错；票据已经在这里作废。
            info.noMutation = true;
            return OpResult.ok("");
        }
        if (player.isRemoved() || !player.isAlive()) {
            return OpResult.fail("informationera.msg.withdraw_ticket_invalid");
        }
        String storageId = ticket.storageId();
        DiskBackend ref = resolveRef(player, storageId);
        java.util.Set<String> ticketAliases = ref == null
                ? java.util.Set.of() : ref.visibleAliases(ticket.key());
        if (ref == null || !ref.matchesTicketStorage(storageId)
                || !WithdrawAliasConfirmation.matches(ref.disk(), ticket, ticketAliases)) {
            return OpResult.fail("informationera.msg.withdraw_ticket_invalid");
        }
        if (!ref.isRestricted() && !ref.hasRealStorage() && !DiskAccess.canConvert(player)) {
            return OpResult.fail("informationera.msg.no_reactor");
        }
        if (choice == WithdrawAliasConfirmation.Choice.KEEP_ONE
                && !ticket.keepFileId().equals(ref.hasRealStorage() ? inner(keepFileId) : keepFileId)) {
            return OpResult.fail("informationera.msg.withdraw_alias_mismatch");
        }
        String effectiveKeep = ref.hasRealStorage() ? inner(keepFileId) : keepFileId;
        if (!ref.canWithdraw(ticket.key(), effectiveKeep.isEmpty() ? null : effectiveKeep)) {
            return OpResult.fail("informationera.msg.shared_withdraw_denied");
        }
        if (ref.hasRealStorage()) {
            return ticket.target() == WithdrawAliasConfirmation.Target.SLOT
                    ? confirmItemDiskSlot(player, ref, ticket, choice, effectiveKeep, info)
                    : confirmItemDiskInventory(player, ref, ticket, choice, effectiveKeep, info);
        }
        PlayerDisk disk = ref.disk();
        java.util.Set<String> visibleAliases = ref.visibleAliases(ticket.key());
        java.util.Set<String> preservedAliases = ref.preservedAliases(ticket.key());
        return ticket.target() == WithdrawAliasConfirmation.Target.SLOT
                ? confirmIntoSlot(player, disk, ticket, choice, effectiveKeep, info,
                visibleAliases, preservedAliases)
                : confirmIntoInventory(player, disk, ticket, choice, effectiveKeep, info,
                visibleAliases, preservedAliases);
    }

    // ---------------------------------------------------------------- 跨盘真实转移

    /**
     * 跨盘预检：只校验并签发票据，不改任何库存。
     *
     * <p>参数：{@code sourceDrive}, {@code targetDrive}, {@code targetFolderKey},
     * {@code requestId}, {@code sourceFileKey}。sourceFileKey 只需一个代表文件；
     * 同一 ItemKey 的其它别名由服务端从磁盘重新统计，避免多选重复扣减。
     */
    private static OpResult preflightCrossDrive(ServerPlayer player, boolean transferAll,
                                                List<String> args, ReplyInfo info) {
        String requestId = arg(args, 3, "");
        info.crossRequestId = requestId;
        String sourceDrive = PlayerDiskService.normalizeDriveId(arg(args, 0, ""));
        String targetDrive = PlayerDiskService.normalizeDriveId(arg(args, 1, ""));
        String targetFolderKey = arg(args, 2, DriveKey.rootKey(targetDrive == null
                ? DriveKey.CARD : targetDrive));
        String sourceFileKey = arg(args, 4, "");
        if (requestId.isEmpty() || sourceDrive == null || targetDrive == null
                || sourceFileKey.isEmpty()) {
            return OpResult.fail("informationera.msg.cross_drive_invalid");
        }
        if (sourceDrive.equals(targetDrive)) {
            return OpResult.fail("informationera.msg.cross_drive_same_disk");
        }
        if (!sourceDrive.equals(PlayerDiskService.normalizeDriveId(sourceFileKey))
                || !targetDrive.equals(PlayerDiskService.normalizeDriveId(targetFolderKey))) {
            return OpResult.fail("informationera.msg.cross_drive_invalid");
        }
        DiskBackend source = PlayerDiskService.resolveByDriveKey(player, sourceDrive);
        DiskBackend target = PlayerDiskService.resolveByDriveKey(player, targetDrive);
        if (source == null) {
            return missing(sourceDrive);
        }
        if (target == null) {
            return missing(targetDrive);
        }
        if (source.driveId().equals(target.driveId())) {
            return OpResult.fail("informationera.msg.cross_drive_same_disk");
        }
        String sourceStorageKey = source.storageKey();
        String targetStorageKey = target.storageKey();
        if (sourceStorageKey == null || targetStorageKey == null) {
            return OpResult.fail("informationera.msg.cross_drive_unknown_identity");
        }
        if (intersects(source.storageIdentities(), target.storageIdentities())) {
            return OpResult.fail("informationera.msg.cross_drive_same_storage");
        }

        String sourceFileId = DriveKey.strip(sourceFileKey);
        if (!source.nodeVisible(sourceFileId)
                || (transferAll ? !source.accessLevel(sourceFileId).canWrite()
                : !source.accessLevel(sourceFileId).canRead())) {
            return OpResult.fail("informationera.msg.shared_write_required");
        }
        DiskFile file = source.disk().file(sourceFileId);
        if (file == null) {
            return OpResult.fail("informationera.msg.cross_drive_file_missing");
        }
        ItemKey key = file.key();
        if (!source.canWithdraw(key, sourceFileId)) {
            return OpResult.fail("informationera.msg.shared_withdraw_denied");
        }
        long available = realQuantity(source, key);
        if (available < 0L) {
            return OpResult.fail("informationera.msg.cross_drive_unknown_identity");
        }
        if (available <= 0L) {
            return OpResult.fail("informationera.msg.not_enough", key.itemId());
        }
        int aliasCount = source.visibleAliases(key).size();
        String fingerprint = visibleAliasFingerprint(source, key);
        String sourceFolderId = source.disk().parentOf(sourceFileId);
        if (sourceFolderId == null) {
            sourceFolderId = DiskFolder.ROOT_ID;
        }

        String targetFolderId = DriveKey.strip(targetFolderKey);
        if (!target.nodeVisible(targetFolderId) || !target.accessLevel(targetFolderId).canWrite()) {
            return OpResult.fail("informationera.msg.shared_write_required");
        }
        DiskFolder targetFolder = target.disk().folder(targetFolderId);
        if (targetFolder == null || targetFolder.isRecycleBin()
                || target.disk().isUnderRecycleBin(targetFolderId)) {
            return OpResult.fail("informationera.msg.cross_drive_target_invalid");
        }
        long maxQuantity = available;
        if (!target.hasRealStorage()) {
            long capacity = cardCapacity(player);
            long used = target.disk().totalQuantity();
            maxQuantity = Math.min(maxQuantity, Math.max(0L, capacity - used));
            if (maxQuantity <= 0L) {
                return OpResult.fail("informationera.msg.disk_full", used + " / " + capacity);
            }
        }
        ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", key.itemId());
        }
        if (!target.allowsDeposit(player, probe)) {
            return OpResult.fail("informationera.msg.cross_drive_nesting");
        }

        CROSS_DRIVE_BATCH_TICKETS.forget(player.getUUID());
        CrossDriveTransfer.Ticket ticket = CROSS_DRIVE_TICKETS.issue(player.getUUID(),
                sourceDrive, targetDrive, source.ticketStorageId(), target.ticketStorageId(),
                sourceStorageKey, targetStorageKey, sourceFolderId, targetFolderId, sourceFileId,
                key, available, aliasCount, fingerprint, transferAll, maxQuantity,
                System.currentTimeMillis());
        if (ticket == null) {
            return OpResult.fail("informationera.msg.internal_error");
        }
        info.crossTicket = ticket.token();
        // 别名去留完全由来源盘设置决定：两种模式都没有“保留哪一个”的客户端选择。
        info.crossPlan = available + "|0|" + maxQuantity + "|"
                + (transferAll ? 1 : 0);
        return OpResult.ok("");
    }

    /**
     * 多选/文件夹整批预检：服务端重新枚举真实子树，按源盘 + ItemKey 去重，只签发票据。
     *
     * <p>复制只保留目标盘真实数量为 0 的种类，每种计划 {@code ceil(n/2)}；剪切/拖动
     * 请求全部数量，不因目标已有而跳过。文件夹会按相对目录链重新创建目标文件夹，
     * 但这里不写入任何布局或库存。
     */
    private static OpResult preflightCrossDriveBatch(ServerPlayer player, boolean transferAll,
                                                     List<String> args, ReplyInfo info) {
        String requestId = arg(args, 3, "");
        info.crossRequestId = requestId;
        String sourceDrive = PlayerDiskService.normalizeDriveId(arg(args, 0, ""));
        String targetDrive = PlayerDiskService.normalizeDriveId(arg(args, 1, ""));
        String targetFolderKey = arg(args, 2, DriveKey.rootKey(targetDrive == null
                ? DriveKey.CARD : targetDrive));
        if (requestId.isEmpty() || sourceDrive == null || targetDrive == null
                || args.size() <= 5) {
            return OpResult.fail("informationera.msg.cross_drive_invalid");
        }
        if (sourceDrive.equals(targetDrive)) {
            return OpResult.fail("informationera.msg.cross_drive_same_disk");
        }
        if (!targetDrive.equals(PlayerDiskService.normalizeDriveId(targetFolderKey))) {
            return OpResult.fail("informationera.msg.cross_drive_invalid");
        }
        DiskBackend source = PlayerDiskService.resolveByDriveKey(player, sourceDrive);
        DiskBackend target = PlayerDiskService.resolveByDriveKey(player, targetDrive);
        if (source == null) {
            return missing(sourceDrive);
        }
        if (target == null) {
            return missing(targetDrive);
        }
        if (source.driveId().equals(target.driveId())) {
            return OpResult.fail("informationera.msg.cross_drive_same_disk");
        }
        String sourceStorageKey = source.storageKey();
        String targetStorageKey = target.storageKey();
        if (sourceStorageKey == null || targetStorageKey == null) {
            return OpResult.fail("informationera.msg.cross_drive_unknown_identity");
        }
        if (intersects(source.storageIdentities(), target.storageIdentities())) {
            return OpResult.fail("informationera.msg.cross_drive_same_storage");
        }

        Set<String> selectedIds = new LinkedHashSet<>();
        for (int i = 5; i < args.size(); i++) {
            String raw = arg(args, i, "");
            if (raw.isBlank()) {
                continue;
            }
            if (!sourceDrive.equals(PlayerDiskService.normalizeDriveId(raw))) {
                return OpResult.fail("informationera.msg.cross_drive_invalid");
            }
            selectedIds.add(DriveKey.strip(raw));
            if (selectedIds.size() > CrossDriveTransfer.MAX_BATCH_SELECTIONS) {
                return OpResult.fail("informationera.msg.cross_drive_too_many");
            }
        }
        if (selectedIds.isEmpty()) {
            return OpResult.fail("informationera.msg.cross_drive_invalid");
        }
        for (String id : selectedIds) {
            if (!source.nodeVisible(id)
                    || (transferAll ? !source.accessLevel(id).canWrite()
                    : !source.accessLevel(id).canRead())) {
                return OpResult.fail("informationera.msg.shared_write_required");
            }
        }
        BatchSourceScan scan = scanBatchSource(source.disk(), new ArrayList<>(selectedIds));
        if (scan == null) {
            return OpResult.fail("informationera.msg.cross_drive_invalid");
        }
        for (BatchSourceFile scanned : scan.files()) {
            if (!source.nodeVisible(scanned.fileId())
                    || (transferAll ? !source.accessLevel(scanned.fileId()).canWrite()
                    : !source.accessLevel(scanned.fileId()).canRead())) {
                return OpResult.fail("informationera.msg.shared_write_required");
            }
        }

        String targetFolderId = DriveKey.strip(targetFolderKey);
        if (!target.nodeVisible(targetFolderId) || !target.accessLevel(targetFolderId).canWrite()) {
            return OpResult.fail("informationera.msg.shared_write_required");
        }
        DiskFolder targetFolder = target.disk().folder(targetFolderId);
        if (targetFolder == null || targetFolder.isRecycleBin()
                || target.disk().isUnderRecycleBin(targetFolderId)) {
            return OpResult.fail("informationera.msg.cross_drive_target_invalid");
        }

        Map<ItemKey, CrossDriveTransfer.BatchLine> lines = new LinkedHashMap<>();
        Set<ItemKey> seenKinds = new HashSet<>();
        int existingKinds = 0;
        long plannedTotal = 0L;
        long availableTotal = 0L;
        for (BatchSourceFile sourceFile : scan.files()) {
            ItemKey key = sourceFile.key();
            if (!seenKinds.add(key)) {
                continue;
            }
            long available = realQuantity(source, key);
            if (available < 0L) {
                return OpResult.fail("informationera.msg.cross_drive_unknown_identity");
            }
            if (available <= 0L) {
                continue;
            }
            long targetHas = realQuantity(target, key);
            if (targetHas < 0L) {
                return OpResult.fail("informationera.msg.cross_drive_unknown_identity");
            }
            if (!transferAll && targetHas > 0L) {
                existingKinds++;
                continue;
            }
            long planned = transferAll ? available : CrossDriveTransfer.copyHalf(available);
            if (lines.size() >= CrossDriveTransfer.MAX_BATCH_LINES) {
                return OpResult.fail("informationera.msg.cross_drive_too_many");
            }
            if (!source.canWithdraw(key, sourceFile.fileId())) {
                return OpResult.fail("informationera.msg.shared_withdraw_denied");
            }
            ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
            if (probe.isEmpty()) {
                return OpResult.fail("informationera.msg.unknown_item", key.itemId());
            }
            if (!target.allowsDeposit(player, probe)) {
                return OpResult.fail("informationera.msg.cross_drive_nesting");
            }
            lines.put(key, new CrossDriveTransfer.BatchLine(sourceFile.fileId(), key,
                    sourceFile.name(), available, planned, source.visibleAliases(key).size(),
                    visibleAliasFingerprint(source, key), sourceFile.targetPath()));
            plannedTotal = saturatingAdd(plannedTotal, planned);
            availableTotal = saturatingAdd(availableTotal, available);
        }

        if (lines.isEmpty()) {
            // 整批都是 0 库存别名：不签发票据、不弹确认。
            return OpResult.ok("");
        }
        CROSS_DRIVE_TICKETS.forget(player.getUUID());
        CrossDriveTransfer.BatchTicket ticket = CROSS_DRIVE_BATCH_TICKETS.issue(
                player.getUUID(), sourceDrive, targetDrive, source.ticketStorageId(),
                target.ticketStorageId(), sourceStorageKey, targetStorageKey, targetFolderId,
                !transferAll, new ArrayList<>(selectedIds), scan.fingerprint(),
                new ArrayList<>(lines.values()), System.currentTimeMillis());
        if (ticket == null) {
            return OpResult.fail("informationera.msg.internal_error");
        }
        info.crossTicket = ticket.token();
        info.crossPlan = "b1|" + (transferAll ? 0 : 1) + "|" + lines.size() + "|"
                + existingKinds + "|" + plannedTotal + "|" + availableTotal + "|"
                + scan.files().size();
        return OpResult.ok("");
    }

    private static CrossDriveTransfer.BatchTicket takeBatchTicket(UUID playerId, String token) {
        return CROSS_DRIVE_BATCH_TICKETS.take(playerId, token, System.currentTimeMillis());
    }

    private static OpResult confirmCrossDriveBatch(ServerPlayer player,
                                                   CrossDriveTransfer.BatchTicket ticket,
                                                   CrossDriveTransfer.Choice choice,
                                                   ReplyInfo info) {
        if (choice == CrossDriveTransfer.Choice.CANCEL) {
            info.noMutation = true;
            return OpResult.ok("");
        }
        DiskBackend source = PlayerDiskService.resolveByDriveKey(player, ticket.sourceDrive());
        DiskBackend target = PlayerDiskService.resolveByDriveKey(player, ticket.targetDrive());
        if (source == null || target == null
                || !source.matchesTicketStorage(ticket.sourceStorageId())
                || !target.matchesTicketStorage(ticket.targetStorageId())) {
            return OpResult.fail("informationera.msg.cross_drive_ticket_invalid");
        }
        if (source.driveId().equals(target.driveId())) {
            return OpResult.fail("informationera.msg.cross_drive_same_disk");
        }
        String sourceStorageKey = source.storageKey();
        String targetStorageKey = target.storageKey();
        if (sourceStorageKey == null || targetStorageKey == null
                || !sourceStorageKey.equals(ticket.sourceStorageKey())
                || !targetStorageKey.equals(ticket.targetStorageKey())
                || intersects(source.storageIdentities(), target.storageIdentities())) {
            return OpResult.fail("informationera.msg.cross_drive_ticket_invalid");
        }
        if (!target.nodeVisible(ticket.targetFolderId())
                || !target.accessLevel(ticket.targetFolderId()).canWrite()) {
            return OpResult.fail("informationera.msg.shared_write_required");
        }
        for (String selected : ticket.selectedKeys()) {
            if (!source.nodeVisible(selected) || !source.accessLevel(selected).canWrite()) {
                return OpResult.fail("informationera.msg.shared_write_required");
            }
        }
        DiskFolder targetFolder = target.disk().folder(ticket.targetFolderId());
        if (targetFolder == null || targetFolder.isRecycleBin()
                || target.disk().isUnderRecycleBin(ticket.targetFolderId())) {
            return OpResult.fail("informationera.msg.cross_drive_target_invalid");
        }
        BatchSourceScan scan = scanBatchSource(source.disk(), ticket.selectedKeys());
        if (scan == null || !scan.fingerprint().equals(ticket.sourceTreeFingerprint())) {
            return OpResult.fail("informationera.msg.cross_drive_ticket_stale");
        }
        for (CrossDriveTransfer.BatchLine line : ticket.lines()) {
            DiskFile file = source.disk().file(line.sourceFileId());
            if (file == null || !file.key().equals(line.key())) {
                return OpResult.fail("informationera.msg.cross_drive_ticket_stale");
            }
            if (!source.canWithdraw(line.key(), line.sourceFileId())) {
                return OpResult.fail("informationera.msg.shared_withdraw_denied");
            }
            long available = realQuantity(source, line.key());
            if (available != line.available()
                    || source.visibleAliases(line.key()).size() != line.aliasCount()
                    || !visibleAliasFingerprint(source, line.key()).equals(line.fingerprint())) {
                return OpResult.fail("informationera.msg.cross_drive_ticket_stale");
            }
        }

        long remainingCapacity = target.hasRealStorage()
                ? Long.MAX_VALUE
                : Math.max(0L, cardCapacity(player) - target.disk().totalQuantity());
        long totalAccepted = 0L;
        long totalPlanned = 0L;
        int acceptedKinds = 0;
        int skippedExisting = 0;
        boolean capacityBlocked = false;
        for (CrossDriveTransfer.BatchLine line : ticket.lines()) {
            if (ticket.copy()) {
                long targetHas = realQuantity(target, line.key());
                if (targetHas < 0L) {
                    continue;
                }
                if (targetHas > 0L) {
                    skippedExisting++;
                    continue;
                }
            }
            long desired = source.transferableAmount(line.key(), line.planned());
            if (remainingCapacity != Long.MAX_VALUE) {
                desired = Math.min(desired, remainingCapacity);
            }
            if (desired <= 0L) {
                if (remainingCapacity != Long.MAX_VALUE && remainingCapacity <= 0L) {
                    capacityBlocked = true;
                }
                continue;
            }
            totalPlanned = saturatingAdd(totalPlanned, desired);
            PlayerDisk.Snapshot targetSnapshot = target.snapshot();
            String folderId = ensureBatchTargetPath(target.disk(), ticket.targetFolderId(),
                    line.targetPath());
            if (folderId == null) {
                target.restore(targetSnapshot);
                continue;
            }
            long accepted;
            try {
                accepted = target.insert(line.key(), desired, line.displayName(), folderId);
            } catch (RuntimeException | LinkageError failure) {
                target.restore(targetSnapshot);
                continue;
            }
            if (accepted <= 0L) {
                target.restore(targetSnapshot);
                continue;
            }
            PlayerDisk.Snapshot sourceSnapshot = source.snapshot();
            long actual = accepted;
            if (source.hasRealStorage()) {
                try {
                    actual = source.extractRawAmount(line.key(), accepted);
                } catch (RuntimeException | LinkageError failure) {
                    rollbackTarget(target, targetSnapshot, line.key(), accepted);
                    source.restore(sourceSnapshot);
                    continue;
                }
                if (actual <= 0L) {
                    rollbackTarget(target, targetSnapshot, line.key(), accepted);
                    source.restore(sourceSnapshot);
                    continue;
                }
                if (actual < accepted) {
                    target.restore(targetSnapshot);
                    if (target.hasRealStorage()) {
                        target.discard(line.key(), accepted - actual);
                    }
                    target.disk().deposit(folderId, line.key(), actual, line.displayName());
                    accepted = actual;
                }
            }
            long withdrawn;
            try {
                withdrawn = source.withdrawStored(line.key(), actual, null);
            } catch (RuntimeException failure) {
                withdrawn = 0L;
            }
            if (withdrawn != actual) {
                source.restore(sourceSnapshot);
                if (source.hasRealStorage() && actual > 0L) {
                    source.reinsertAmount(line.key(), actual, player.registryAccess());
                }
                rollbackTarget(target, targetSnapshot, line.key(), accepted);
                continue;
            }
            source.save();
            target.save();
            totalAccepted = saturatingAdd(totalAccepted, actual);
            acceptedKinds++;
            if (remainingCapacity != Long.MAX_VALUE) {
                remainingCapacity = Math.max(0L, remainingCapacity - actual);
            }
        }
        if (totalAccepted <= 0L) {
            info.noMutation = true;
            if (capacityBlocked) {
                return OpResult.fail("informationera.msg.disk_target_full");
            }
            return OpResult.ok("informationera.msg.cross_drive_batch_none");
        }
        if (totalAccepted < totalPlanned) {
            return OpResult.ok("informationera.msg.cross_drive_batch_partial",
                    totalAccepted + "|" + totalPlanned);
        }
        return OpResult.ok("informationera.msg.cross_drive_batch_transferred",
                totalAccepted + "|" + acceptedKinds);
    }

    record BatchSourceFile(String fileId, ItemKey key, String name,
                           List<String> targetPath) {
    }

    record BatchSourceScan(List<BatchSourceFile> files, String fingerprint) {
    }

    static BatchSourceScan scanBatchSource(PlayerDisk disk, List<String> selectedIds) {
        List<BatchSourceFile> files = new ArrayList<>();
        Set<String> seenFiles = new HashSet<>();
        List<String> fingerprintIds = new ArrayList<>();
        int[] budget = new int[]{0};
        for (String id : selectedIds) {
            if (!scanBatchNode(disk, id, List.of(), files, seenFiles, fingerprintIds, budget)) {
                return null;
            }
        }
        fingerprintIds.sort(String::compareTo);
        return new BatchSourceScan(List.copyOf(files),
                String.join("\u001f", fingerprintIds));
    }

    private static boolean scanBatchNode(PlayerDisk disk, String id, List<String> path,
                                         List<BatchSourceFile> files, Set<String> seenFiles,
                                         List<String> fingerprintIds, int[] budget) {
        if (id == null || id.isBlank() || ++budget[0] > CrossDriveTransfer.MAX_BATCH_NODES
                || DiskFolder.RECYCLE_ID.equals(id) || disk.isUnderRecycleBin(id)) {
            return false;
        }
        DiskFolder folder = disk.folder(id);
        if (folder != null) {
            List<String> nextPath = path;
            if (!DiskFolder.ROOT_ID.equals(id)) {
                String name = folder.name();
                if (name == null || name.isBlank() || ".".equals(name) || "..".equals(name)) {
                    return false;
                }
                nextPath = appendPath(path, name);
                if (nextPath.size() > 32) {
                    return false;
                }
            }
            for (String child : disk.childrenOf(id)) {
                if (DiskFolder.RECYCLE_ID.equals(child) || disk.isUnderRecycleBin(child)) {
                    continue;
                }
                if (!scanBatchNode(disk, child, nextPath, files, seenFiles, fingerprintIds, budget)) {
                    return false;
                }
            }
            return true;
        }
        DiskFile file = disk.file(id);
        if (file == null) {
            return false;
        }
        // 0 库存文件只是分类占位，不是可转移实物；批量枚举和确认都忽略它。
        if (disk.quantityOf(file.key()) <= 0L) {
            return true;
        }
        if (seenFiles.add(id)) {
            files.add(new BatchSourceFile(id, file.key(), file.name(), List.copyOf(path)));
            fingerprintIds.add(id + "\u001e" + String.join("/", path));
        }
        return true;
    }

    private static List<String> appendPath(List<String> path, String name) {
        List<String> result = new ArrayList<>(path.size() + 1);
        result.addAll(path);
        result.add(name);
        return result;
    }

    private static String visibleAliasFingerprint(DiskBackend backend, ItemKey key) {
        if (backend == null || key == null) {
            return "";
        }
        java.util.TreeSet<String> ids = new java.util.TreeSet<>(backend.visibleAliases(key));
        return String.join("", ids);
    }

    private static long realQuantity(DiskBackend backend, ItemKey key) {
        if (backend == null || key == null) {
            return -1L;
        }
        try {
            return backend.hasRealStorage()
                    ? backend.count(key) : backend.disk().quantityOf(key);
        } catch (RuntimeException | LinkageError failure) {
            return -1L;
        }
    }

    private static long saturatingAdd(long current, long amount) {
        if (amount <= 0L) {
            return current;
        }
        return current > Long.MAX_VALUE - amount ? Long.MAX_VALUE : current + amount;
    }

    private static String ensureBatchTargetPath(PlayerDisk disk, String base, List<String> path) {
        if (disk == null || base == null || path == null) {
            return null;
        }
        String current = base;
        if (disk.folder(current) == null) {
            return null;
        }
        for (String name : path) {
            if (name == null || name.isBlank() || ".".equals(name) || "..".equals(name)
                    || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
                return null;
            }
            String child = PathRuleRouter.findChildFolder(disk, current, name);
            if (child == null) {
                OpResult created = disk.createFolder(current, name);
                if (!created.isOk()) {
                    return null;
                }
                child = PathRuleRouter.findChildFolder(disk, current, name);
                if (child == null) {
                    return null;
                }
            }
            current = child;
        }
        return current;
    }

    /**
     * 确认跨盘票据。数量与别名选择由客户端提交，但每个字段都按票据快照重新校验；
     * 任何过期、换盘、换文件、数量/别名变化、目标容量变化都不会写入。
     *
     * <p>参数：{@code token}, {@code quantity}, {@code choice}（keep/remove/cancel）。
     */
    private static OpResult confirmCrossDrive(ServerPlayer player, List<String> args, ReplyInfo info) {
        String token = arg(args, 0, "");
        long requested = parseLong(arg(args, 1, "0"), 0L);
        CrossDriveTransfer.Choice choice = parseCrossChoice(arg(args, 2, ""));
        if (choice == null) {
            return OpResult.fail("informationera.msg.cross_drive_invalid");
        }
        CrossDriveTransfer.BatchTicket batch = takeBatchTicket(player.getUUID(), token);
        if (batch != null) {
            return confirmCrossDriveBatch(player, batch, choice, info);
        }
        CrossDriveTransfer.Ticket ticket = CROSS_DRIVE_TICKETS.take(player.getUUID(), token,
                System.currentTimeMillis());
        if (ticket == null) {
            return OpResult.fail("informationera.msg.cross_drive_ticket_invalid");
        }
        if (choice == CrossDriveTransfer.Choice.CANCEL) {
            info.noMutation = true;
            return OpResult.ok("");
        }
        if (player.isRemoved() || !player.isAlive()) {
            return OpResult.fail("informationera.msg.cross_drive_ticket_invalid");
        }

        DiskBackend source = PlayerDiskService.resolveByDriveKey(player, ticket.sourceDrive());
        DiskBackend target = PlayerDiskService.resolveByDriveKey(player, ticket.targetDrive());
        if (source == null || target == null
                || !source.matchesTicketStorage(ticket.sourceStorageId())
                || !target.matchesTicketStorage(ticket.targetStorageId())) {
            return OpResult.fail("informationera.msg.cross_drive_ticket_invalid");
        }
        if (source.driveId().equals(target.driveId())) {
            return OpResult.fail("informationera.msg.cross_drive_same_disk");
        }
        String sourceStorageKey = source.storageKey();
        String targetStorageKey = target.storageKey();
        if (sourceStorageKey == null || targetStorageKey == null
                || !sourceStorageKey.equals(ticket.sourceStorageKey())
                || !targetStorageKey.equals(ticket.targetStorageKey())) {
            return OpResult.fail("informationera.msg.cross_drive_ticket_invalid");
        }
        if (intersects(source.storageIdentities(), target.storageIdentities())) {
            return OpResult.fail("informationera.msg.cross_drive_same_storage");
        }

        if (!source.nodeVisible(ticket.sourceFileId())
                || !source.accessLevel(ticket.sourceFileId()).canWrite()
                || !target.nodeVisible(ticket.targetFolderId())
                || !target.accessLevel(ticket.targetFolderId()).canWrite()) {
            return OpResult.fail("informationera.msg.shared_write_required");
        }
        DiskFile file = source.disk().file(ticket.sourceFileId());
        if (file == null || !file.key().equals(ticket.key())) {
            return OpResult.fail("informationera.msg.cross_drive_ticket_invalid");
        }
        if (!source.canWithdraw(ticket.key(), ticket.sourceFileId())) {
            return OpResult.fail("informationera.msg.shared_withdraw_denied");
        }
        String sourceFolderId = source.disk().parentOf(ticket.sourceFileId());
        if (sourceFolderId == null) {
            sourceFolderId = DiskFolder.ROOT_ID;
        }
        if (!sourceFolderId.equals(ticket.sourceFolderId())
                || source.disk().quantityOf(ticket.key()) != ticket.available()
                || source.visibleAliases(ticket.key()).size() != ticket.aliasCount()
                || !ticket.fingerprint().equals(visibleAliasFingerprint(source, ticket.key()))) {
            return OpResult.fail("informationera.msg.cross_drive_ticket_stale");
        }
        DiskFolder targetFolder = target.disk().folder(ticket.targetFolderId());
        if (targetFolder == null || targetFolder.isRecycleBin()
                || target.disk().isUnderRecycleBin(ticket.targetFolderId())) {
            return OpResult.fail("informationera.msg.cross_drive_target_invalid");
        }

        long maxQuantity = ticket.available();
        if (!target.hasRealStorage()) {
            long capacity = cardCapacity(player);
            long used = target.disk().totalQuantity();
            maxQuantity = Math.min(maxQuantity, Math.max(0L, capacity - used));
            if (maxQuantity <= 0L) {
                return OpResult.fail("informationera.msg.disk_full", used + " / " + capacity);
            }
        }
        long chosen = ticket.transferAll() ? ticket.available() : requested;
        if (chosen <= 0L || chosen > ticket.available()) {
            return OpResult.fail("informationera.msg.cross_drive_invalid_amount");
        }
        long quantity = source.transferableAmount(ticket.key(), Math.min(chosen, maxQuantity));
        if (quantity <= 0L) return OpResult.fail("informationera.msg.not_enough", ticket.key().itemId());
        boolean fullDrain = quantity == ticket.available();
        ItemStack probe = ItemStacks.stackOf(ticket.key(), 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", ticket.key().itemId());
        }
        if (!target.allowsDeposit(player, probe)) {
            return OpResult.fail("informationera.msg.cross_drive_nesting");
        }
        return executeCrossDrive(player, source, target, ticket, quantity, fullDrain, choice, info);
    }

    private static OpResult executeCrossDrive(ServerPlayer player, DiskBackend source,
                                              DiskBackend target,
                                              CrossDriveTransfer.Ticket ticket,
                                              long quantity, boolean fullDrain,
                                              CrossDriveTransfer.Choice choice, ReplyInfo info) {
        PlayerDisk.Snapshot sourceSnapshot = source.snapshot();
        PlayerDisk.Snapshot targetSnapshot = target.snapshot();
        DiskFile sourceFile = source.disk().file(ticket.sourceFileId());
        if (sourceFile == null) {
            return OpResult.fail("informationera.msg.cross_drive_ticket_invalid");
        }
        String displayName = sourceFile.name();

        long accepted;
        try {
            accepted = target.insert(ticket.key(), quantity, displayName, ticket.targetFolderId());
        } catch (RuntimeException | LinkageError failure) {
            target.restore(targetSnapshot);
            return OpResult.fail("informationera.msg.internal_error");
        }
        if (accepted <= 0L) {
            target.restore(targetSnapshot);
            target.save();
            return OpResult.fail("informationera.msg.disk_target_full");
        }

        long actual = accepted;
        if (source.hasRealStorage()) {
            try {
                actual = source.extractRawAmount(ticket.key(), accepted);
            } catch (RuntimeException | LinkageError failure) {
                rollbackTarget(target, targetSnapshot, ticket.key(), accepted);
                source.restore(sourceSnapshot);
                return OpResult.fail("informationera.msg.internal_error");
            }
            if (actual <= 0L) {
                rollbackTarget(target, targetSnapshot, ticket.key(), accepted);
                source.restore(sourceSnapshot);
                return OpResult.fail("informationera.msg.not_enough", ticket.key().itemId());
            }
        }

        // 源真实库存只够一部分时，把目标多接收的部分退回，保持两边一致。
        if (actual < accepted) {
            target.restore(targetSnapshot);
            if (target.hasRealStorage()) {
                target.discard(ticket.key(), accepted - actual);
            }
            target.disk().deposit(ticket.targetFolderId(), ticket.key(), actual, displayName);
            target.save();
        }

        boolean layoutApplied = applySourceLayout(source, ticket, actual,
                fullDrain && actual == ticket.available(), choice,
                source.preservedAliases(ticket.key()));
        if (!layoutApplied) {
            source.restore(sourceSnapshot);
            if (source.hasRealStorage() && actual > 0L) {
                source.reinsertAmount(ticket.key(), actual, player.registryAccess());
            }
            rollbackTarget(target, targetSnapshot, ticket.key(), actual);
            return OpResult.fail("informationera.msg.cross_drive_source_changed");
        }
        source.save();
        target.save();
        if (actual < quantity) {
            return OpResult.ok("informationera.msg.cross_drive_partial",
                    actual + "|" + quantity);
        }
        return OpResult.ok("informationera.msg.cross_drive_transferred", String.valueOf(actual));
    }

    /**
     * 只改源盘布局，真实物品（槽位型盘）已在上一步取出。
     *
     * @return false 表示保留文件无效等布局失败；调用方必须回滚真实库存与目标
     */
    private static boolean applySourceLayout(DiskBackend source, CrossDriveTransfer.Ticket ticket,
                                             long actual, boolean fullDrain,
                                             CrossDriveTransfer.Choice choice,
                                             java.util.Set<String> preservedAliases) {
        PlayerDisk disk = source.disk();
        try {
            if (fullDrain) {
                java.util.Set<String> protect = preservedAliases == null
                        ? java.util.Set.of() : preservedAliases;
                // 来源盘设置与 ACL 已决定保留哪些别名；客户端（含旧票据）的 KEEP 选择不能
                // 额外保留一个可写别名。
                return disk.withdrawAllPreservingAliases(ticket.key(), protect,
                        java.util.Set.of()) >= 0;
            }
            return WithdrawAliasConfirmation.withdrawPartial(disk, ticket.key(), actual) == actual;
        } catch (RuntimeException failure) {
            return false;
        }
    }

    private static void rollbackTarget(DiskBackend target, PlayerDisk.Snapshot snapshot,
                                       ItemKey key, long inserted) {
        target.restore(snapshot);
        if (target.hasRealStorage() && inserted > 0L) {
            target.discard(key, inserted);
        }
        target.save();
    }

    private static long cardCapacity(ServerPlayer player) {
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return 0L;
        }
        DeviceSlots device = store.deviceOf(player.getUUID());
        return DiskAccess.capacity(player, device.cardCount());
    }

    private static boolean intersects(java.util.Set<String> first, java.util.Set<String> second) {
        if (first == null || second == null) {
            return false;
        }
        for (String value : first) {
            if (second.contains(value)) {
                return true;
            }
        }
        return false;
    }

    private static CrossDriveTransfer.Choice parseCrossChoice(String raw) {
        if ("keep".equals(raw)) {
            return CrossDriveTransfer.Choice.KEEP_SOURCE_FILE;
        }
        if ("remove".equals(raw)) {
            return CrossDriveTransfer.Choice.REMOVE_SOURCE_ALIASES;
        }
        if ("cancel".equals(raw)) {
            return CrossDriveTransfer.Choice.CANCEL;
        }
        return null;
    }

    private static OpResult confirmIntoInventory(ServerPlayer player, PlayerDisk disk,
                                                 WithdrawAliasConfirmation.Ticket ticket,
                                                 WithdrawAliasConfirmation.Choice choice,
                                                 String keepFileId, ReplyInfo info,
                                                 java.util.Set<String> visibleAliases,
                                                 java.util.Set<String> preservedAliases) {
        ItemKey key = ticket.key();
        ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", key.itemId());
        }
        long available = ticket.available();
        long room = inventoryRoom(player, key, probe, available);
        if (room <= 0L) {
            return OpResult.fail("informationera.msg.inventory_full");
        }

        PlayerDisk.Snapshot diskSnapshot = disk.snapshot();
        ItemStack[] inventorySnapshot = captureInventory(player);
        long take = Math.min(available, room);
        long moved = placeIntoInventory(player, key, take);
        if (moved <= 0L) {
            restoreInventory(player, inventorySnapshot);
            return OpResult.fail("informationera.msg.inventory_full");
        }
        if (moved < available) {
            // 空间不够，只能部分放入：不能清别名。
            long taken = WithdrawAliasConfirmation.withdrawPartial(disk, key, moved);
            if (taken != moved) {
                rollbackInventory(disk, diskSnapshot, player, inventorySnapshot);
                return OpResult.fail("informationera.msg.internal_error");
            }
            broadcastInventory(player);
            return OpResult.ok("informationera.msg.withdraw_alias_partial", String.valueOf(taken));
        }

        int affected = WithdrawAliasConfirmation.settle(disk, ticket, choice, keepFileId,
                visibleAliases, preservedAliases);
        if (affected < 0) {
            rollbackInventory(disk, diskSnapshot, player, inventorySnapshot);
            return OpResult.fail(choice == WithdrawAliasConfirmation.Choice.KEEP_ONE
                    ? "informationera.msg.withdraw_alias_mismatch"
                    : "informationera.msg.withdraw_ticket_invalid");
        }
        info.aliasCount = ticket.aliasCount();
        broadcastInventory(player);
        return OpResult.ok(choice == WithdrawAliasConfirmation.Choice.KEEP_ONE
                ? "informationera.msg.withdraw_alias_kept"
                : "informationera.msg.withdraw_alias_removed", String.valueOf(moved));
    }

    private static OpResult confirmIntoSlot(ServerPlayer player, PlayerDisk disk,
                                            WithdrawAliasConfirmation.Ticket ticket,
                                            WithdrawAliasConfirmation.Choice choice,
                                            String keepFileId, ReplyInfo info,
                                            java.util.Set<String> visibleAliases,
                                            java.util.Set<String> preservedAliases) {
        int slotIndex = ticket.slotIndex();
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null || menu.containerId != ticket.containerId()
                || slotIndex < 0 || slotIndex >= menu.slots.size()) {
            return OpResult.fail("informationera.msg.no_container");
        }
        Slot slot = menu.getSlot(slotIndex);
        if (!slot.isActive()) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        ItemKey key = ticket.key();
        ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", key.itemId());
        }
        if (!slot.mayPlace(probe)) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        ItemStack existing = slot.getItem();
        if (!existing.isEmpty()) {
            ItemKey existingKey = ItemStacks.keyOf(existing, player.registryAccess());
            if (existingKey == null || !existingKey.equals(key)) {
                return OpResult.fail("informationera.msg.slot_occupied");
            }
        }
        int max = slot.getMaxStackSize(existing.isEmpty() ? probe : existing);
        int room = Math.max(0, max - existing.getCount());
        if (room <= 0) {
            return OpResult.fail("informationera.msg.slot_full");
        }
        long available = ticket.available();
        long take = Math.min(available, room);

        PlayerDisk.Snapshot diskSnapshot = disk.snapshot();
        ItemStack slotSnapshot = existing.copy();
        ItemStack produced = ItemStacks.stackOf(key, take, player.registryAccess());
        if (produced.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", key.itemId());
        }
        produced.setCount((int) take);
        if (existing.isEmpty()) {
            slot.set(produced);
        } else {
            existing.grow((int) take);
            slot.set(existing);
        }
        slot.setChanged();

        if (take < available) {
            long taken = WithdrawAliasConfirmation.withdrawPartial(disk, key, take);
            if (taken != take) {
                rollbackSlot(disk, diskSnapshot, slot, slotSnapshot, menu);
                return OpResult.fail("informationera.msg.internal_error");
            }
            menu.broadcastChanges();
            return OpResult.ok("informationera.msg.withdraw_alias_partial", String.valueOf(taken));
        }

        int affected = WithdrawAliasConfirmation.settle(disk, ticket, choice, keepFileId,
                visibleAliases, preservedAliases);
        if (affected < 0) {
            rollbackSlot(disk, diskSnapshot, slot, slotSnapshot, menu);
            return OpResult.fail(choice == WithdrawAliasConfirmation.Choice.KEEP_ONE
                    ? "informationera.msg.withdraw_alias_mismatch"
                    : "informationera.msg.withdraw_ticket_invalid");
        }
        info.aliasCount = ticket.aliasCount();
        menu.broadcastChanges();
        return OpResult.ok(choice == WithdrawAliasConfirmation.Choice.KEEP_ONE
                ? "informationera.msg.withdraw_alias_kept"
                : "informationera.msg.withdraw_alias_removed", String.valueOf(take));
    }

    private static WithdrawAliasConfirmation.Choice parseWithdrawChoice(String raw) {
        if ("remove".equals(raw)) {
            return WithdrawAliasConfirmation.Choice.REMOVE_ALL;
        }
        if ("keep".equals(raw)) {
            return WithdrawAliasConfirmation.Choice.KEEP_ONE;
        }
        if ("cancel".equals(raw)) {
            return WithdrawAliasConfirmation.Choice.CANCEL;
        }
        return null;
    }

    /** 玩家主物品栏（0–35）还能放下多少个该物品；只是预估值，确认时以实际放入为准。 */
    private static long inventoryRoom(ServerPlayer player, ItemKey key, ItemStack probe, long limit) {
        Inventory inventory = player.getInventory();
        var registries = player.registryAccess();
        int max = Math.max(1, probe.getMaxStackSize());
        long room = 0L;
        for (int i = 0; i < 36 && room < limit; i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty()) {
                room += max;
            } else if (key.equals(ItemStacks.keyOf(stack, registries))) {
                room += Math.max(0, stack.getMaxStackSize() - stack.getCount());
            }
        }
        return Math.min(room, limit);
    }

    private static long placeIntoInventory(ServerPlayer player, ItemKey key, long amount) {
        if (amount <= 0L) {
            return 0L;
        }
        ItemStack produced = ItemStacks.stackOf(key, amount, player.registryAccess());
        if (produced.isEmpty()) {
            return 0L;
        }
        produced.setCount((int) amount);
        player.addItem(produced);
        long moved = amount - produced.getCount();
        if (moved > 0L) {
            player.getInventory().setChanged();
        }
        return moved;
    }

    private static ItemStack[] captureInventory(ServerPlayer player) {
        ItemStack[] snapshot = new ItemStack[36];
        for (int i = 0; i < snapshot.length; i++) {
            snapshot[i] = player.getInventory().getItem(i).copy();
        }
        return snapshot;
    }

    private static void restoreInventory(ServerPlayer player, ItemStack[] snapshot) {
        if (snapshot == null) {
            return;
        }
        for (int i = 0; i < snapshot.length; i++) {
            player.getInventory().setItem(i, snapshot[i].copy());
        }
        player.getInventory().setChanged();
    }

    private static void rollbackInventory(PlayerDisk disk, PlayerDisk.Snapshot snapshot,
                                          ServerPlayer player, ItemStack[] inventorySnapshot) {
        disk.restore(snapshot);
        restoreInventory(player, inventorySnapshot);
        broadcastInventory(player);
    }

    private static void rollbackSlot(PlayerDisk disk, PlayerDisk.Snapshot snapshot, Slot slot,
                                     ItemStack slotSnapshot, AbstractContainerMenu menu) {
        disk.restore(snapshot);
        slot.set(slotSnapshot);
        slot.setChanged();
        menu.broadcastChanges();
    }

    private static void broadcastInventory(ServerPlayer player) {
        AbstractContainerMenu menu = player.containerMenu;
        if (menu != null) {
            menu.broadcastChanges();
        }
    }

    /** 死亡、重生或退出时丢弃该玩家未确认的票据；切盘由确认时的卡 uuid 校验兜底。 */
    public static void forgetWithdrawTickets(ServerPlayer player) {
        if (player != null) {
            WITHDRAW_TICKETS.forget(player.getUUID());
            CROSS_DRIVE_TICKETS.forget(player.getUUID());
            CROSS_DRIVE_BATCH_TICKETS.forget(player.getUUID());
        }
    }

    public static void clearWithdrawTickets() {
        WITHDRAW_TICKETS.clear();
        CROSS_DRIVE_TICKETS.clear();
        CROSS_DRIVE_BATCH_TICKETS.clear();
    }

    // ---------------------------------------------------------------- 工具

    /**
     * 把服务端储存身份转成只用于客户端去重的稳定 token。
     *
     * <p>共享投影的原始储存键可能包含所有者的卡 UUID；客户端只需要判断「是不是同一份
     * 库存」，不需要知道底层身份，因此发送派生 token 而不是原文。
     */
    private static String dedupeKey(String storageKey) {
        if (storageKey == null || storageKey.isEmpty()) {
            return "";
        }
        return UUID.nameUUIDFromBytes(storageKey.getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .toString();
    }

    private static void reply(ServerPlayer player, PlayerDiskStore store, DeviceSlots device,
                              OpResult result, ReplyInfo info) {
        PlayerDisk cardDisk = null;
        if (!info.skipCard && store != null && device != null && device.cardCount() > 0) {
            DiskBackend card = resolveRef(player, DriveKey.CARD);
            if (card != null) {
                cardDisk = card.disk();
            }
        }
        if (store != null && device != null) {
            applyCardNames(device, store);
        }
        String payload = cardDisk == null ? "" : DiskPayload.encode(DiskCodec.encode(cardDisk));
        List<DrivePayload.Drive> drives = new ArrayList<>();
        if (store != null) {
            try {
                // 每次回包都重新解析当前玩家仍持有的槽位型磁盘并同步布局：
                // 外部拾取/取出/管道输入都能立刻反映到界面。
                for (DiskBackend backend : PlayerDiskService.extraBackends(player)) {
                    try {
                        ItemKey iconKey = ItemStacks.keyOf(backend.iconStack(), player.registryAccess());
                        if (iconKey == null) {
                            continue;
                        }
                        drives.add(new DrivePayload.Drive(backend.driveId(), iconKey,
                                backend.displayName(), backend.view(), "", "", false,
                                dedupeKey(backend.storageKey())));
                    } catch (RuntimeException broken) {
                        // 单只坏盘只从本次回包中省略，不影响其它磁盘/储存卡。
                    }
                }
                // 共享盘以同一份真实库存的 ACL 投影加入列表；不暴露 handler，不进入自动路由。
                for (cc.sighs.informationera.server.share.SharedDiskBackend backend
                        : cc.sighs.informationera.server.share.SharedDiskService.mounts(player)) {
                    try {
                        ItemKey iconKey = ItemStacks.keyOf(backend.iconStack(), player.registryAccess());
                        if (iconKey == null) {
                            continue;
                        }
                        drives.add(new DrivePayload.Drive(backend.driveId(), iconKey,
                                backend.displayName(), backend.view(),
                                backend.entry().owner().toString(),
                                backend.entry().ownerName(), true, dedupeKey(backend.storageKey())));
                    } catch (RuntimeException broken) {
                        // 单条坏共享不影响其它盘。
                    }
                }
            } catch (RuntimeException ignored) {
                // 单只磁盘数据异常不能连带储存卡/规则状态一起失效。
            }
        }
        String extraPayload = DrivePayload.encode(drives);
        PathRuleStore pathStore = PathRuleStore.get(player.getServer());
        UUID chipId = store == null ? null : activeChipId(player, store.deviceOf(player.getUUID()));
        PathRuleStore.ChipState chipState = pathStore == null || chipId == null
                ? new PathRuleStore.ChipState(chipId, false, "", false, false, true, 0, List.of())
                : pathStore.state(chipId);
        String rules = pathStore == null || chipId == null ? "" : PathRuleStore.wireText(chipState.rules());
        boolean automatic = pathStore != null && chipId != null && pathStore.automatic(chipId);
        boolean autoCreate = pathStore == null || chipId == null || pathStore.autoCreateFolders(chipId);
        int revision = pathStore == null || chipId == null ? 0 : pathStore.revision(chipId);
        List<RuleContainerService.Info> ruleInfos = pathStore == null
                ? List.of() : RuleContainerService.list(player, pathStore);
        String selectedRuleKey = selectedRuleContainer(player, ruleInfos);
        String encodedRuleContainers = RuleContainerService.encodeInfos(ruleInfos);
        String encodedRuleContainer = pathStore == null || selectedRuleKey.isEmpty()
                ? "" : RuleContainerService.encodeState(pathStore.containerState(selectedRuleKey));
        // 设备插槽每次一并回推：客户端靠它渲染开始菜单、并决定资源管理器按钮是否出现。
        String encodedDevice = store == null ? "" : store.deviceOf(player.getUUID()).encode(player.registryAccess());
        boolean cardTooLarge = payload == null;
        boolean extraTooLarge = extraPayload == null;
        if (cardTooLarge || extraTooLarge) {
            // 超过网络字符串预算时绝不发送半截/违规快照。只丢掉超限的那一部分，
            // 另一部分仍然下发；空 payload 让客户端保留上一份磁盘镜像。
            NetworkManager.sendToPlayer(DiskStatePacket.of(cardTooLarge ? "" : payload,
                    encodedDevice, rules, chipId, chipState.initialized(), chipState.initMode(),
                    automatic, autoCreate, revision, false,
                    "informationera.msg.disk_state_too_large", "",
                    info.ticket, info.aliasCount, info.requestId,
                    extraTooLarge ? "" : extraPayload,
                    info.crossTicket, info.crossPlan, info.crossRequestId,
                    encodedRuleContainers, encodedRuleContainer), player);
            return;
        }
        NetworkManager.sendToPlayer(DiskStatePacket.of(payload, encodedDevice, rules, chipId,
                chipState.initialized(), chipState.initMode(), automatic, autoCreate, revision,
                result.isOk(), result.messageKey(), result.arg(),
                info.ticket, info.aliasCount, info.requestId, extraPayload,
                info.crossTicket, info.crossPlan, info.crossRequestId,
                encodedRuleContainers, encodedRuleContainer), player);
    }

    private static String selectedRuleContainer(ServerPlayer player,
                                                 List<RuleContainerService.Info> infos) {
        String stored = SELECTED_RULE_CONTAINER.get(player.getUUID());
        if (stored != null) {
            for (RuleContainerService.Info info : infos) {
                if (info.key().equals(stored)) {
                    return stored;
                }
            }
        }
        String fallback = infos.isEmpty() ? "" : infos.get(0).key();
        if (!fallback.isEmpty()) {
            SELECTED_RULE_CONTAINER.put(player.getUUID(), fallback);
        } else {
            SELECTED_RULE_CONTAINER.remove(player.getUUID());
        }
        return fallback;
    }

    private static List<String> tail(List<String> args) {
        return args.isEmpty() ? List.of() : args.subList(1, args.size());
    }

    private static String arg(List<String> args, int index, String fallback) {
        return index >= 0 && index < args.size() && args.get(index) != null ? args.get(index) : fallback;
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
