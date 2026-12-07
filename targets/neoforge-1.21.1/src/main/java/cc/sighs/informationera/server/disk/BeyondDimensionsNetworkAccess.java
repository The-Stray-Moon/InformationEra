package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Beyond Dimensions 0.7.30 的最小隔离适配器。
 *
 * <p>识别只使用注册 id，因此未安装 Beyond Dimensions 时不会加载它的任何类型。只有实际
 * 读取网络时才进入 {@link RuntimeAccess}：通过锚点方块自己的 {@code NetedBlockEntity}
 * 取得持久化的维度网络 id，再用 {@code DimensionsNet.getUnifiedStorage()} 的原生长数量
 * API 读写物品资源。没有槽位伪装、没有第二份库存、没有反射。
 *
 * <p>可用的锚点是 {@code beyonddimensions:net_interface}（网络接口）和
 * {@code beyonddimensions:net_terminal_block}（网络终端）。它们都把网络 id 持久化在
 * 方块实体里。{@code beyonddimensions:net_control}（网络控制器）只是打开玩家主网络的
 * GUI，没有方块实体和网络绑定，不能提供稳定身份，因此不当作锚点。
 *
 * <p>每次调用都会重新检查：锚点仍是已加载的受支持方块、方块实体仍绑定有效且未删除的
 * 维度网络、查看者仍是该网络的成员（与模组终端菜单的 {@code stillValid} 一致）。维度
 * 网络存储没有供电要求；FE 只是网络里的一种资源。网络不存在、已删除、失权或类型链接
 * 失败一律返回 null / -1 / 0，绝不把未知网络当成空库存。
 *
 * <p>便携终端 {@code beyonddimensions:net_terminal_item} 走另一套原生语义：绑定在物品
 * 自己的 {@code beyonddimensions:net_id} 组件里，0.7.30 打开已绑定终端时不重新校验成员，
 * 也没有能量、距离或同维度限制。因此终端访问只要求网络 id 有效且网络未删除，不套用
 * 发生器的成员检查；终端被卸下或网络被删除时仍失败关闭。
 */
final class BeyondDimensionsNetworkAccess {

    static final String MOD_ID = "beyonddimensions";

