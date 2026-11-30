package cc.sighs.informationera.server;

import cc.sighs.informationera.disk.DiskService;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.item.PathRuleChipData;
import cc.sighs.informationera.item.StorageCardItem;
import cc.sighs.informationera.net.DiskRequestDispatcher;
import cc.sighs.informationera.util.DeviceSlots;
import cc.sighs.informationera.util.DiskAccess;
import cc.sighs.informationera.util.ItemStacks;
import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 自动归类：只处理「新进入玩家物品栏的数量」，并且只从真正变多的主物品栏槽位扣数量。
 *
 * <p>单纯每 10 tick 扫一遍主物品栏会把玩家原本就带着的物品全部吞掉，也无法区分「从快捷栏
 * 挪进主物品栏」这种玩家自己的移动。因此这里维护一份按槽位记录的基线：
 * <ul>
 *   <li>基线建立于启用规则/重新插卡/登录后的第一次扫描，已有物品永远不会被自动入库；</li>
 *   <li>只有整包物品总数出现正增量（拾取、合成、从容器取出）才可能触发；</li>
 *   <li>入库数量再被「主物品栏 9–35 中该物品的实际槽位增量」封顶；拾取落进快捷栏、
 *       物品在快捷栏/主物品栏/护甲/副手之间移动都不会让主物品栏的已有存量被扣掉；</li>
 *   <li>总数里包含玩家自己的 2x2 合成格与鼠标光标上的物品；容器/光标未清空时基线只升不降，
 *       避免把「先挪到合成格/砧台/光标再拿回来」误判成新到货；</li>
 *   <li>总体上等价于「只存新到货，且新到货必须实际落在主物品栏」。</li>
 * </ul>
 *
 * <p>服务端主动往物品栏放东西的请求（取出、换槽）会在处理完后重置基线，避免「取出来又被
 * 自动存回去」的循环。入库失败时磁盘回滚、物品栏不动。
 */
public final class PathRuleAutomation {
    /** 自动扫描间隔，与事件注册处的取模保持一致。 */
    public static final int SWEEP_INTERVAL_TICKS = 10;
    private static final int MAIN_START = 9;
    private static final int MAIN_END = 35;

    /** 每个玩家上一次看到的物品栏快照；只在当前服务端会话内有效。 */
    private static final Map<UUID, Baseline> BASELINES = new HashMap<>();
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 自动归类出错时最多每分钟记一条，避免坏物品每 10 tick 刷屏。 */
    private static final long FAILURE_LOG_INTERVAL_MS = 60_000L;
    private static long lastFailureLogAt;

    private PathRuleAutomation() { }

    private static void logFailure(ServerPlayer player, RuntimeException failure) {
        long now = System.currentTimeMillis();
        if (now - lastFailureLogAt < FAILURE_LOG_INTERVAL_MS) {
            return;
        }
        lastFailureLogAt = now;
        LOGGER.warn("Path rule automation failed for player {}; automation will retry next sweep",
                player == null ? "?" : player.getUUID(), failure);
    }

    public static void sweep(ServerPlayer player) {
        if (player == null || player.isRemoved() || !player.isAlive()) {
            return;
        }
        try {
            runSweep(player);
        } catch (RuntimeException failure) {
            // 自动归类跑在 tick 事件里：单个坏物品/坏数据不能把整条服务端 tick 打断。
            logFailure(player, failure);
        }
    }

