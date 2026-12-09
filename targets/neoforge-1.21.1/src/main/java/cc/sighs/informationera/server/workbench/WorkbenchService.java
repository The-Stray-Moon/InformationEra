package cc.sighs.informationera.server.workbench;

import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.net.DiskRequestDispatcher;
import cc.sighs.informationera.net.WorkbenchStatePacket;
import cc.sighs.informationera.server.PathRuleAutomation;
import cc.sighs.informationera.server.disk.DiskBackend;
import cc.sighs.informationera.server.disk.PlayerDiskService;
import cc.sighs.informationera.util.DiskAccess;
import cc.sighs.informationera.util.ItemStacks;
import com.mojang.logging.LogUtils;
import com.sighs.apricityui.network.api.NetworkManager;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * 内建工作台：真实 {@link CraftingMenu} + 磁盘按批供料。
 *
 * <p>合成格是「配方模板」，批量合成不会消耗格子里的物品。每次请求都由服务端重新
 * 读取当前打开的 {@link CraftingMenu}，按原版 {@link RecipeType#CRAFTING} 配方管理器
 * 求值，校验结果槽、真实磁盘数量与玩家物品栏剩余空间，然后逐批从磁盘取出同物品、
 * 同组件的一份材料，把结果与容器返还物交给玩家。任何一步不成立都停止，只按已完成
 * 的批次消耗材料；绝不使用影子库存，也不改写合成格。
 */
public final class WorkbenchService {

    static final int OPEN = 1;
    static final int STATUS = 2;
    static final int CRAFT = 3;

    /** 原版 CraftingMenu 的固定槽位：0 是结果槽，1..9 是 3×3 合成格。 */
    private static final int RESULT_SLOT = 0;
    private static final int GRID_FIRST = 1;
    private static final int GRID_LAST = 9;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<UUID, Integer> SESSIONS = new HashMap<>();

    private WorkbenchService() {
    }

    // ---------------------------------------------------------------- 打开与关闭

    /** 打开一个真实 CraftingMenu；只有本方法登记的容器 id 才允许批量合成。 */
    public static void open(ServerPlayer player, String requestId) {
        if (player == null || player.isRemoved() || !player.isAlive() || player.isSpectator()) {
            send(player, requestId, OPEN, -1, false, "informationera.workbench.msg.denied", "", null);
            return;
        }
        Level level = player.serverLevel();
        OptionalInt opened = player.openMenu(new SimpleMenuProvider(
                (containerId, inventory, owner) -> new WorkbenchMenu(containerId, inventory, level),
                Component.translatable("informationera.workbench.title")));
        if (opened.isEmpty() || !(player.containerMenu instanceof CraftingMenu menu)) {
            send(player, requestId, OPEN, -1, false,
                    "informationera.workbench.msg.denied", "", null);
            return;
        }
        SESSIONS.put(player.getUUID(), menu.containerId);
        send(player, requestId, OPEN, menu.containerId, true, "", "", null);
    }

    /** 工作台菜单关闭后立即失效；新登录/重生也会丢弃，避免旧容器 id 被复用。 */
    public static void onContainerClosed(PlayerContainerEvent.Close event) {
        if (event == null || event.getEntity() == null) {
            return;
        }
        Player player = event.getEntity();
        Integer expected = SESSIONS.get(player.getUUID());
        AbstractContainerMenu closed = event.getContainer();
        if (expected != null && closed != null && expected == closed.containerId) {
            SESSIONS.remove(player.getUUID());
        }
    }

    public static void forget(ServerPlayer player) {
        if (player != null) {
            SESSIONS.remove(player.getUUID());
        }
    }

    /** 请求处理异常时的安全回包；不读取/修改磁盘与物品栏。 */
    public static void internalError(ServerPlayer player, String requestId, int kind, int containerId) {
        send(player, requestId, kind, containerId, false,
                "informationera.workbench.msg.internal_error", "", null);
    }

    // ---------------------------------------------------------------- 查询与合成

    public static void status(ServerPlayer player, String requestId, int containerId,
                              String requestedDrive, boolean readAllDisks, String outputTarget) {
        CraftingMenu menu = current(player, containerId);
        if (menu == null) {
            send(player, requestId, STATUS, containerId, false,
                    "informationera.workbench.msg.menu_invalid", "", null);
            return;
        }
        Plan plan = analyse(player, menu, requestedDrive, readAllDisks, outputTarget, false);
        if (plan.failureKey() != null) {
            send(player, requestId, STATUS, containerId, true,
                    plan.failureKey(), plan.failureArg(), plan);
            return;
        }
        send(player, requestId, STATUS, containerId, true,
                plan.maxBatches() > 0L ? "" : "informationera.workbench.msg.no_materials",
                "", plan);
    }

    public static void craft(ServerPlayer player, String requestId, int containerId,
                             String requestedDrive, long requested, boolean readAllDisks,
                             String outputTarget) {
        CraftingMenu menu = current(player, containerId);
        if (menu == null) {
            send(player, requestId, CRAFT, containerId, false,
                    "informationera.workbench.msg.menu_invalid", "", null);
            return;
        }
        Plan plan = analyse(player, menu, requestedDrive, readAllDisks, outputTarget, true);
        if (plan.failureKey() != null) {
            send(player, requestId, CRAFT, containerId, false,
                    plan.failureKey(), plan.failureArg(), plan);
            return;
        }
        long wanted = WorkbenchBatchMath.requestedBatches(requested, plan.maxBatches(),
                WorkbenchBatchMath.MAX_BATCHES_PER_REQUEST);
        if (wanted <= 0L) {
            send(player, requestId, CRAFT, containerId, false,
                    "informationera.workbench.msg.no_materials", "", plan);
            return;
        }
        int fits = plan.outputToDisk()
                ? fittingBatchesToDisk(plan.disk(), plan.perBatch(), (int) wanted)
                : fittingBatches(player, plan.perBatch(), (int) wanted);
        if (fits <= 0) {
            send(player, requestId, CRAFT, containerId, false,
                    "informationera.workbench.msg.output_full", "", plan);
            return;
        }
        long executed = Math.min(wanted, fits);

        ServerPlayer owner = player;
        Level level = player.serverLevel();
        CraftingContainer craftSlots = craftingSlots(menu);
        long crafted = 0L;
        boolean materialsChanged = false;
        while (crafted < executed) {
            Map<DiskBackend, List<ItemStack>> taken = new LinkedHashMap<>();
            boolean batchOk = true;
            try {
                for (Map.Entry<ItemKey, Integer> entry : plan.cellsPerKey().entrySet()) {
                    for (int copy = 0; copy < entry.getValue(); copy++) {
                        boolean got = false;
                        for (DiskBackend supply : plan.supplies()) {
                            ItemStack stack = supply.extract(entry.getKey(), 1L);
                            if (stack.isEmpty()) {
                                continue;
                            }
                            taken.computeIfAbsent(supply, key -> new ArrayList<>()).add(stack);
                            if (stack.getCount() != 1
                                    || !entry.getKey().equals(ItemStacks.keyOf(
                                    stack, owner.registryAccess()))) {
                                batchOk = false;
                            }
                            got = true;
                            break;
                        }
                        if (!batchOk || !got) {
                            batchOk = false;
                            break;
                        }
                    }
                    if (!batchOk) {
                        break;
                    }
                }
            } catch (RuntimeException | LinkageError failure) {
                // 磁盘/网络 provider 在批次中途抛错时，必须先退回这一批已经取出的材料。
                LOGGER.warn("Workbench extraction failed for player {}", player.getUUID(), failure);
                batchOk = false;
            }
            if (!batchOk) {
                returnTaken(player, taken);
                materialsChanged = true;
                break;
            }

            if (plan.outputToDisk()) {
                if (!deliverToDisk(player, plan.disk(), plan.result(), plan.remaining())) {
                    returnTaken(player, taken);
                    materialsChanged = true;
                    break;
                }
            } else {
                give(player, plan.result().copy());
                for (ItemStack remaining : plan.remaining()) {
                    give(player, remaining.copy());
                }
            }
            // 成就/事件是交付之后的观察点，不能让第三方监听器异常吞掉已经产出的物品。
            try {
                if (craftSlots != null) {
                    EventHooks.firePlayerCraftingEvent(player, plan.result().copy(), craftSlots);
                }
                plan.result().copyWithCount(1).onCraftedBy(level, player, 1);
            } catch (RuntimeException | LinkageError failure) {
                LOGGER.warn("Workbench crafting hook failed after delivery for {}",
                        player.getUUID(), failure);
            }
            crafted++;
        }

        if (crafted > 0L) {
            menu.broadcastChanges();
            PathRuleAutomation.resync(player);
        }
        if (crafted > 0L || materialsChanged) {
            savePlan(plan);
            DiskRequestDispatcher.pushState(player);
        }

        Plan after = analyse(player, menu, plan.diskDrive(), readAllDisks, outputTarget, true);
        long remainingMax = after.failureKey() == null ? after.maxBatches() : 0L;
        String messageKey;
        String messageArg = "";
        boolean ok = crafted > 0L;
        if (crafted <= 0L) {
            messageKey = materialsChanged
                    ? "informationera.workbench.msg.materials_changed"
                    : "informationera.workbench.msg.no_materials";
        } else if (crafted < requested) {
            messageKey = "informationera.workbench.msg.crafted_partial";
            messageArg = crafted + "|" + requested;
        } else {
            messageKey = "informationera.workbench.msg.crafted";
            messageArg = String.valueOf(crafted);
        }
        send(player, requestId, CRAFT, containerId, ok, messageKey, messageArg,
                after.failureKey() == null ? after : plan, remainingMax, crafted);
    }

    // ---------------------------------------------------------------- 计划

    private record Candidate(DiskBackend backend, WorkbenchDiskChoice.Option option) {
    }

    private record Plan(long maxBatches, String failureKey, String failureArg,
                        DiskBackend disk, List<DiskBackend> supplies, boolean outputToDisk,
                        String selectedDrive, String selectedName,
                        List<WorkbenchDiskChoice.Option> options,
                        Map<ItemKey, Integer> cellsPerKey,
                        List<ItemStack> perBatch, ItemStack result,
                        List<ItemStack> remaining) {

        String diskName() {
            return selectedName == null ? "" : selectedName;
        }

        String diskDrive() {
            return selectedDrive == null ? "" : selectedDrive;
        }
    }

    private static Plan failWithOptions(String key, String arg,
                                        List<WorkbenchDiskChoice.Option> options,
                                        WorkbenchDiskChoice.Option selected) {
        return new Plan(0L, key, arg == null ? "" : arg, null, List.of(), false,
                selected == null ? "" : selected.drive(),
                selected == null ? "" : selected.name(),
                options == null ? List.of() : options,
                Map.of(), List.of(), ItemStack.EMPTY, List.of());
    }

    /** 重新读取当前菜单、配方、结果槽与真实磁盘数量；不修改任何状态。 */
    private static Plan analyse(ServerPlayer player, CraftingMenu menu, String requestedDrive,
                                boolean readAllDisks, String outputTarget, boolean strictRequest) {
        Level level = player.serverLevel();
        List<WorkbenchDiskChoice.Option> initialOptions = eligibleOptions(player, Map.of());
        WorkbenchDiskChoice.Option initialSelected =
                WorkbenchDiskChoice.select(initialOptions, requestedDrive);
        List<ItemStack> cells = new ArrayList<>(9);
        boolean anyCell = false;
        for (int slot = GRID_FIRST; slot <= GRID_LAST; slot++) {
            ItemStack stack = menu.getSlot(slot).getItem();
            cells.add(stack.copy());
            anyCell |= !stack.isEmpty();
        }
        if (!anyCell) {
            return failWithOptions("informationera.workbench.msg.no_recipe", "",
                    initialOptions, initialSelected);
        }
        CraftingInput input = CraftingInput.of(3, 3, cells);
        Optional<RecipeHolder<CraftingRecipe>> found = level.getRecipeManager()
                .getRecipeFor(RecipeType.CRAFTING, input, level);
        if (found.isEmpty()) {
            return failWithOptions("informationera.workbench.msg.no_recipe", "",
                    initialOptions, initialSelected);
        }
        CraftingRecipe recipe = found.get().value();
        ItemStack assembled = recipe.assemble(input, level.registryAccess());
        if (assembled.isEmpty() || !assembled.isItemEnabled(level.enabledFeatures())) {
            return failWithOptions("informationera.workbench.msg.no_recipe", "",
                    initialOptions, initialSelected);
        }
        ItemStack shown = menu.getSlot(RESULT_SLOT).getItem();
        if (shown.isEmpty() || !ItemStack.isSameItemSameComponents(shown, assembled)
                || shown.getCount() != assembled.getCount()) {
            return failWithOptions("informationera.workbench.msg.recipe_changed", "",
                    initialOptions, initialSelected);
        }

        CraftingContainer craftSlots = craftingSlots(menu);
        if (craftSlots == null) {
            return failWithOptions("informationera.workbench.msg.menu_invalid", "",
                    initialOptions, initialSelected);
        }
        List<ItemStack> remaining = remainingItems(player, level, craftSlots);
        List<ItemStack> perBatch = new ArrayList<>();
        perBatch.add(assembled.copy());
        for (ItemStack stack : remaining) {
            if (!stack.isEmpty()) {
                perBatch.add(stack.copy());
            }
        }

        Map<ItemKey, Integer> cellsPerKey = new LinkedHashMap<>();
        for (ItemStack cell : cells) {
            if (cell.isEmpty()) {
                continue;
            }
            ItemKey key = ItemStacks.keyOf(cell, player.registryAccess());
            if (key == null) {
                return failWithOptions("informationera.workbench.msg.unknown_item", "",
                        initialOptions, initialSelected);
            }
            cellsPerKey.merge(key, 1, Integer::sum);
        }
        if (cellsPerKey.isEmpty()) {
            return failWithOptions("informationera.workbench.msg.no_recipe", "",
                    initialOptions, initialSelected);
        }

        List<DiskBackend> local = localDisks(player);
        if (local.isEmpty()) {
            return failWithOptions("informationera.workbench.msg.no_disk", "",
                    List.of(), null);
        }
        boolean anyEligible = false;
        for (DiskBackend candidate : local) {
            if (eligible(player, candidate)) {
                anyEligible = true;
                break;
            }
        }
        if (!anyEligible) {
            return failWithOptions("informationera.workbench.msg.reactor_required", "",
                    List.of(), null);
        }

        List<Candidate> candidates = eligibleCandidates(player, cellsPerKey);
        if (candidates.isEmpty()) {
            return failWithOptions("informationera.workbench.msg.disk_unavailable", "",
                    List.of(), null);
        }
        List<WorkbenchDiskChoice.Option> options = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            options.add(candidate.option());
        }
        List<WorkbenchDiskChoice.Option> ordered = WorkbenchDiskChoice.sorted(options);
        WorkbenchDiskChoice.Option selected =
                WorkbenchDiskChoice.select(ordered, requestedDrive);
        if (selected == null) {
            return failWithOptions("informationera.workbench.msg.disk_unavailable", "",
                    ordered, null);
        }
        // 显式选中的盘必须真实存在；craft 不会静默换到另一块盘。STATUS 可以自动回退，
        // 让界面先显示当前真正可用的供料盘。
        if (strictRequest && requestedDrive != null && !requestedDrive.isEmpty()
                && !selected.drive().equals(requestedDrive)) {
            return failWithOptions("informationera.workbench.msg.disk_unavailable", "",
                    ordered, selected);
        }
        Candidate chosen = null;
        for (Candidate candidate : candidates) {
            if (candidate.option().drive().equals(selected.drive())) {
                chosen = candidate;
                break;
            }
        }
        if (chosen == null) {
            return failWithOptions("informationera.workbench.msg.disk_unavailable", "",
                    ordered, selected);
        }
        List<DiskBackend> supplies;
        long max;
        if (readAllDisks) {
            supplies = new ArrayList<>(candidates.size());
            for (Candidate candidate : candidates) {
                supplies.add(candidate.backend());
            }
            max = combinedMax(supplies, cellsPerKey);
        } else {
            supplies = List.of(chosen.backend());
            max = selected.max();
        }
        return new Plan(max, null, "", chosen.backend(), List.copyOf(supplies),
                "disk".equals(outputTarget), selected.drive(), selected.name(), ordered,
                cellsPerKey, perBatch, assembled, remaining);
    }

    /** 原版结果槽取走时会用到的容器返还物；使用与 ResultSlot 相同的 crafting player 上下文。 */
    private static List<ItemStack> remainingItems(ServerPlayer player, Level level,
                                                  CraftingContainer craftSlots) {
        CraftingInput.Positioned positioned = craftSlots.asPositionedCraftInput();
        CommonHooks.setCraftingPlayer(player);
        try {
            NonNullList<ItemStack> remaining = level.getRecipeManager().getRemainingItemsFor(
                    RecipeType.CRAFTING, positioned.input(), level);
            List<ItemStack> result = new ArrayList<>(remaining.size());
            for (ItemStack stack : remaining) {
                result.add(stack == null ? ItemStack.EMPTY : stack.copy());
            }
            return List.copyOf(result);
        } finally {
            CommonHooks.setCraftingPlayer(null);
        }
    }

    private static CraftingContainer craftingSlots(CraftingMenu menu) {
        return menu.getSlot(GRID_FIRST).container instanceof CraftingContainer container
                ? container : null;
    }

    private static boolean eligible(ServerPlayer player, DiskBackend disk) {
        // 与取出路径一致：没有反应炉时可以给槽位型/背包盘供料，但不能把储存卡的
        // 信息直接还原成物品。
        return disk.hasRealStorage() || DiskAccess.canConvert(player);
    }

    /** 玩家当前真实持有的本地磁盘（卡优先、其余按稳定身份），按 wire 身份去重。 */
    private static List<DiskBackend> localDisks(ServerPlayer player) {
        LinkedHashMap<String, DiskBackend> unique = new LinkedHashMap<>();
        for (DiskBackend backend : PlayerDiskService.cardBackends(player)) {
            unique.putIfAbsent(backend.id().wire(), backend);
        }
        List<DiskBackend> extras = new ArrayList<>(PlayerDiskService.extraBackends(player));
        extras.sort(Comparator.comparing(backend -> backend.id().canonical()));
        for (DiskBackend backend : extras) {
            unique.putIfAbsent(backend.id().wire(), backend);
        }
        return List.copyOf(unique.values());
    }

    /** 单块盘按当前模板能完整合成的批次数；读不出来返回 -1，不得当成 0。 */
    private static long diskMax(DiskBackend disk, Map<ItemKey, Integer> cellsPerKey) {
        if (cellsPerKey.isEmpty()) {
            return 0L;
        }
        long[] available = new long[cellsPerKey.size()];
        long[] required = new long[cellsPerKey.size()];
        int index = 0;
        for (Map.Entry<ItemKey, Integer> entry : cellsPerKey.entrySet()) {
            long count = disk.count(entry.getKey());
            if (count < 0L) {
                return -1L;
            }
            available[index] = count;
            required[index] = entry.getValue();
            index++;
        }
        return WorkbenchBatchMath.maxBatches(available, required);
    }

    /** 所有供料盘按物品合计后的最大批次；读不出的盘不计入。 */
    private static long combinedMax(List<DiskBackend> disks, Map<ItemKey, Integer> cellsPerKey) {
        if (cellsPerKey.isEmpty()) {
            return 0L;
        }
        long[] available = new long[cellsPerKey.size()];
        long[] required = new long[cellsPerKey.size()];
        int index = 0;
        for (Map.Entry<ItemKey, Integer> entry : cellsPerKey.entrySet()) {
            long total = 0L;
            for (DiskBackend disk : disks) {
                long count = disk.count(entry.getKey());
                if (count > 0L) {
                    total = PlayerDisk.saturatingAdd(total, count);
                }
            }
            available[index] = total;
            required[index] = entry.getValue();
            index++;
        }
        return WorkbenchBatchMath.maxBatches(available, required);
    }

    private static List<Candidate> eligibleCandidates(ServerPlayer player,
                                                       Map<ItemKey, Integer> cellsPerKey) {
        List<Candidate> result = new ArrayList<>();
        for (DiskBackend disk : localDisks(player)) {
            if (!eligible(player, disk)) {
                continue;
            }
            long max = diskMax(disk, cellsPerKey);
            if (max < 0L) {
                continue;
            }
            result.add(new Candidate(disk,
                    new WorkbenchDiskChoice.Option(disk.id().wire(), disk.displayName(), max)));
        }
        result.sort(Comparator.comparing(candidate -> candidate.option().drive()));
        return List.copyOf(result);
    }

    private static List<WorkbenchDiskChoice.Option> eligibleOptions(ServerPlayer player,
                                                                    Map<ItemKey, Integer> cellsPerKey) {
        List<WorkbenchDiskChoice.Option> options = new ArrayList<>();
        for (Candidate candidate : eligibleCandidates(player, cellsPerKey)) {
            options.add(candidate.option());
        }
        return WorkbenchDiskChoice.sorted(options);
    }

    // ---------------------------------------------------------------- 物品栏空间

    /** 最多能完整放入多少批「产物 + 容器返还物」；不修改真实物品栏。 */
    private static int fittingBatches(ServerPlayer player, List<ItemStack> perBatch, int wanted) {
        int size = player.getInventory().getContainerSize();
        List<ItemStack> slots = new ArrayList<>(size);
        for (int slot = 0; slot < size; slot++) {
            slots.add(player.getInventory().getItem(slot).copy());
        }
        int fits = 0;
        for (int batch = 0; batch < wanted; batch++) {
            boolean complete = true;
            for (ItemStack stack : perBatch) {
                if (!simulateAdd(slots, stack.copy())) {
                    complete = false;
                    break;
                }
            }
            if (!complete) {
                break;
            }
            fits++;
        }
        return fits;
    }

    /** 目标磁盘为槽位型时，模拟还能完整接收多少批；数量型盘按无限容量处理。 */
    private static int fittingBatchesToDisk(DiskBackend disk, List<ItemStack> perBatch, int wanted) {
        if (disk == null || wanted <= 0) {
            return 0;
        }
        if (!disk.hasItemHandler()) {
            return wanted;
        }
        var handler = disk.itemHandler();
        if (handler == null) {
            return 0;
        }
        List<ItemStack> slots = new ArrayList<>(handler.getSlots());
        List<Integer> limits = new ArrayList<>(handler.getSlots());
        try {
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                slots.add(handler.getStackInSlot(slot).copy());
                limits.add(Math.max(1, handler.getSlotLimit(slot)));
            }
        } catch (RuntimeException | LinkageError failure) {
            return 0;
        }
        int fits = 0;
        for (int batch = 0; batch < wanted; batch++) {
            boolean complete = true;
            for (ItemStack stack : perBatch) {
                if (!simulateHandlerAdd(slots, limits, stack.copy())) {
                    complete = false;
                    break;
                }
            }
            if (!complete) {
                break;
            }
            fits++;
        }
        return fits;
    }

    private static boolean simulateHandlerAdd(List<ItemStack> slots, List<Integer> limits,
                                              ItemStack stack) {
        if (stack.isEmpty()) {
            return true;
        }
        int remaining = stack.getCount();
        int maxStack = Math.max(1, stack.getMaxStackSize());
        for (int index = 0; index < slots.size() && remaining > 0; index++) {
            ItemStack slot = slots.get(index);
            if (slot.isEmpty() || !ItemStack.isSameItemSameComponents(slot, stack)) {
                continue;
            }
            int room = Math.min(maxStack, limits.get(index)) - slot.getCount();
            if (room <= 0) {
                continue;
            }
            int moved = Math.min(room, remaining);
            slot.grow(moved);
            remaining -= moved;
        }
        for (int index = 0; index < slots.size() && remaining > 0; index++) {
            if (!slots.get(index).isEmpty()) {
                continue;
            }
            int moved = Math.min(Math.min(maxStack, limits.get(index)), remaining);
            slots.set(index, stack.copyWithCount(moved));
            remaining -= moved;
        }
        return remaining <= 0;
    }

    /** 单体产物 + 返还物写入目标磁盘；部分接收时尽力回滚。 */
    private static boolean deliverToDisk(ServerPlayer player, DiskBackend disk, ItemStack result,
                                         List<ItemStack> remaining) {
        List<ItemStack> outputs = new ArrayList<>();
        outputs.add(result.copy());
        for (ItemStack stack : remaining) {
            if (stack != null && !stack.isEmpty()) {
                outputs.add(stack.copy());
            }
        }
        List<ItemStack> inserted = new ArrayList<>();
        for (ItemStack stack : outputs) {
            ItemKey key = ItemStacks.keyOf(stack, player.registryAccess());
            if (key == null) {
                rollbackInserted(player, disk, inserted);
                return false;
            }
            long accepted = disk.insert(key, stack.getCount(), stack.getHoverName().getString(), null);
            if (accepted > 0L) {
                inserted.add(stack.copyWithCount((int) Math.min(accepted, Integer.MAX_VALUE)));
            }
            if (accepted < stack.getCount()) {
                boolean rolledBack = rollbackInserted(player, disk, inserted);
                return !rolledBack;
            }
        }
        return true;
    }

    /** 返回 true 表示完全回滚；false 表示已插入但取不回（调用方视为已交付，避免复制）。 */
    private static boolean rollbackInserted(ServerPlayer player, DiskBackend disk,
                                            List<ItemStack> inserted) {
        boolean all = true;
        for (ItemStack stack : inserted) {
            ItemKey key = ItemStacks.keyOf(stack, player.registryAccess());
            if (key == null) {
                all = false;
                continue;
            }
            ItemStack back = disk.extract(key, stack.getCount());
            if (back.isEmpty() || back.getCount() < stack.getCount()) {
                all = false;
            }
        }
        return all;
    }

    private static void savePlan(Plan plan) {
        LinkedHashMap<String, DiskBackend> disks = new LinkedHashMap<>();
        for (DiskBackend disk : plan.supplies()) {
            disks.put(disk.driveId(), disk);
        }
        if (plan.disk() != null) {
            disks.put(plan.disk().driveId(), plan.disk());
        }
        for (DiskBackend disk : disks.values()) {
            disk.save();
        }
    }

    /** 与 {@code Inventory.add} 一致：先并入同物品同组件的已有堆叠，再占用空槽。 */
    private static boolean simulateAdd(List<ItemStack> slots, ItemStack stack) {
        if (stack.isEmpty()) {
            return true;
        }
        int remaining = stack.getCount();
        int maxStack = Math.max(1, stack.getMaxStackSize());
        if (!stack.isDamaged()) {
            for (ItemStack slot : slots) {
                if (remaining <= 0) {
                    return true;
                }
                if (slot.isEmpty() || !ItemStack.isSameItemSameComponents(slot, stack)) {
                    continue;
                }
                int room = Math.min(maxStack, slot.getMaxStackSize()) - slot.getCount();
                if (room <= 0) {
                    continue;
                }
                int moved = Math.min(room, remaining);
                slot.grow(moved);
                remaining -= moved;
            }
        }
        for (int index = 0; index < slots.size(); index++) {
            if (remaining <= 0) {
                return true;
            }
            ItemStack slot = slots.get(index);
            if (!slot.isEmpty()) {
                continue;
            }
            int moved = Math.min(maxStack, remaining);
            slots.set(index, stack.copyWithCount(moved));
            remaining -= moved;
        }
        return remaining <= 0;
    }

    /** 直接写入物品栏；理论上已预检，但仍只按实际接收量处理，剩余物品掉在玩家脚下而不是消失。 */
    private static void give(ServerPlayer player, ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        ItemStack copy = stack.copy();
        if (!player.getInventory().add(copy) && !copy.isEmpty()) {
            player.drop(copy, false);
        }
    }

    /** 取材料失败时把已经取出的物品退回磁盘；退不回去的最后掉给玩家，绝不静默删除。 */
    private static void returnTaken(ServerPlayer player,
                                    Map<DiskBackend, List<ItemStack>> takenByDisk) {
        for (Map.Entry<DiskBackend, List<ItemStack>> entry : takenByDisk.entrySet()) {
            DiskBackend disk = entry.getKey();
            for (ItemStack stack : entry.getValue()) {
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                long accepted;
                try {
                    accepted = disk.reinsert(stack);
                } catch (RuntimeException | LinkageError failure) {
                    accepted = 0L;
                }
                if (accepted < stack.getCount()) {
                    int lost = (int) (stack.getCount() - Math.max(0L, accepted));
                    ItemStack remainder = stack.copyWithCount(lost);
                    if (!remainder.isEmpty()) {
                        player.drop(remainder, false);
                    }
                    LOGGER.warn("Workbench could not return {} x{} to disk {}; dropped at player {}",
                            stack.getItem(), lost, disk.driveId(), player.getUUID());
                }
            }
        }
    }

    // ---------------------------------------------------------------- 会话与回包

    private static CraftingMenu current(ServerPlayer player, int containerId) {
        if (player == null || player.isRemoved() || !player.isAlive() || containerId < 0) {
            return null;
        }
        Integer expected = SESSIONS.get(player.getUUID());
        if (expected == null || expected != containerId) {
            return null;
        }
        AbstractContainerMenu menu = player.containerMenu;
        if (!(menu instanceof CraftingMenu crafting) || menu.containerId != containerId) {
            return null;
        }
        return crafting;
    }

    private static void send(ServerPlayer player, String requestId, int kind, int containerId,
                             boolean ok, String messageKey, String messageArg, Plan plan) {
        send(player, requestId, kind, containerId, ok, messageKey, messageArg, plan,
                plan == null ? 0L : plan.maxBatches(), 0L);
    }

    private static void send(ServerPlayer player, String requestId, int kind, int containerId,
                             boolean ok, String messageKey, String messageArg, Plan plan,
                             long maxBatches, long crafted) {
        if (player == null || player.connection == null) {
            return;
        }
        NetworkManager.sendToPlayer(WorkbenchStatePacket.of(requestId, kind, containerId, ok,
                messageKey, messageArg,
                plan == null ? "" : plan.diskName(),
                plan == null ? "" : plan.diskDrive(),
                plan == null ? "" : WorkbenchDiskChoice.encode(plan.options()),
                maxBatches, crafted), player);
    }
}
