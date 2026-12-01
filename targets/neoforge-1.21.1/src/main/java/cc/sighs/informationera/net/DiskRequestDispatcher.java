package cc.sighs.informationera.net;

import cc.sighs.informationera.disk.DiskCodec;
import cc.sighs.informationera.disk.DiskService;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.OpResult;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.disk.WithdrawAliasConfirmation;
import cc.sighs.informationera.item.PathRuleChipData;
import cc.sighs.informationera.item.StorageCardItem;
import cc.sighs.informationera.server.PathRuleRouter;
import cc.sighs.informationera.server.PathRuleSpecial;
import cc.sighs.informationera.server.PathRuleStore;
import cc.sighs.informationera.server.PlayerDiskStore;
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

import java.util.ArrayList;
import java.util.List;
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
    /** 功能模块区槽位标识的前缀，后面直接跟槽位号。 */
    private static final String SLOT_MODULE = "module";
    /** 服务端票据：每个玩家同时只有一张，短时有效，取用即失效。 */
    private static final WithdrawAliasConfirmation.Tickets WITHDRAW_TICKETS =
            new WithdrawAliasConfirmation.Tickets();

    private DiskRequestDispatcher() {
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
        PlayerDisk disk = null;
        // STATUS 只回设备插槽：切界面就会发一次，不该每次都把整棵树推一遍。
        if (result.isOk() && packet.kind() != RequestType.STATUS && !device.card().isEmpty()) {
            disk = resolveDisk(player, store, device);
            // 把磁盘当前的名字同步到卡上：tooltip 上显示的名字要跟着磁盘改名走。
            StorageCardItem.applyDiskName(device.card(), disk.diskName());
            if (!info.noMutation) {
                disk.purgeExpiredRecycleEntries(System.currentTimeMillis());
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
        reply(player, disk, store, result, info);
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
        PlayerDisk disk = null;
        if (!device.card().isEmpty()) {
            disk = resolveDisk(player, store, device);
            StorageCardItem.applyDiskName(device.card(), disk.diskName());
        }
        reply(player, disk, store, OpResult.ok(""), new ReplyInfo());
    }

    /**
     * 从设备里的卡解析出磁盘。
     *
     * <p>卡还没绑 uuid 就现分一个；玩家名下的旧盘（老存档里按玩家分片的那种）顺手挪到这张卡上，
     * 这样老玩家插第一张卡时看到的是自己原来的盘，而不是一个空盘。
     */
    private static PlayerDisk resolveDisk(ServerPlayer player, PlayerDiskStore store, DeviceSlots device) {
        UUID cardId = StorageCardItem.ensureDiskId(device.card());
        store.adoptLegacyDisk(player.getUUID(), cardId);
        return store.diskOfCard(cardId, StorageCardItem.defaultDiskName(cardId));
    }

    /**
     * 保证当前设备里的芯片有服务端分配的稳定身份，并把旧存档中该玩家的规则迁到它上面。
     *
     * <p>身份只在服务端生成：外部装入的新芯片即使客户端同时提交了任意 chip id，也会在这里
     * 得到自己的 UUID；之后客户端提交的 chip id 必须与它一致才可能读写规则。
     */
    private static void ensureChipIdentity(ServerPlayer player, PlayerDiskStore store, DeviceSlots device) {
        boolean assigned = !PathRuleChipData.hasUuid(device.pathRuleChip());
        UUID chipId = PathRuleChipData.ensureUuid(device.pathRuleChip());
        if (chipId == null) {
            return;
        }
        if (assigned) {
            store.markPlayerDirty(player.getUUID());
        }
        PathRuleStore rules = PathRuleStore.get(player.getServer());
        if (rules != null) {
            rules.migrateLegacy(chipId, player.getUUID());
        }
    }

    private static UUID installedChipId(DeviceSlots device) {
        return PathRuleChipData.uuid(device.pathRuleChip());
    }

    private static boolean isConversion(int kind) {
        return kind == RequestType.DEPOSIT
                || kind == RequestType.WITHDRAW
                || kind == RequestType.WITHDRAW_TO_INVENTORY
                || kind == RequestType.WITHDRAW_CONFIRM;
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
            return OpResult.ok("informationera.msg.opened");
        }
        if (packet.kind() == RequestType.PATH_RULES) {
            return updatePathRules(player, store, device, args);
        }
        if (packet.kind() == RequestType.PATH_RULE_INIT) {
            return initializePathRules(player, store, device, args);
        }
        if (device.card().isEmpty()) {
            return OpResult.fail("informationera.msg.no_card");
        }
        // 虚实转换要先有反应炉：没有它，磁盘只能浏览，物品坍缩不进去也还原不出来。
        if (isConversion(packet.kind()) && !DiskAccess.canConvert(player)) {
            return OpResult.fail("informationera.msg.no_reactor");
        }
        PlayerDisk disk = resolveDisk(player, store, device);
        switch (packet.kind()) {
            case RequestType.OPEN:
                return OpResult.ok("informationera.msg.opened");
            case RequestType.CREATE_FOLDER:
                return disk.createFolder(arg(args, 0, disk.defaultDropFolderId()), arg(args, 1, "New folder"));
            case RequestType.RENAME:
                return disk.rename(arg(args, 0, ""), arg(args, 1, ""));
            case RequestType.RENAME_DISK:
                return disk.renameDisk(arg(args, 0, ""));
            case RequestType.MOVE:
                return disk.transfer(tail(args), arg(args, 0, ""), false);
            case RequestType.COPY:
                return disk.transfer(tail(args), arg(args, 0, ""), true);
            case RequestType.TO_RECYCLE:
                return disk.toRecycleBin(args);
            case RequestType.RESTORE:
                return disk.restoreFromRecycleBin(args);
            case RequestType.PURGE:
                return disk.purge(args);
            case RequestType.EMPTY_RECYCLE:
                return disk.emptyRecycleBin();
            case RequestType.DEPOSIT:
                return deposit(player, disk, device, args);
            case RequestType.WITHDRAW:
                return withdraw(player, disk, device, args, info);
            case RequestType.WITHDRAW_TO_INVENTORY:
                return withdrawToInventory(player, disk, device, args, info);
            case RequestType.WITHDRAW_CONFIRM:
                return confirmWithdraw(player, disk, device, args, info);
            default:
                return OpResult.fail("informationera.msg.unknown_request", String.valueOf(packet.kind()));
        }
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
        PathRuleRequest.Parsed parsed = PathRuleRequest.decode(args);
        if (parsed == null) {
            return OpResult.fail("informationera.msg.rules_rejected");
        }
        UUID installed = installedChipId(device);
        if (installed == null || !installed.equals(parsed.chipId())) {
            return OpResult.fail("informationera.msg.rules_chip_mismatch");
        }
        PathRuleStore pathStore = PathRuleStore.get(player.getServer());
        if (pathStore == null) {
            return OpResult.fail("informationera.msg.no_disk");
        }
        pathStore.migrateLegacy(installed, player.getUUID());
        PlayerDisk disk = resolveDisk(player, store, device);
        if (disk == null) {
            return OpResult.fail("informationera.msg.no_disk");
        }
        pathStore.fillPaths(installed, disk);
        return pathStore.update(installed, disk, parsed.enabled(), parsed.autoCreateFolders(),
                parsed.revision(), parsed.rootDestination(), parsed.rootPath(), parsed.specialEnabled(),
                parsed.specialMode(), parsed.specialUseAutoCategorizationFolder(), parsed.rules())
                ? OpResult.ok("informationera.msg.rules_saved")
                : OpResult.fail("informationera.msg.rules_rejected");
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
        UUID installed = installedChipId(device);
        if (installed == null || !installed.equals(requested)) {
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
        // 勾选自动归类时，初始化阶段就把根节点建好；没有储存卡或自动建目录关闭时跳过，
        // 规则本身仍然初始化成功，之后按同一开关在执行阶段安全解析/创建。
        if (pathStore.specialUseAutoCategorizationFolder(installed)
                && pathStore.autoCreateFolders(installed) && !device.card().isEmpty()) {
            PlayerDisk disk = resolveDisk(player, store, device);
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
     * <p>参数：{@code slotId}（{@code card} 或 {@code module0} / {@code module1}）、{@code inventoryIndex}。
     * 索引用的是玩家物品栏自己的容器下标（0–35 是快捷栏与主物品栏），不是当前容器菜单的槽位
     * 下标——开始菜单是独立 Overlay，拿不到菜单下标，只能按物品栏编号来。
     */
    private static OpResult swapSlot(ServerPlayer player, PlayerDiskStore store,
                                     DeviceSlots device, List<String> args) {
        String slotId = arg(args, 0, "");
        boolean cardSlot = SLOT_CARD.equals(slotId);
        boolean pathSlot = "path".equals(slotId);
        int moduleIndex = cardSlot || pathSlot ? -1 : moduleIndexOf(slotId);
        if (!cardSlot && !pathSlot && moduleIndex < 0) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        int inventoryIndex = parseInt(arg(args, 1, "-1"), -1);
        Inventory inventory = player.getInventory();
        if (inventoryIndex < 0 || inventoryIndex >= inventory.getContainerSize()) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        ItemStack incoming = inventory.getItem(inventoryIndex);
        // 插卡区只收储存卡；模块区先不限制，留给你以后放任何东西。
        if (cardSlot && !incoming.isEmpty() && !(incoming.getItem() instanceof StorageCardItem)) {
            return OpResult.fail("informationera.msg.not_a_card");
        }
        if (pathSlot && !incoming.isEmpty()
                && (!incoming.is(cc.sighs.informationera.item.ModItems.PATH_RULE_CHIP.get()) || incoming.getCount() != 1)) {
            // 芯片槽只接受单独一枚：数量大于 1 的堆（指令/其它模组造出）存进设备后会按上限被夹到 1，
            // 造成无提示的物品损失，所以在入口直接拒绝。
            return OpResult.fail("informationera.msg.slot_rejected");
        }
        ItemStack current = cardSlot ? device.card() : pathSlot ? device.pathRuleChip() : device.module(moduleIndex);
        if (cardSlot) device.setCard(incoming);
        else if (pathSlot) device.setPathRuleChip(incoming);
        else device.setModule(moduleIndex, incoming);
        inventory.setItem(inventoryIndex, current);
        inventory.setChanged();
        if (pathSlot) {
            // 新装入的芯片在服务端生成身份；换下来的芯片保留自己的 UUID。
            ensureChipIdentity(player, store, device);
        }
        AbstractContainerMenu menu = player.containerMenu;
        if (menu != null) {
            menu.broadcastChanges();
        }
        store.markPlayerDirty(player.getUUID());
        return OpResult.ok("informationera.msg.slot_swapped");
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
    private static OpResult deposit(ServerPlayer player, PlayerDisk disk, DeviceSlots device, List<String> args) {
        String folderId = arg(args, 0, disk.defaultDropFolderId());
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
        long capacity = DiskAccess.capacity(player, device.card().getCount());
        if (used + incoming > capacity) {
            return OpResult.fail("informationera.msg.disk_full", used + " / " + capacity);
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

    // ---------------------------------------------------------------- 取出

    /**
     * 取出参数：{@code itemId}, {@code nbt}, {@code slotIndex}, {@code wanted},
     * 可选 {@code keepFileId}, {@code requestId}。
     *
     * <p>按目标槽位的上限取出（不可堆叠物品一次一个），放不下的部分留在磁盘。
     * 如果这次取出会把库存清零、且该物品有多个文件别名，则先签发确认票据、不移动任何物品。
     */
    private static OpResult withdraw(ServerPlayer player, PlayerDisk disk, DeviceSlots device,
                                     List<String> args, ReplyInfo info) {
        info.requestId = arg(args, 5, "");
        String itemId = arg(args, 0, "");
        String nbt = arg(args, 1, "");
        int slotIndex = parseInt(arg(args, 2, "-1"), -1);
        long wanted = parseLong(arg(args, 3, "1"), 1L);
        String keepFileId = arg(args, 4, "");
        if (itemId.isEmpty() || wanted <= 0L) {
            return OpResult.fail("informationera.msg.invalid_amount");
        }
        ItemKey key = new ItemKey(itemId, nbt);

        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null || slotIndex < 0 || slotIndex >= menu.slots.size()) {
            return OpResult.fail("informationera.msg.no_container");
        }
        Slot slot = menu.getSlot(slotIndex);
        if (!slot.isActive()) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }

        ItemStack probe = ItemStacks.stackOf(key, 1L, player.registryAccess());
        if (probe.isEmpty()) {
            return OpResult.fail("informationera.msg.unknown_item", itemId);
        }
        // 用真实的 1 个装校验槽位是否接受，避免拿空栈去问导致误判。
        if (!slot.mayPlace(probe)) {
            return OpResult.fail("informationera.msg.slot_rejected");
        }

        ItemStack existing = slot.getItem();
        // 目标槽必须是空的，或者已经装着同一种物品。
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
        long want = Math.min(wanted, room);

        WithdrawAliasConfirmation.Preflight preflight =
                WithdrawAliasConfirmation.preflight(disk, key, keepFileId, want, room);
        if (preflight.needsConfirmation()) {
            return issueWithdrawTicket(player, device, preflight, key,
                    WithdrawAliasConfirmation.Target.SLOT, slotIndex, menu.containerId, info);
        }
        if (WithdrawAliasConfirmation.requiresKeepFile(preflight)) {
            // 完整取空多个别名却没有合法保留文件：拒绝静默移除，等客户端带上真实条目 id。
            return OpResult.fail("informationera.msg.withdraw_alias_context_missing");
        }

        long taken = disk.withdraw(key, want);
        if (taken <= 0L) {
            return OpResult.fail("informationera.msg.not_enough", key.itemId());
        }
        ItemStack produced = ItemStacks.stackOf(key, taken, player.registryAccess());
        if (produced.isEmpty()) {
            // 兜底：物品构造失败就把数量还回磁盘。
            disk.deposit(null, key, taken);
            return OpResult.fail("informationera.msg.unknown_item", itemId);
        }
        if (existing.isEmpty()) {
            slot.set(produced);
        } else {
            existing.grow((int) taken);
            slot.set(existing);
        }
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
    private static OpResult withdrawToInventory(ServerPlayer player, PlayerDisk disk, DeviceSlots device,
                                                List<String> args, ReplyInfo info) {
        info.requestId = arg(args, 4, "");
        String itemId = arg(args, 0, "");
        String nbt = arg(args, 1, "");
        String keepFileId = arg(args, 3, "");
        if (itemId.isEmpty()) {
            return OpResult.fail("informationera.msg.invalid_amount");
        }
        ItemKey key = new ItemKey(itemId, nbt);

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

        WithdrawAliasConfirmation.Preflight preflight =
                WithdrawAliasConfirmation.preflight(disk, key, keepFileId, takeLimit, room);
        if (preflight.needsConfirmation()) {
            return issueWithdrawTicket(player, device, preflight, key,
                    WithdrawAliasConfirmation.Target.INVENTORY, -1, -1, info);
        }
        if (WithdrawAliasConfirmation.requiresKeepFile(preflight)) {
            return OpResult.fail("informationera.msg.withdraw_alias_context_missing");
        }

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
        long taken = disk.withdraw(key, moved);
        return OpResult.ok("informationera.msg.withdrawn", String.valueOf(taken));
    }

    private static OpResult issueWithdrawTicket(ServerPlayer player, DeviceSlots device,
                                                WithdrawAliasConfirmation.Preflight preflight,
                                                ItemKey key, WithdrawAliasConfirmation.Target target,
                                                int slotIndex, int containerId, ReplyInfo info) {
        UUID cardId = StorageCardItem.diskId(device.card());
        if (cardId == null) {
            return OpResult.fail("informationera.msg.no_card");
        }
        WithdrawAliasConfirmation.Ticket ticket = WITHDRAW_TICKETS.issue(
                player.getUUID(), cardId, key, preflight.keepFileId(),
                preflight.available(), preflight.aliasCount(), preflight.fingerprint(),
                target, slotIndex, containerId, System.currentTimeMillis());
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
     * 确认「取出并移出库存」：票据一次性、绑定玩家/储存卡/物品/点选文件。
     *
     * <p>确认时重新读取库存与物品栏空间，并在磁盘快照中完成别名清理。若实际只能放进一部分，
     * 只执行部分取出并保留全部别名；任何失败都会回滚磁盘与已放入的物品。
     */
    private static OpResult confirmWithdraw(ServerPlayer player, PlayerDisk disk, DeviceSlots device,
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
        UUID cardId = StorageCardItem.diskId(device.card());
        if (choice == WithdrawAliasConfirmation.Choice.CANCEL) {
            // 取消永远无状态变化，也不因库存/切盘过期而报错；票据已经在这里作废。
            info.noMutation = true;
            return OpResult.ok("");
        }
        if (player.isRemoved() || !player.isAlive() || cardId == null
                || !ticket.cardId().equals(cardId)
                || !WithdrawAliasConfirmation.matches(disk, ticket)) {
            return OpResult.fail("informationera.msg.withdraw_ticket_invalid");
        }
        if (choice == WithdrawAliasConfirmation.Choice.KEEP_ONE
                && !ticket.keepFileId().equals(keepFileId)) {
            return OpResult.fail("informationera.msg.withdraw_alias_mismatch");
        }
        return ticket.target() == WithdrawAliasConfirmation.Target.SLOT
                ? confirmIntoSlot(player, disk, ticket, choice, keepFileId, info)
                : confirmIntoInventory(player, disk, ticket, choice, keepFileId, info);
    }

    private static OpResult confirmIntoInventory(ServerPlayer player, PlayerDisk disk,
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

        int affected = WithdrawAliasConfirmation.settle(disk, ticket, choice, keepFileId);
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

        int affected = WithdrawAliasConfirmation.settle(disk, ticket, choice, keepFileId);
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
        }
    }

    public static void clearWithdrawTickets() {
        WITHDRAW_TICKETS.clear();
    }

    // ---------------------------------------------------------------- 工具

    private static void reply(ServerPlayer player, PlayerDisk disk, PlayerDiskStore store,
                              OpResult result, ReplyInfo info) {
        String payload = disk == null ? "" : DiskPayload.encode(DiskCodec.encode(disk));
        PathRuleStore pathStore = PathRuleStore.get(player.getServer());
        UUID chipId = store == null ? null : installedChipId(store.deviceOf(player.getUUID()));
        PathRuleStore.ChipState chipState = pathStore == null || chipId == null
                ? new PathRuleStore.ChipState(chipId, false, "", false, false, true, 0, List.of())
                : pathStore.state(chipId);
        String rules = pathStore == null || chipId == null ? "" : PathRuleStore.wireText(chipState.rules());
        boolean automatic = pathStore != null && chipId != null && pathStore.automatic(chipId);
        boolean autoCreate = pathStore == null || chipId == null || pathStore.autoCreateFolders(chipId);
        int revision = pathStore == null || chipId == null ? 0 : pathStore.revision(chipId);
        // 设备插槽每次一并回推：客户端靠它渲染开始菜单、并决定资源管理器按钮是否出现。
        String device = store == null ? "" : store.deviceOf(player.getUUID()).encode(player.registryAccess());
        if (payload == null) {
            // 超过网络字符串预算时绝不发送半截/违规快照；空 payload 让客户端保留上一份镜像，
            // 规则状态仍然照常下发，不能因为磁盘太大就把规则面板清空。
            NetworkManager.sendToPlayer(DiskStatePacket.of("", device, rules, chipId,
                    chipState.initialized(), chipState.initMode(), automatic, autoCreate, revision, false,
                    "informationera.msg.disk_state_too_large", "",
                    info.ticket, info.aliasCount, info.requestId), player);
            return;
        }
        NetworkManager.sendToPlayer(DiskStatePacket.of(payload, device, rules, chipId,
                chipState.initialized(), chipState.initMode(), automatic, autoCreate, revision,
                result.isOk(), result.messageKey(), result.arg(),
                info.ticket, info.aliasCount, info.requestId), player);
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