    private static void runSweep(ServerPlayer player) {
        UUID playerId = player.getUUID();
        Context context = context(player);
        if (context == null) {
            BASELINES.remove(playerId);
            return;
        }
        Baseline previous = BASELINES.get(playerId);
        if (previous == null) {
            BASELINES.put(playerId, snapshot(player));
            return;
        }
        Scan scan = scan(player, previous.slots());
        Map<ItemKey, Long> arrived = positiveDelta(previous.totals(), scan.totals());
        boolean changed = false;
        if (!arrived.isEmpty()) {
            PathRuleMatcher.prepare(player);
            long capacity = DiskAccess.capacity(player, context.device().card().getCount());
            for (Map.Entry<ItemKey, Long> entry : arrived.entrySet()) {
                ItemKey key = entry.getKey();
                // 只有主物品栏里真的变多的数量才是可入库的来源；快捷栏到货不会被扣。
                long mainIncrease = scan.mainIncrease().getOrDefault(key, 0L);
                long want = Math.min(entry.getValue(), mainIncrease);
                if (want <= 0L) {
                    continue;
                }
                long room = capacity - context.disk().totalQuantity();
                long amount = Math.min(want, room);
                if (amount <= 0L) {
                    continue;
                }
                ItemStack sample = scan.samples().get(key);
                PlayerDisk disk = context.disk();
                // 目录解析/创建也必须落在同一份快照里：目标建到一半失败时连同已建目录一起回滚，
                // 不能留下“规则目录建了但物品没进来”的中间状态。
                PlayerDisk.Snapshot before = disk.snapshot();
                Match match = firstMatch(context.rules(), sample, disk, context.autoCreateFolders());
                if (match == null || match.destination() == null) {
                    // 路由可能已建了部分目录但最终失败：整份回滚，物品留在物品栏。
                    disk.restore(before);
                    continue;
                }
                String destination = match.destination();
                String displayName = sample.getHoverName().getString();
                long[] removed = new long[]{0L};
                try {
                    if (!DiskService.depositAll(disk, destination,
                            List.of(new DiskService.Deposit(key, amount, displayName))).isOk()) {
                        disk.restore(before);
                        continue;
                    }
                    removeArrivals(player, key, amount, previous.slots(), removed);
                    if (removed[0] < amount) {
                        // 同一线程内不应发生；真发生就退回多入账的数量，绝不复制物品。
                        disk.withdraw(key, amount - removed[0]);
                    }
                    changed |= removed[0] > 0L;
                } catch (RuntimeException failure) {
                    // 入账成功但还没扣物品栏时出错：用快照撤销入账（含新建目录），物品栏保持原样。
                    // 已经扣过物品栏就不再回滚磁盘，避免一边丢物品一边丢库存。
                    if (removed[0] == 0L) {
                        disk.restore(before);
                    }
                    logFailure(player, failure);
                }
            }
        }
        // 用处理后的真实状态作为下一轮基线：没入库的增量也算「已见过」，不会之后被补吞。
        // 容器/光标还开着时只升不降：把物品移到合成格、光标、砧台等临时位置再拿回来，
        // 不能因为中途看到“总数变少”就把它当成新到货。关闭菜单后恢复正常基线。
        Baseline fresh = changed ? snapshot(player) : scan.asBaseline();
        Map<ItemKey, Long> nextTotals = settled(player)
                ? fresh.totals() : highWater(previous.totals(), fresh.totals());
        BASELINES.put(playerId, new Baseline(fresh.slots(), nextTotals));
        if (changed) {
            context.store().markPlayerDirty(playerId);
            player.containerMenu.broadcastChanges();
            DiskRequestDispatcher.pushState(player);
        }
    }

    /** 当前没有打开容器、也没有光标堆叠时，物品栏的减少才被视为真实减少。 */
    private static boolean settled(ServerPlayer player) {
        return player.containerMenu == player.inventoryMenu
                && player.containerMenu.getCarried().isEmpty();
    }

    /** 键级高水位：容器/光标打开期间，减少不写回基线，避免临时取出再放回被当成到货。 */
    static Map<ItemKey, Long> highWater(Map<ItemKey, Long> previous, Map<ItemKey, Long> current) {
        Map<ItemKey, Long> merged = new LinkedHashMap<>();
        if (previous != null) {
            merged.putAll(previous);
        }
        if (current != null) {
            for (Map.Entry<ItemKey, Long> entry : current.entrySet()) {
                merged.merge(entry.getKey(), entry.getValue(), Math::max);
            }
        }
        return merged;
    }

    /**
     * 服务端主动往玩家物品栏放东西之后调用（取出、换槽等）：把当前物品栏当作新的基线，
     * 避免玩家刚取出来的物品在下一轮被自动存回去。
     */
    public static void resync(ServerPlayer player) {
        if (player == null) {
            return;
        }
        if (context(player) == null) {
            BASELINES.remove(player.getUUID());
            return;
        }
        BASELINES.put(player.getUUID(), snapshot(player));
    }

    /** 玩家退出时丢掉基线，重新登录后不会把离线期间的变化当成「新到货」。 */
    public static void forget(ServerPlayer player) {
        if (player != null) {
            BASELINES.remove(player.getUUID());
        }
    }

    /** 服务端停止前清空，避免跨存档残留。 */
    public static void clear() {
        BASELINES.clear();
    }

    /** 当前总数相对上一份基线的正增量；减少或不变的数量不算到货。 */
    static Map<ItemKey, Long> positiveDelta(Map<ItemKey, Long> previous, Map<ItemKey, Long> current) {
        Map<ItemKey, Long> delta = new LinkedHashMap<>();
        if (current == null || previous == null) {
            return delta;
        }
        for (Map.Entry<ItemKey, Long> entry : current.entrySet()) {
            long before = previous.getOrDefault(entry.getKey(), 0L);
            if (entry.getValue() > before) {
                delta.put(entry.getKey(), entry.getValue() - before);
            }
        }
        return delta;
    }