    /** 0.7.30 中真正持久化网络 id 的网络访问方块；net_control 没有方块实体，故不在此列。 */
    private static final Set<ResourceLocation> ANCHOR_IDS = Set.of(
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "net_interface"),
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "net_terminal_block"));

    private static final ResourceLocation TERMINAL_ITEM =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "net_terminal_item");

    private BeyondDimensionsNetworkAccess() {
    }

    static boolean available() {
        try {
            return ModList.get() != null && ModList.get().isLoaded(MOD_ID);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** 只按注册 id 识别锚点，不加载 Beyond Dimensions 类型。 */
    static boolean isAnchorBlock(BlockState state) {
        if (state == null || state.isAir()) {
            return false;
        }
        try {
            return isAnchorId(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    static boolean isAnchorId(ResourceLocation id) {
        return id != null && ANCHOR_IDS.contains(id);
    }

    /** 只按注册 id 识别便携终端，不加载 Beyond Dimensions 类型。 */
    static boolean isTerminalItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            return TERMINAL_ITEM.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** 终端自身持久化的网络 id；未绑定、类型不可用或读取失败返回 -1。 */
    static int terminalNetId(ItemStack stack) {
        if (!available() || !isTerminalItem(stack)) {
            return -1;
        }
        try {
            return RuntimeAccess.terminalNetId(stack);
        } catch (RuntimeException | LinkageError failure) {
            return -1;
        }
    }

    /** 终端网络稳定身份；网络不存在/已删除时返回 null。 */
    static Set<String> terminalIdentities(ItemStack stack) {
        if (!available() || !isTerminalItem(stack)) {
            return null;
        }
        try {
            return RuntimeAccess.terminalIdentities(stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 终端网络真实库存快照；网络不存在/已删除时返回 null。 */
    static List<RefinedStorageNetworkAccess.Entry> terminalSnapshot(ItemStack stack) {
        if (!available() || !isTerminalItem(stack)) {
            return null;
        }
        try {
            return RuntimeAccess.terminalSnapshot(stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 终端网络原生长数量；不可用返回 -1。 */
    static long terminalCount(ItemStack terminal, ItemStack probe) {
        if (!available() || !isTerminalItem(terminal)
                || probe == null || probe.isEmpty()) {
            return -1L;
        }
        try {
            return RuntimeAccess.terminalCount(terminal, probe);
        } catch (RuntimeException | LinkageError failure) {
            return -1L;
        }
    }

    /** 终端真实存入；先模拟再执行，返回实际接收量。 */
    static long terminalInsert(ItemStack terminal, ItemStack probe, long amount) {
        if (!available() || !isTerminalItem(terminal)
                || probe == null || probe.isEmpty() || amount <= 0L) {
            return 0L;
        }
        try {
            return RuntimeAccess.terminalInsert(terminal, probe, amount);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    /** 终端真实取出；先模拟再执行，返回实际交出量。 */
    static long terminalExtract(ItemStack terminal, ItemStack probe, long amount) {
        if (!available() || !isTerminalItem(terminal)
                || probe == null || probe.isEmpty() || amount <= 0L) {
            return 0L;
        }
        try {
            return RuntimeAccess.terminalExtract(terminal, probe, amount, false);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    static long terminalSimulateExtraction(ItemStack terminal, ItemStack probe, long amount) {
        if (!available() || !isTerminalItem(terminal)
                || probe == null || probe.isEmpty() || amount <= 0L) {
            return 0L;
        }
        try {
            return RuntimeAccess.terminalExtract(terminal, probe, amount, true);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    /** 维度网络 id 是模组自己的持久网络标识；负数表示未绑定。 */
    static String networkToken(int netId) {
        return netId < 0 ? null : "beyonddimensions_net:" + netId;
    }

    /** 两个已解析的网络 id 是否相同；任一无效都失败关闭。 */
    static boolean sameNetworkIds(int first, int second) {
        return first >= 0 && first == second;
    }

    /** 稳定网络身份；无法证明时返回 null。 */
    static Set<String> identities(ServerLevel level, BlockPos pos) {
        if (!available() || level == null || pos == null) {
            return null;
        }
        try {
            return RuntimeAccess.identities(level, pos);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 查看者是否为该网络成员且网络仍在线；不检查方块距离。 */
    static boolean usable(ServerLevel level, BlockPos pos, ServerPlayer player) {
        if (!available() || level == null || pos == null || player == null) {
            return false;
        }
        try {
            return RuntimeAccess.usable(level, pos, player);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** 网络是否已组建且未被删除；不检查玩家权限，供服务端启动校验收货。 */
    static boolean networkOnline(ServerLevel level, BlockPos pos) {
        if (!available() || level == null || pos == null) {
            return false;
        }
        try {
            return RuntimeAccess.networkOnline(level, pos);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** 两个锚点当前是否绑定同一个维度网络；无法解析时失败关闭。 */
    static boolean sameNetwork(ServerLevel level, BlockPos first, BlockPos second) {
        if (!available() || level == null || first == null || second == null) {
            return false;
        }
        try {
            return RuntimeAccess.sameNetwork(level, first, second);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** 只读取网络里实际储存的物品资源；不可用时返回 null。 */
    static List<RefinedStorageNetworkAccess.Entry> snapshot(ServerLevel level, BlockPos pos,
                                                            ServerPlayer player) {
        if (!available() || level == null || pos == null || player == null) {
            return null;
        }
        try {
            return RuntimeAccess.snapshot(level, pos, player);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 原生长数量读取；不可用返回 -1。 */
    static long count(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack) {
        if (!available() || level == null || pos == null || player == null
                || stack == null || stack.isEmpty()) {
            return -1L;
        }
        try {
            return RuntimeAccess.count(level, pos, player, stack);
        } catch (RuntimeException | LinkageError failure) {
            return -1L;
        }
    }

    /** 真实存入；先模拟再执行，返回网络实际接收的数量。 */
    static long insert(ServerLevel level, BlockPos pos, ServerPlayer player,
                       ItemStack stack, long amount) {
        if (!available() || level == null || pos == null || player == null
                || stack == null || stack.isEmpty() || amount <= 0L) {
            return 0L;
        }
        try {
            return RuntimeAccess.insert(level, pos, player, stack, amount);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    /** 真实取出；先模拟再执行，返回网络实际交出的数量。 */
    static long extract(ServerLevel level, BlockPos pos, ServerPlayer player,
                        ItemStack stack, long amount) {
        if (!available() || level == null || pos == null || player == null
                || stack == null || stack.isEmpty() || amount <= 0L) {
            return 0L;
        }
        try {
            return RuntimeAccess.extract(level, pos, player, stack, amount, false);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    static long simulateExtraction(ServerLevel level, BlockPos pos, ServerPlayer player,
                                   ItemStack stack, long amount) {
        if (!available() || level == null || pos == null || player == null
                || stack == null || stack.isEmpty() || amount <= 0L) {
            return 0L;
        }
        try {
            return RuntimeAccess.extract(level, pos, player, stack, amount, true);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    /** 只在 Beyond Dimensions 已加载后解析；未安装时不会加载它的类型。 */
    private static final class RuntimeAccess {

        private RuntimeAccess() {
        }

        private record Session(com.wintercogs.beyonddimensions.api.dimensionnet.DimensionsNet net,
                               com.wintercogs.beyonddimensions.api.dimensionnet.UnifiedStorage storage,
                               int netId) {
        }

        static Set<String> identities(ServerLevel level, BlockPos pos) {
            Session session = open(level, pos);
            if (session == null) {
                return null;
            }
            String token = networkToken(session.netId());
            return token == null ? null : Set.of(token);
        }

        static boolean usable(ServerLevel level, BlockPos pos, ServerPlayer player) {
            return browse(level, pos, player) != null;
        }

        static boolean networkOnline(ServerLevel level, BlockPos pos) {
            return open(level, pos) != null;
        }

        static boolean sameNetwork(ServerLevel level, BlockPos first, BlockPos second) {
            Session a = open(level, first);
            Session b = open(level, second);
            return a != null && b != null && sameNetworkIds(a.netId(), b.netId());
        }

        static List<RefinedStorageNetworkAccess.Entry> snapshot(ServerLevel level, BlockPos pos,
                                                                ServerPlayer player) {
            return snapshot(browse(level, pos, player));
        }

        static long count(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack probe) {
            return count(browse(level, pos, player), probe);
        }

        static long insert(ServerLevel level, BlockPos pos, ServerPlayer player,
                           ItemStack probe, long amount) {
            return insert(browse(level, pos, player), probe, amount);
        }

        static long extract(ServerLevel level, BlockPos pos, ServerPlayer player,
                            ItemStack probe, long amount, boolean simulateOnly) {
            return extract(browse(level, pos, player), probe, amount, simulateOnly);
        }

        static int terminalNetId(ItemStack stack) {
            Session session = terminalSession(stack);
            return session == null ? -1 : session.netId();
        }

        static Set<String> terminalIdentities(ItemStack stack) {
            Session session = terminalSession(stack);
            if (session == null) {
                return null;
            }
            String token = networkToken(session.netId());
            return token == null ? null : Set.of(token);
        }

        static List<RefinedStorageNetworkAccess.Entry> terminalSnapshot(ItemStack stack) {
            return snapshot(terminalSession(stack));
        }

        static long terminalCount(ItemStack terminal, ItemStack probe) {
            return count(terminalSession(terminal), probe);
        }

        static long terminalInsert(ItemStack terminal, ItemStack probe, long amount) {
            return insert(terminalSession(terminal), probe, amount);
        }

        static long terminalExtract(ItemStack terminal, ItemStack probe, long amount,
                                    boolean simulateOnly) {
            return extract(terminalSession(terminal), probe, amount, simulateOnly);
        }

        private static List<RefinedStorageNetworkAccess.Entry> snapshot(Session session) {
            if (session == null) {
                return null;
            }
            List<com.wintercogs.beyonddimensions.api.storage.key.KeyAmount> all =
                    session.storage().getStorage();
            if (all == null) {
                return null;
            }
            List<RefinedStorageNetworkAccess.Entry> result = new ArrayList<>();
            for (var amount : all) {
                if (amount == null || amount.amount() <= 0L
                        || !(amount.key()
                        instanceof com.wintercogs.beyonddimensions.api.storage.key.impl.ItemStackKey key)) {
                    continue;
                }
                // ItemStackKey 只保存物品与组件补丁；数量来自网络原生长数量，不伪造槽位。
                ItemStack stack = key.copyStackWithCount(1);
                if (!stack.isEmpty()) {
                    result.add(new RefinedStorageNetworkAccess.Entry(stack, amount.amount()));
                }
            }
            return List.copyOf(result);
        }

        private static long count(Session session, ItemStack probe) {
            if (session == null) {
                return -1L;
            }
            var key = new com.wintercogs.beyonddimensions.api.storage.key.impl.ItemStackKey(probe);
            return session.storage().getStackByKey(key).amount();
        }

        private static long insert(Session session, ItemStack probe, long amount) {
            if (session == null) {
                return 0L;
            }
            var key = new com.wintercogs.beyonddimensions.api.storage.key.impl.ItemStackKey(probe);
            long simulatedRemainder = session.storage().insert(key, amount, true).amount();
            long accepted = amount - clamp(simulatedRemainder, amount);
            if (accepted <= 0L) {
                return 0L;
            }
            long executedRemainder = session.storage().insert(key, accepted, false).amount();
            return accepted - clamp(executedRemainder, accepted);
        }

        private static long extract(Session session, ItemStack probe, long amount,
                                    boolean simulateOnly) {
            if (session == null) {
                return 0L;
            }
            var key = new com.wintercogs.beyonddimensions.api.storage.key.impl.ItemStackKey(probe);
            var simulated = session.storage().extract(key, amount, true, false);
            long allowed = clamp(simulated.amount(), amount);
            if (allowed <= 0L) {
                return 0L;
            }
            if (simulateOnly) {
                return allowed;
            }
            // 规则/前置处理器可能改变实际资源；执行阶段沿用模拟得到的键。
            return clamp(session.storage().extract(simulated.key(), allowed, false, false).amount(),
                    allowed);
        }

        private static Session terminalSession(ItemStack stack) {
            if (stack == null || stack.isEmpty() || !isTerminalItem(stack)) {
                return null;
            }
            int netId = stack.getOrDefault(
                    com.wintercogs.beyonddimensions.common.init.BDDataComponents.NET_ID_DATA, -1);
            if (netId < 0) {
                return null;
            }
            var net = com.wintercogs.beyonddimensions.api.dimensionnet.DimensionsNet
                    .getNetFromId(netId);
            if (net == null || net.deleted || net.getId() != netId) {
                return null;
            }
            var storage = net.getUnifiedStorage();
            return storage == null ? null : new Session(net, storage, netId);
        }

        private static Session browse(ServerLevel level, BlockPos pos, ServerPlayer player) {
            Session session = open(level, pos);
            if (session == null || player == null) {
                return null;
            }
            // 与模组终端菜单 stillValid 一致：网络成员（含所有者/管理员）才能访问。
            return session.net().isOwner(player)
                    || session.net().getPlayers().contains(player.getUUID()) ? session : null;
        }

        private static Session open(ServerLevel level, BlockPos pos) {
            if (level == null || pos == null || !level.isLoaded(pos)
                    || !isAnchorBlock(level.getBlockState(pos))) {
                return null;
            }
            BlockEntity blockEntity = level.getBlockEntity(pos);
            if (!(blockEntity
                    instanceof com.wintercogs.beyonddimensions.common.block.entity.NetedBlockEntity neted)) {
                return null;
            }
            int netId = neted.getNetId();
            if (netId < 0) {
                return null;
            }
            var net = neted.getNet();
            if (net == null || net.deleted || net.getId() != netId) {
                return null;
            }
            var storage = net.getUnifiedStorage();
            return storage == null ? null : new Session(net, storage, netId);
        }

        private static long clamp(long value, long max) {
            return Math.min(max, Math.max(0L, value));
        }
    }
}
