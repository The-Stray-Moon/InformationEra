package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Refined Storage 2.0.9 的最小隔离适配器。
 *
 * <p>识别只使用注册 id，因此未安装 Refined Storage 时不会加载它的任何类型。只有实际需要
 * 读取网络时才进入 {@link RuntimeAccess}：使用 RS 自己的 NetworkNodeContainerProvider
 * 能力取得控制器所在网络，并通过 {@code StorageNetworkComponent} 的原生长数量 API
 * 读写物品资源。没有槽位伪装、没有第二份库存、没有反射。
 *
 * <p>每次能力调用都会重新检查：锚点仍是已加载的 RS 控制器、网络已组成、网络有运行能量、
 * 以及查看者在该网络上拥有对应的 RS 权限（浏览 OPEN、取出 EXTRACT、存入 INSERT）。
 * 网络不存在、断电、失权或类型链接失败一律返回 null / -1 / 0，绝不把未知网络当成空库存。
 */
public final class RefinedStorageNetworkAccess {

    public static final String MOD_ID = "refinedstorage";

    /** 实际注册的普通/染色/创造控制器 id；来自 RS 2.0.9 的 BlockColorMap。 */
    private static final Set<ResourceLocation> CONTROLLER_IDS = controllerIds();

    /** 只有这两种无线网格带持久网络链接组件；普通终端/其他物品不能被当成盘。 */
    private static final Set<ResourceLocation> WIRELESS_GRID_IDS = Set.of(
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "wireless_grid"),
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "creative_wireless_grid"));

    private RefinedStorageNetworkAccess() {
    }

    /**
     * 网络里的一份物品资源。数量是 RS 的原生长数量；物品栈只用于身份、图标和显示名，
     * 数量固定为 1，不伪造槽位。
     */
    public record Entry(ItemStack stack, long amount) {
        public Entry {
            stack = stack == null ? ItemStack.EMPTY : stack.copyWithCount(1);
        }
    }

    public static boolean available() {
        try {
            return ModList.get() != null && ModList.get().isLoaded(MOD_ID);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /**
     * 是否是被支持的 Refined Storage 控制器。
     *
     * <p>2.0.9 为每种染料注册 {@code <color>_controller}，默认浅蓝色使用
     * {@code controller}；创造控制器同理还有 {@code <color>_creative_controller} 与
     * {@code creative_controller}。全部按注册 id 判断，不依赖方块实体类型。
     */
    public static boolean isControllerBlock(BlockState state) {
        if (state == null || state.isAir()) {
            return false;
        }
        for (ResourceLocation id : CONTROLLER_IDS) {
            var block = BuiltInRegistries.BLOCK.get(id);
            if (block != null && state.is(block)) {
                return true;
            }
        }
        return false;
    }

    /** 只按注册 id 识别 RS 无线网格，不加载 RS 类型。 */
    public static boolean isWirelessGridItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id != null && WIRELESS_GRID_IDS.contains(id);
    }

    /** 物品自身的持久网络链接组件；未绑定返回 null。 */
    public static GlobalPos terminalLink(ItemStack stack) {
        if (!available() || !isWirelessGridItem(stack)) {
            return null;
        }
        try {
            return RuntimeAccess.terminalLink(stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 终端网络可读时的稳定身份；不可用返回 null，调用方不得当成空集合。 */
    public static Set<String> terminalIdentities(ServerPlayer player, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty() || !available()) {
            return null;
        }
        try {
            return RuntimeAccess.terminalIdentities(player, stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    public static List<Entry> terminalSnapshot(ServerPlayer player, ItemStack stack) {
        if (player == null || stack == null || stack.isEmpty() || !available()) {
            return null;
        }
        try {
            return RuntimeAccess.terminalSnapshot(player, stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    public static long terminalCount(ServerPlayer player, ItemStack stack, ItemStack probe) {
        if (player == null || !available()) {
            return -1L;
        }
        try {
            return RuntimeAccess.terminalCount(player, stack, probe);
        } catch (RuntimeException | LinkageError failure) {
            return -1L;
        }
    }

    public static long terminalInsert(ServerPlayer player, ItemStack stack,
                                      ItemStack probe, long amount) {
        if (player == null || !available()) {
            return 0L;
        }
        try {
            return RuntimeAccess.terminalInsert(player, stack, probe, amount);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    public static long terminalExtract(ServerPlayer player, ItemStack stack,
                                       ItemStack probe, long amount, boolean simulate) {
        if (player == null || !available()) {
            return 0L;
        }
        try {
            return RuntimeAccess.terminalExtract(player, stack, probe, amount, simulate);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    /** 控制器网络的稳定身份；不可用返回 null。 */
    public static Set<String> identities(ServerLevel level, BlockPos controllerPos) {
        if (!available()) {
            return null;
        }
        try {
            return RuntimeAccess.identities(level, controllerPos);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }
    public static boolean usable(ServerLevel level, BlockPos controllerPos, ServerPlayer player) {
        if (player == null || !available()) {
            return false;
        }
        try {
            return RuntimeAccess.usable(level, controllerPos, player);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /**
     * 网络是否已组建且有运行能量；不检查玩家权限。
     *
     * <p>只用于服务端启动时恢复发生器区块票据；真正的库存访问仍然走
     * {@link #usable(ServerLevel, BlockPos, ServerPlayer)} 与带权限的读写路径。
     */
    public static boolean powered(ServerLevel level, BlockPos controllerPos) {
        if (!available()) {
            return false;
        }
        try {
            return RuntimeAccess.powered(level, controllerPos);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /**
     * 只读取网络里实际储存的物品资源；流体、合成图样等非物品资源不会出现。
     *
     * @return null 表示网络不可用、失权或读取失败；调用方不得当成空库存
     */
    public static List<Entry> snapshot(ServerLevel level, BlockPos controllerPos, ServerPlayer player) {
        if (player == null || !available()) {
            return null;
        }
        try {
            return RuntimeAccess.snapshot(level, controllerPos, player);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** RS 原生数量读取；失败返回 -1，调用方不得当成 0。 */
    public static long count(ServerLevel level, BlockPos controllerPos, ServerPlayer player,
                             ItemStack probe) {
        if (player == null || probe == null || probe.isEmpty() || !available()) {
            return -1L;
        }
        try {
            return RuntimeAccess.count(level, controllerPos, player, probe);
        } catch (RuntimeException | LinkageError failure) {
            return -1L;
        }
    }

    /** 真实存入；返回 RS 实际接收的长数量。失败返回 0。 */
    public static long insert(ServerLevel level, BlockPos controllerPos, ServerPlayer player,
                              ItemStack probe, long amount) {
        if (player == null || probe == null || probe.isEmpty() || amount <= 0L || !available()) {
            return 0L;
        }
        try {
            return RuntimeAccess.insert(level, controllerPos, player, probe, amount);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    /** 真实取出；返回 RS 实际给出的长数量。失败返回 0。 */
    public static long extract(ServerLevel level, BlockPos controllerPos, ServerPlayer player,
                               ItemStack probe, long amount) {
        if (player == null || probe == null || probe.isEmpty() || amount <= 0L || !available()) {
            return 0L;
        }
        try {
            return RuntimeAccess.extract(level, controllerPos, player, probe, amount);
        } catch (RuntimeException | LinkageError failure) {
            return 0L;
        }
    }

    static long simulateExtraction(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack stack, long amount) {
        if (player == null || !available()) return 0;
        try {
            return RuntimeAccess.extract(level, pos, player, stack, amount, true);
        } catch (RuntimeException | LinkageError failure) {
            return 0;
        }
    }

    /** 两个控制器当前是否属于同一个已组成的 RS 网络。 */
    public static boolean sameNetwork(ServerLevel level, BlockPos first, BlockPos second) {
        if (level == null || first == null || second == null || !available()) {
            return false;
        }
        try {
            return RuntimeAccess.sameNetwork(level, first, second);
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    private static Set<ResourceLocation> controllerIds() {
        LinkedHashSet<ResourceLocation> ids = new LinkedHashSet<>();
        ids.add(ResourceLocation.fromNamespaceAndPath(MOD_ID, "controller"));
        ids.add(ResourceLocation.fromNamespaceAndPath(MOD_ID, "creative_controller"));
        for (DyeColor color : DyeColor.values()) {
            String prefix = color.getName() + "_";
            ids.add(ResourceLocation.fromNamespaceAndPath(MOD_ID, prefix + "controller"));
            ids.add(ResourceLocation.fromNamespaceAndPath(MOD_ID, prefix + "creative_controller"));
        }
        return Set.copyOf(ids);
    }

    /** 只在 Refined Storage 已加载后解析；未安装时不会加载它的类型。 */
    private static final class RuntimeAccess {

        private RuntimeAccess() {
        }

        private record Session(Object network, ServerLevel level) {
        }

        static boolean usable(ServerLevel level, BlockPos pos, ServerPlayer player) {
            Session session = browse(level, pos, player);
            return session != null;
        }

        static List<Entry> snapshot(ServerLevel level, BlockPos pos, ServerPlayer player) {
            Session session = browse(level, pos, player);
            if (session == null) {
                return null;
            }
            var storage = storage(session);
            if (storage == null) {
                return null;
            }
            Collection<com.refinedmods.refinedstorage.api.resource.ResourceAmount> all = storage.getAll();
            if (all == null) {
                return null;
            }
            List<Entry> result = new ArrayList<>();
            for (com.refinedmods.refinedstorage.api.resource.ResourceAmount amount : all) {
                if (amount == null || amount.amount() <= 0L
                        || !(amount.resource()
                        instanceof com.refinedmods.refinedstorage.common.support.resource.ItemResource item)) {
                    continue;
                }
                ItemStack stack = item.toItemStack(1L);
                if (!stack.isEmpty()) {
                    result.add(new Entry(stack, amount.amount()));
                }
            }
            return List.copyOf(result);
        }

        static long count(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack probe) {
            Session session = browse(level, pos, player);
            if (session == null) {
                return -1L;
            }
            var storage = storage(session);
            if (storage == null) {
                return -1L;
            }
            return storage.get(itemResource(probe));
        }

        static long insert(ServerLevel level, BlockPos pos, ServerPlayer player,
                           ItemStack probe, long amount) {
            Session session = browse(level, pos, player);
            if (session == null || !allowed(session, permission("INSERT"), player)) {
                return 0L;
            }
            var storage = storage(session);
            if (storage == null) {
                return 0L;
            }
            var resource = itemResource(probe);
            var action = action("SIMULATE");
            var actor = new com.refinedmods.refinedstorage.common.api.storage.PlayerActor(player);
            long simulated = storage.insert(resource, amount, action, actor);
            if (simulated <= 0L) {
                return 0L;
            }
            return storage.insert(resource, Math.min(amount, simulated), action("EXECUTE"), actor);
        }

        static long extract(ServerLevel level, BlockPos pos, ServerPlayer player,
                            ItemStack probe, long amount) {
            return extract(level, pos, player, probe, amount, false);
        }

        static long extract(ServerLevel level, BlockPos pos, ServerPlayer player, ItemStack probe,
                            long amount, boolean simulateOnly) {
            Session session = browse(level, pos, player);
            if (session == null || !allowed(session, permission("EXTRACT"), player)) {
                return 0L;
            }
            var storage = storage(session);
            if (storage == null) {
                return 0L;
            }
            var resource = itemResource(probe);
            var action = action("SIMULATE");
            var actor = new com.refinedmods.refinedstorage.common.api.storage.PlayerActor(player);
            long simulated = storage.extract(resource, amount, action, actor);
            if (simulated <= 0L) {
                return 0L;
            }
            long allowed = Math.min(amount, simulated);
            return simulateOnly ? allowed : storage.extract(resource, allowed, action("EXECUTE"), actor);
        }

        static boolean sameNetwork(ServerLevel level, BlockPos first, BlockPos second) {
            Session a = open(level, first);
            Session b = open(level, second);
            return a != null && b != null && a.network() == b.network();
        }

        static GlobalPos terminalLink(ItemStack stack) {
            if (stack == null || stack.isEmpty() || !isWirelessGridItem(stack)) {
                return null;
            }
            return stack.get(com.refinedmods.refinedstorage.common.content.DataComponents.INSTANCE
                    .getNetworkLocation());
        }

        static Set<String> identities(ServerLevel level, BlockPos pos) {
            Session session = open(level, pos);
            return session == null ? null : networkIdentities(session);
        }

        static Set<String> terminalIdentities(ServerPlayer player, ItemStack stack) {
            Session session = terminalSession(player, stack);
            return session == null ? null : networkIdentities(session);
        }

        static List<Entry> terminalSnapshot(ServerPlayer player, ItemStack stack) {
            Session session = terminalSession(player, stack);
            if (session == null) {
                return null;
            }
            var storage = storage(session);
            if (storage == null) {
                return null;
            }
            Collection<com.refinedmods.refinedstorage.api.resource.ResourceAmount> all = storage.getAll();
            if (all == null) {
                return null;
            }
            List<Entry> result = new ArrayList<>();
            for (com.refinedmods.refinedstorage.api.resource.ResourceAmount amount : all) {
                if (amount == null || amount.amount() <= 0L
                        || !(amount.resource()
                        instanceof com.refinedmods.refinedstorage.common.support.resource.ItemResource item)) {
                    continue;
                }
                ItemStack itemStack = item.toItemStack(1L);
                if (!itemStack.isEmpty()) {
                    result.add(new Entry(itemStack, amount.amount()));
                }
            }
            return List.copyOf(result);
        }

        static long terminalCount(ServerPlayer player, ItemStack stack, ItemStack probe) {
            if (probe == null || probe.isEmpty()) {
                return -1L;
            }
            Session session = terminalSession(player, stack);
            if (session == null) {
                return -1L;
            }
            var storage = storage(session);
            return storage == null ? -1L : storage.get(itemResource(probe));
        }

        static long terminalInsert(ServerPlayer player, ItemStack stack, ItemStack probe, long amount) {
            if (probe == null || probe.isEmpty() || amount <= 0L) {
                return 0L;
            }
            Session session = terminalSession(player, stack);
            if (session == null || !allowed(session, permission("INSERT"), player)) {
                return 0L;
            }
            var storage = storage(session);
            if (storage == null) {
                return 0L;
            }
            var resource = itemResource(probe);
            var actor = new com.refinedmods.refinedstorage.common.api.storage.PlayerActor(player);
            long simulated = storage.insert(resource, amount, action("SIMULATE"), actor);
            if (simulated <= 0L) {
                return 0L;
            }
            return storage.insert(resource, Math.min(amount, simulated), action("EXECUTE"), actor);
        }

        static long terminalExtract(ServerPlayer player, ItemStack stack, ItemStack probe,
                                    long amount, boolean simulateOnly) {
            if (probe == null || probe.isEmpty() || amount <= 0L) {
                return 0L;
            }
            Session session = terminalSession(player, stack);
            if (session == null || !allowed(session, permission("EXTRACT"), player)) {
                return 0L;
            }
            var storage = storage(session);
            if (storage == null) {
                return 0L;
            }
            var resource = itemResource(probe);
            var actor = new com.refinedmods.refinedstorage.common.api.storage.PlayerActor(player);
            long simulated = storage.extract(resource, amount, action("SIMULATE"), actor);
            if (simulated <= 0L) {
                return 0L;
            }
            long allowedAmount = Math.min(amount, simulated);
            return simulateOnly ? allowedAmount
                    : storage.extract(resource, allowedAmount, action("EXECUTE"), actor);
        }

        private static Session terminalSession(ServerPlayer player, ItemStack stack) {
            if (player == null || stack == null || stack.isEmpty() || !isWirelessGridItem(stack)) {
                return null;
            }
            var helper = com.refinedmods.refinedstorage.common.api.RefinedStorageApi.INSTANCE
                    .getNetworkItemHelper();
            if (helper == null || !helper.isBound(stack)) {
                return null;
            }
            var slotReference = new com.refinedmods.refinedstorage.common.api.support.slotreference.SlotReference() {
                @Override
                public boolean isDisabledSlot(int slot) {
                    return false;
                }

                @Override
                public java.util.Optional<ItemStack> resolve(net.minecraft.world.entity.player.Player ignored) {
                    return java.util.Optional.of(stack);
                }

                @Override
                public com.refinedmods.refinedstorage.common.api.support.slotreference.SlotReferenceFactory getFactory() {
                    return null;
                }
            };
            var context = helper.createContext(stack, player, slotReference);
            if (context == null) {
                return null;
            }
            var resolved = context.resolveNetwork();
            if (resolved.isEmpty() || !context.isActive()) {
                return null;
            }
            Session session = new Session(resolved.get(), (ServerLevel) player.level());
            if (!allowed(session, permission("OPEN"), player) || !powered(session)) {
                return null;
            }
            return session;
        }

        private static Set<String> networkIdentities(Session session) {
            var graph = network(session).getComponent(
                    com.refinedmods.refinedstorage.api.network.node.GraphNetworkComponent.class);
            if (graph == null) {
                return null;
            }
            java.util.TreeSet<String> positions = new java.util.TreeSet<>();
            Set<String> controllers = new LinkedHashSet<>();
            for (Object raw : graph.getContainers()) {
                if (!(raw instanceof com.refinedmods.refinedstorage.common.api.support.network.InWorldNetworkNodeContainer container)) {
                    continue;
                }
                GlobalPos position = container.getPosition();
                if (position == null) {
                    continue;
                }
                String dimension = position.dimension().location().toString();
                positions.add(dimension + ":" + position.pos().asLong());
                ServerLevel positionLevel = sessionLevel(session, position);
                if (positionLevel != null && positionLevel.isLoaded(position.pos())
                        && isControllerBlock(positionLevel.getBlockState(position.pos()))) {
                    controllers.add("rs_controller:" + dimension + ":" + position.pos().asLong());
                }
            }
            if (positions.isEmpty()) {
                return null;
            }
            LinkedHashSet<String> identities = new LinkedHashSet<>(controllers);
            identities.add("rs_network:" + String.join(",", positions));
            return Set.copyOf(identities);
        }

        private static ServerLevel sessionLevel(Session session, GlobalPos position) {
            ServerLevel source = session.level();
            return source == null || source.getServer() == null ? null
                    : source.getServer().getLevel(position.dimension());
        }


        static boolean powered(ServerLevel level, BlockPos pos) {
            Session session = open(level, pos);
            return session != null && powered(session);
        }

        private static Session browse(ServerLevel level, BlockPos pos, ServerPlayer player) {
            Session session = open(level, pos);
            if (session == null || player == null
                    || !allowed(session, permission("OPEN"), player)
                    || !powered(session)) {
                return null;
            }
            return session;
        }

        private static Session open(ServerLevel level, BlockPos pos) {
            if (level == null || pos == null || !level.isLoaded(pos)
                    || !isControllerBlock(level.getBlockState(pos))) {
                return null;
            }
            var capability = com.refinedmods.refinedstorage.neoforge.api.RefinedStorageNeoForgeApi.INSTANCE
                    .getNetworkNodeContainerProviderCapability();
            var provider = level.getCapability(capability, pos, (Direction) null);
            if (provider == null) {
                return null;
            }
            Set<?> containers = provider.getContainers();
            if (containers == null || containers.isEmpty()) {
                return null;
            }
            Object network = null;
            for (Object raw : containers) {
                if (!(raw instanceof com.refinedmods.refinedstorage.common.api.support.network.InWorldNetworkNodeContainer container)) {
                    return null;
                }
                var node = container.getNode();
                Object candidate = node == null ? null : node.getNetwork();
                if (candidate == null) {
                    return null;
                }
                if (network == null) {
                    network = candidate;
                } else if (network != candidate) {
                    // 一个方块上的多个节点不在同一网络：无法唯一确定目标，安全拒绝。
                    return null;
                }
            }
            if (!(network instanceof com.refinedmods.refinedstorage.api.network.Network rsNetwork)) {
                return null;
            }
            return new Session(rsNetwork, level);
        }

        private static com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent storage(
                Session session) {
            return network(session)
                    .getComponent(com.refinedmods.refinedstorage.api.network.storage.StorageNetworkComponent.class);
        }

        private static com.refinedmods.refinedstorage.api.network.Network network(Session session) {
            return (com.refinedmods.refinedstorage.api.network.Network) session.network();
        }

        private static boolean powered(Session session) {
            if (!com.refinedmods.refinedstorage.common.api.RefinedStorageApi.INSTANCE.isEnergyRequired()) {
                return true;
            }
            var energy = network(session)
                    .getComponent(com.refinedmods.refinedstorage.api.network.energy.EnergyNetworkComponent.class);
            // 与 RS 无线网格的 isGridActive 一致：需要能量时，网络必须至少存有一点能量。
            return energy != null && energy.getStored() > 0L;
        }

        private static boolean allowed(Session session,
                                       com.refinedmods.refinedstorage.api.network.security.Permission permission,
                                       ServerPlayer player) {
            var security = network(session)
                    .getComponent(com.refinedmods.refinedstorage.common.api.security.PlatformSecurityNetworkComponent.class);
            return security != null && security.isAllowed(permission, player);
        }

        private static com.refinedmods.refinedstorage.api.network.security.Permission permission(
                String name) {
            return com.refinedmods.refinedstorage.common.security.BuiltinPermission.valueOf(name);
        }

        private static com.refinedmods.refinedstorage.api.core.Action action(String name) {
            return com.refinedmods.refinedstorage.api.core.Action.valueOf(name);
        }

        private static com.refinedmods.refinedstorage.common.support.resource.ItemResource itemResource(
                ItemStack stack) {
            return com.refinedmods.refinedstorage.common.support.resource.ItemResource.ofItemStack(stack);
        }
    }
}