    /**
     * 一个主物品栏槽位相对基线的增量：同一种物品取数量差，换了物品则整格都算新增。
     * 该函数是「只存新到货」的核心，单独暴露以便测试。
     */
    static long increase(ItemKey previousKey, int previousCount, ItemKey currentKey, int currentCount) {
        if (currentKey == null || currentCount <= 0) {
            return 0L;
        }
        if (previousKey == null) {
            return currentCount;
        }
        if (!previousKey.equals(currentKey)) {
            return currentCount;
        }
        return Math.max(0, currentCount - previousCount);
    }

    /**
     * 首条能安全落点的启用规则。
     *
     * <p>普通规则要求模板命中；特殊规则没有可编辑条件，按动态分类路由（没有分类值就落到
     * 默认目标）；根兜底永远最后，目标失效时回落到磁盘根。自动建目录关闭时，任何不存在的
     * 目录都让该规则失败并停止继续匹配，物品留在玩家物品栏——不会退化成“交给下一条/兜底规则”。
     */
    private static Match firstMatch(List<PathRule> rules, ItemStack sample, PlayerDisk disk,
                                    boolean autoCreateFolders) {
        if (sample == null || sample.isEmpty()) {
            return Match.none();
        }
        PathRuleRouter.ItemFacts facts = null;
        for (PathRule rule : rules) {
            if (!rule.enabled()) {
                continue;
            }
            if (rule.isRoot()) {
                String destination = PathRuleRouter.resolveBase(rule, disk, autoCreateFolders);
                return new Match(destination == null
                        ? cc.sighs.informationera.disk.DiskFolder.ROOT_ID : destination, false);
            }
            if (rule.isSpecial()) {
                if (facts == null) {
                    facts = PathRuleRouter.factsOf(sample);
                }
                String destination = PathRuleRouter.route(rule, facts, disk, autoCreateFolders);
                return destination == null ? Match.blockedMatch() : new Match(destination, false);
            }
            if (!PathRuleMatcher.matches(rule.template(), sample)) {
                continue;
            }
            String destination = PathRuleRouter.route(rule, null, disk, autoCreateFolders);
            return destination == null ? Match.blockedMatch() : new Match(destination, false);
        }
        return Match.none();
    }

    private record Match(String destination, boolean blocked) {
        private static Match none() { return new Match(null, false); }
        private static Match blockedMatch() { return new Match(null, true); }
    }

    private static Context context(ServerPlayer player) {
        UUID playerId = player.getUUID();
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        PathRuleStore ruleStore = PathRuleStore.get(player.getServer());
        if (store == null || ruleStore == null || !DiskAccess.canConvert(player)) {
            return null;
        }
        DeviceSlots device = store.deviceOf(playerId);
        if (device.card().isEmpty() || !PathRuleChipData.isChip(device.pathRuleChip())) {
            return null;
        }
        boolean identityCreated = !PathRuleChipData.hasUuid(device.pathRuleChip());
        UUID chipId = PathRuleChipData.ensureUuid(device.pathRuleChip());
        if (chipId == null) {
            return null;
        }
        if (identityCreated) {
            store.markPlayerDirty(playerId);
        }
        ruleStore.migrateLegacy(chipId, playerId);
        if (!ruleStore.automatic(chipId)) {
            return null;
        }
        PlayerDisk disk = resolveDisk(store, playerId, device);
        if (disk == null) {
            return null;
        }
        ruleStore.fillPaths(chipId, disk);
        List<PathRule> rules = ruleStore.rules(chipId);
        if (rules.isEmpty()) {
            return null;
        }
        return new Context(store, device, chipId, rules, ruleStore.autoCreateFolders(chipId), disk);
    }

    /** 与请求分发共用同一套卡的绑定逻辑；绑定发生时才标脏。 */
    private static PlayerDisk resolveDisk(PlayerDiskStore store, UUID playerId, DeviceSlots device) {
        boolean unbound = StorageCardItem.diskId(device.card()) == null;
        UUID cardId = StorageCardItem.ensureDiskId(device.card());
        if (unbound) {
            store.markPlayerDirty(playerId);
        }
        store.adoptLegacyDisk(playerId, cardId);
        return store.diskOfCard(cardId, StorageCardItem.defaultDiskName(cardId));
    }

    private static Baseline snapshot(ServerPlayer player) {
        Scan scan = scan(player, Map.of());
        return scan.asBaseline();
    }

    /**
     * 记录每个槽位的物品与数量，同时按「与上一份基线的差额」算出主物品栏里真正的增量。
     */
    private static Scan scan(ServerPlayer player, Map<Integer, SlotState> previousSlots) {
        Inventory inventory = player.getInventory();
        Map<Integer, SlotState> slots = new HashMap<>();
        Map<ItemKey, Long> totals = new LinkedHashMap<>();
        Map<ItemKey, Long> mainIncrease = new LinkedHashMap<>();
        Map<ItemKey, ItemStack> samples = new LinkedHashMap<>();
        for (int index = 0; index < inventory.getContainerSize(); index++) {
            ItemStack stack = inventory.getItem(index);
            if (stack.isEmpty()) {
                continue;
            }
            ItemKey key = ItemStacks.keyOf(stack, player.registryAccess());
            if (key == null) {
                continue;
            }
            int count = stack.getCount();
            slots.put(index, new SlotState(key, count));
            totals.merge(key, (long) count, Long::sum);
            if (index >= MAIN_START && index <= MAIN_END) {
                SlotState before = previousSlots.get(index);
                long increase = increase(before == null ? null : before.key(),
                        before == null ? 0 : before.count(), key, count);
                if (increase > 0L) {
                    mainIncrease.merge(key, increase, Long::sum);
                    samples.putIfAbsent(key, stack);
                }
            }
        }
        // 玩家自己的 2x2 合成格与鼠标光标上的物品仍然属于「玩家拿着的东西」：
        // 移进去再拿回来不应被当成新到货。它们只计入总数，不计入主物品栏增量。
        for (int slot = 1; slot <= 4; slot++) {
            addToTotals(totals, player.inventoryMenu.getSlot(slot).getItem(), player);
        }
        addToTotals(totals, player.containerMenu.getCarried(), player);
        return new Scan(slots, totals, mainIncrease, samples);
    }

    private static void addToTotals(Map<ItemKey, Long> totals, ItemStack stack, ServerPlayer player) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        ItemKey key = ItemStacks.keyOf(stack, player.registryAccess());
        if (key != null) {
            totals.merge(key, (long) stack.getCount(), Long::sum);
        }
    }

    /**
     * 只从「相对上一份基线确实变多」的主物品栏槽位扣数量。
     *
     * <p>因此快捷栏到货、物品栏内部移动都不会消耗玩家已有的主物品栏存量。
     */
    private static void removeArrivals(ServerPlayer player, ItemKey key, long amount,
                                       Map<Integer, SlotState> previousSlots, long[] removedOut) {
        Inventory inventory = player.getInventory();
        // 先只读地算好每格扣多少：keyOf 可能因为坏组件抛异常，必须在任何 shrink 之前完成。
        List<int[]> removals = new ArrayList<>();
        long remaining = amount;
        for (int index = MAIN_START; index <= MAIN_END && remaining > 0L; index++) {
            ItemStack stack = inventory.getItem(index);
            if (stack.isEmpty() || !key.equals(ItemStacks.keyOf(stack, player.registryAccess()))) {
                continue;
            }
            SlotState before = previousSlots.get(index);
            long increase = increase(before == null ? null : before.key(),
                    before == null ? 0 : before.count(), key, stack.getCount());
            if (increase <= 0L) {
                continue;
            }
            int take = (int) Math.min(remaining, Math.min(increase, stack.getCount()));
            if (take <= 0) {
                continue;
            }
            removals.add(new int[]{index, take});
            remaining -= take;
        }
        for (int[] removal : removals) {
            ItemStack stack = inventory.getItem(removal[0]);
            stack.shrink(removal[1]);
            removedOut[0] += removal[1];
            if (stack.isEmpty()) {
                inventory.setItem(removal[0], ItemStack.EMPTY);
            }
        }
        inventory.setChanged();
    }

    private record SlotState(ItemKey key, int count) { }

    private record Baseline(Map<Integer, SlotState> slots, Map<ItemKey, Long> totals) { }

    private record Scan(Map<Integer, SlotState> slots, Map<ItemKey, Long> totals,
                        Map<ItemKey, Long> mainIncrease, Map<ItemKey, ItemStack> samples) {
        private Baseline asBaseline() {
            return new Baseline(slots, totals);
        }
    }

    private record Context(PlayerDiskStore store, DeviceSlots device, UUID chipId,
                           List<PathRule> rules, boolean autoCreateFolders, PlayerDisk disk) { }
}
