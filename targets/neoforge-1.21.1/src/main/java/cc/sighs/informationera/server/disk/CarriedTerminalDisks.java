package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskCapability;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.DiskInfo;
import cc.sighs.informationera.server.PlayerDiskStore;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 玩家随身携带的、带持久网络链接的无线终端。
 *
 * <p>身份只来自终端物品自身持久化的链接组件（RS 的 {@code network_location}、AE2 的
 * {@code WIRELESS_LINK_TARGET}、Tom 高级终端的 {@code boundPos}，以及 Beyond Dimensions
 * 的全局 {@code net_id}）以及真实维度/坐标；BD 终端没有方块坐标，直接用模组网络 id。
 * 绝不使用槽位、名称或当前瞄准方块。每次扫描/存取都会重新读取当前携带的物品栈，终端被
 * 卸下、链接改变或网络不可用时立即返回不可用，不会同步成空盘，也不会删除已有布局。
 *
 * <p>同一物理网络最多列出一块盘：终端之间按“网络键 + 绑定坐标”稳定选择；发生器已经
 * 暴露的网络会被排除。普通无持久链接的 Tom {@code wireless_terminal} 永远不会成为磁盘。
 */
final class CarriedTerminalDisks {

    private static final String PATH_PREFIX = "terminal/";

    private CarriedTerminalDisks() {
    }

    /** 设置页展示终端来源所需信息；详情含终端物品 id 与真实链接/net id。 */
    record SourceInfo(String name, String detail) {
    }

    static SourceInfo sourceInfo(ServerPlayer player, DiskId id) {
        if (player == null || !isTerminalDisk(id)) {
            return null;
        }
        for (Candidate candidate : selected(player)) {
            if (!id.equals(candidate.id())) {
                continue;
            }
            ItemStack stack = candidate.stack();
            String itemId = net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .getKey(stack.getItem()).toString();
            String detail;
            if (candidate.kind() == CarriedTerminalDiskId.Kind.BEYOND_DIMENSIONS) {
                int netId = BeyondDimensionsNetworkAccess.terminalNetId(stack);
                detail = itemId + " · net " + netId;
            } else {
                GlobalPos link = switch (candidate.kind()) {
                    case REFINED_STORAGE -> RefinedStorageNetworkAccess.terminalLink(stack);
                    case AE2 -> Ae2NetworkAccess.terminalLink(stack);
                    case TOMS_ADVANCED -> TomNetworkAccess.terminalLink(stack);
                    case BEYOND_DIMENSIONS -> null;
                };
                if (link == null) {
                    return null;
                }
                detail = itemId + " · " + link.dimension().location() + " @ "
                        + link.pos().getX() + ", " + link.pos().getY() + ", "
                        + link.pos().getZ();
            }
            return new SourceInfo(stack.getHoverName().getString(), detail);
        }
        return null;
    }

    static boolean isTerminalDisk(DiskId id) {
        return id != null && DiskId.NAMESPACE.equals(id.namespace())
                && id.path().startsWith(PATH_PREFIX);
    }

    static List<DiskInfo> describeAll(ServerPlayer player) {
        if (player == null) {
            return List.of();
        }
        List<Candidate> selected = selected(player);
        if (selected.isEmpty()) {
            return List.of();
        }
        List<DiskInfo> result = new ArrayList<>();
        Set<DiskId> seen = new HashSet<>();
        for (Candidate candidate : selected) {
            if (!seen.add(candidate.id())) {
                continue;
            }
            ItemStack icon = candidate.stack().copyWithCount(1);
            result.add(new DiskInfo(candidate.id(), icon.getHoverName(), icon,
                    Set.of(DiskCapability.QUANTITY)));
        }
        return List.copyOf(result);
    }

    static List<DiskBackend> extraBackends(ServerPlayer player) {
        if (player == null) {
            return List.of();
        }
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return List.of();
        }
        List<DiskBackend> result = new ArrayList<>();
        Set<DiskId> seen = new HashSet<>();
        for (Candidate candidate : selected(player)) {
            if (!seen.add(candidate.id())) {
                continue;
            }
            try {
                DiskBackend backend = mount(player, store, candidate);
                if (backend != null) {
                    result.add(backend);
                }
            } catch (RuntimeException | LinkageError failure) {
                // 单个终端失败只影响它自己。
            }
        }
        return List.copyOf(result);
    }

    static DiskBackend resolve(ServerPlayer player, DiskId id) {
        if (player == null || !isTerminalDisk(id)) {
            return null;
        }
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        if (store == null) {
            return null;
        }
        for (Candidate candidate : selected(player)) {
            if (!id.equals(candidate.id())) {
                continue;
            }
            try {
                return mount(player, store, candidate);
            } catch (RuntimeException | LinkageError failure) {
                return null;
            }
        }
        return null;
    }

    private static DiskBackend mount(ServerPlayer player, PlayerDiskStore store,
                                     Candidate candidate) {
        ItemStack icon = candidate.stack().copyWithCount(1);
        return NetworkQuantityDiskBackend.mount(player, store, access(player, candidate),
                candidate.id(), icon.getHoverName().getString(), icon,
                Set.of("terminal:" + candidate.id().wire()), true);
    }

    private static List<Candidate> selected(ServerPlayer player) {
        List<Candidate> candidates = scan(player);
        if (candidates.isEmpty()) {
            return List.of();
        }
        Set<String> blocked;
        try {
            blocked = StorageGeneratorDisks.visibleNetworkIdentities(player);
        } catch (RuntimeException | LinkageError failure) {
            blocked = Set.of();
        }
        List<CarriedTerminalSelection.Candidate> choices = new ArrayList<>();
        for (Candidate candidate : candidates) {
            Set<String> identities = candidate.identities();
            choices.add(new CarriedTerminalSelection.Candidate(candidate.id().wire(),
                    networkKey(candidate.id(), identities),
                    selectionKey(candidate), candidate.available(), identities));
        }
        List<CarriedTerminalSelection.Candidate> chosen =
                CarriedTerminalSelection.select(choices, blocked);
        Set<String> chosenIds = new HashSet<>();
        for (CarriedTerminalSelection.Candidate choice : chosen) {
            chosenIds.add(choice.wireId());
        }
        List<Candidate> result = new ArrayList<>();
        Set<DiskId> resultIds = new HashSet<>();
        for (Candidate candidate : candidates) {
            if (chosenIds.contains(candidate.id().wire()) && resultIds.add(candidate.id())) {
                result.add(candidate);
            }
        }
        result.sort(Comparator.comparing(candidate -> candidate.id().wire()));
        return List.copyOf(result);
    }

    private static List<Candidate> scan(ServerPlayer player) {
        List<Candidate> result = new ArrayList<>();
        for (ItemStack stack : CarriedItems.visible(player)) {
            for (CarriedTerminalDiskId.Kind kind : CarriedTerminalDiskId.Kind.values()) {
                DiskId id = idOf(kind, stack);
                if (id == null) {
                    continue;
                }
                try {
                    Set<String> identities = identities(kind, player, stack);
                    boolean available = snapshot(kind, player, stack) != null;
                    if (available) {
                        result.add(new Candidate(id, kind, stack.copy(), identities, true));
                    }
                } catch (RuntimeException | LinkageError failure) {
                    // 该终端不可用；继续扫描其它终端。
                }
            }
        }
        return List.copyOf(result);
    }

    static DiskId idOf(CarriedTerminalDiskId.Kind kind, ItemStack stack) {
        if (kind == null || stack == null || stack.isEmpty()) {
            return null;
        }
        if (kind == CarriedTerminalDiskId.Kind.BEYOND_DIMENSIONS) {
            if (!BeyondDimensionsNetworkAccess.isTerminalItem(stack)) {
                return null;
            }
            int netId = BeyondDimensionsNetworkAccess.terminalNetId(stack);
            return netId < 0 ? null : CarriedTerminalDiskId.ofNetId(kind, netId);
        }
        GlobalPos link;
        switch (kind) {
            case REFINED_STORAGE -> {
                if (!RefinedStorageNetworkAccess.isWirelessGridItem(stack)) {
                    return null;
                }
                link = RefinedStorageNetworkAccess.terminalLink(stack);
            }
            case AE2 -> {
                if (!Ae2NetworkAccess.isWirelessTerminal(stack)) {
                    return null;
                }
                link = Ae2NetworkAccess.terminalLink(stack);
            }
            case TOMS_ADVANCED -> {
                if (!TomNetworkAccess.isAdvancedTerminal(stack)) {
                    return null;
                }
                link = TomNetworkAccess.terminalLink(stack);
            }
            default -> {
                return null;
            }
        }
        return link == null ? null : CarriedTerminalDiskId.of(kind, link.dimension(), link.pos());
    }

    private static Set<String> identities(CarriedTerminalDiskId.Kind kind, ServerPlayer player,
                                          ItemStack stack) {
        return switch (kind) {
            case REFINED_STORAGE -> RefinedStorageNetworkAccess.terminalIdentities(player, stack);
            case AE2 -> Ae2NetworkAccess.terminalIdentities(player, stack);
            case TOMS_ADVANCED -> TomNetworkAccess.terminalIdentities(player, stack);
            case BEYOND_DIMENSIONS -> BeyondDimensionsNetworkAccess.terminalIdentities(stack);
        };
    }

    private static List<RefinedStorageNetworkAccess.Entry> snapshot(
            CarriedTerminalDiskId.Kind kind, ServerPlayer player, ItemStack stack) {
        return switch (kind) {
            case REFINED_STORAGE -> RefinedStorageNetworkAccess.terminalSnapshot(player, stack);
            case AE2 -> Ae2NetworkAccess.terminalSnapshot(player, stack);
            case TOMS_ADVANCED -> TomNetworkAccess.terminalSnapshot(player, stack);
            case BEYOND_DIMENSIONS -> BeyondDimensionsNetworkAccess.terminalSnapshot(stack);
        };
    }

    private static long count(CarriedTerminalDiskId.Kind kind, ServerPlayer player,
                              ItemStack stack, ItemStack probe) {
        return switch (kind) {
            case REFINED_STORAGE -> RefinedStorageNetworkAccess.terminalCount(player, stack, probe);
            case AE2 -> Ae2NetworkAccess.terminalCount(player, stack, probe);
            case TOMS_ADVANCED -> TomNetworkAccess.terminalCount(player, stack, probe);
            case BEYOND_DIMENSIONS -> BeyondDimensionsNetworkAccess.terminalCount(stack, probe);
        };
    }

    private static long insert(CarriedTerminalDiskId.Kind kind, ServerPlayer player,
                               ItemStack stack, ItemStack probe, long amount) {
        return switch (kind) {
            case REFINED_STORAGE -> RefinedStorageNetworkAccess.terminalInsert(
                    player, stack, probe, amount);
            case AE2 -> Ae2NetworkAccess.terminalMove(player, stack, probe, amount, true);
            case TOMS_ADVANCED -> TomNetworkAccess.terminalInsert(player, stack, probe, amount);
            case BEYOND_DIMENSIONS -> BeyondDimensionsNetworkAccess.terminalInsert(
                    stack, probe, amount);
        };
    }

    private static long extract(CarriedTerminalDiskId.Kind kind, ServerPlayer player,
                                ItemStack stack, ItemStack probe, long amount) {
        return switch (kind) {
            case REFINED_STORAGE -> RefinedStorageNetworkAccess.terminalExtract(
                    player, stack, probe, amount, false);
            case AE2 -> Ae2NetworkAccess.terminalMove(player, stack, probe, amount, false);
            case TOMS_ADVANCED -> TomNetworkAccess.terminalExtract(player, stack, probe, amount);
            case BEYOND_DIMENSIONS -> BeyondDimensionsNetworkAccess.terminalExtract(
                    stack, probe, amount);
        };
    }

    private static long simulateExtraction(CarriedTerminalDiskId.Kind kind, ServerPlayer player,
                                           ItemStack stack, ItemStack probe, long amount) {
        return switch (kind) {
            case REFINED_STORAGE -> RefinedStorageNetworkAccess.terminalExtract(
                    player, stack, probe, amount, true);
            case AE2 -> Ae2NetworkAccess.terminalSimulateExtraction(player, stack, probe, amount);
            case TOMS_ADVANCED -> {
                long available = TomNetworkAccess.terminalCount(player, stack, probe);
                yield available < 0L ? 0L : Math.min(amount, available);
            }
            case BEYOND_DIMENSIONS -> BeyondDimensionsNetworkAccess.terminalSimulateExtraction(
                    stack, probe, amount);
        };
    }

    private static QuantityDiskAccess access(ServerPlayer player, Candidate candidate) {
        return new QuantityDiskAccess() {
            private ItemStack current() {
                return currentStack(player, candidate.id());
            }

            @Override
            public Set<String> storageIdentities() {
                ItemStack stack = current();
                if (stack.isEmpty()) {
                    return null;
                }
                return identities(candidate.kind(), player, stack);
            }

            @Override
            public List<RefinedStorageNetworkAccess.Entry> snapshot() {
                ItemStack stack = current();
                return stack.isEmpty() ? null : CarriedTerminalDisks.snapshot(
                        candidate.kind(), player, stack);
            }

            @Override
            public long count(ItemStack stack) {
                ItemStack terminal = current();
                if (terminal.isEmpty() || stack == null || stack.isEmpty()) {
                    return -1L;
                }
                return CarriedTerminalDisks.count(candidate.kind(), player, terminal, stack);
            }

            @Override
            public long insert(ItemStack stack, long amount) {
                ItemStack terminal = current();
                if (terminal.isEmpty() || stack == null || stack.isEmpty() || amount <= 0L) {
                    return 0L;
                }
                return CarriedTerminalDisks.insert(candidate.kind(), player, terminal, stack, amount);
            }

            @Override
            public long extract(ItemStack stack, long amount) {
                ItemStack terminal = current();
                if (terminal.isEmpty() || stack == null || stack.isEmpty() || amount <= 0L) {
                    return 0L;
                }
                return CarriedTerminalDisks.extract(candidate.kind(), player, terminal, stack, amount);
            }

            @Override
            public long simulateExtraction(ItemStack stack, long amount) {
                ItemStack terminal = current();
                if (terminal.isEmpty() || stack == null || stack.isEmpty() || amount <= 0L) {
                    return 0L;
                }
                return CarriedTerminalDisks.simulateExtraction(
                        candidate.kind(), player, terminal, stack, amount);
            }
        };
    }

    private static ItemStack currentStack(ServerPlayer player, DiskId expected) {
        if (expected == null) {
            return ItemStack.EMPTY;
        }
        for (ItemStack stack : CarriedItems.visible(player)) {
            for (CarriedTerminalDiskId.Kind kind : CarriedTerminalDiskId.Kind.values()) {
                if (expected.equals(idOf(kind, stack))) {
                    return stack;
                }
            }
        }
        return ItemStack.EMPTY;
    }

    private static String networkKey(DiskId id, Set<String> identities) {
        if (identities != null) {
            for (String prefix : List.of("rs_controller:", "ae2_controller:",
                    "tom_network:", "tom_terminal:", "beyonddimensions_net:")) {
                for (String identity : identities) {
                    if (identity.startsWith(prefix)) {
                        return identity;
                    }
                }
            }
            if (!identities.isEmpty()) {
                return new java.util.TreeSet<>(identities).first();
            }
        }
        // 无法证明网络身份时按磁盘身份分组，绝不把两个未知终端合并成一个网络。
        return "terminal:" + id.wire();
    }

    private static String selectionKey(Candidate candidate) {
        ItemStack stack = candidate.stack();
        if (candidate.kind() == CarriedTerminalDiskId.Kind.BEYOND_DIMENSIONS) {
            int netId = BeyondDimensionsNetworkAccess.terminalNetId(stack);
            return netId < 0 ? candidate.id().wire() : "net:" + netId;
        }
        GlobalPos link = switch (candidate.kind()) {
            case REFINED_STORAGE -> RefinedStorageNetworkAccess.terminalLink(stack);
            case AE2 -> Ae2NetworkAccess.terminalLink(stack);
            case TOMS_ADVANCED -> TomNetworkAccess.terminalLink(stack);
            case BEYOND_DIMENSIONS -> null;
        };
        return link == null ? candidate.id().wire()
                : link.dimension().location() + ":" + link.pos().asLong();
    }

    private record Candidate(DiskId id, CarriedTerminalDiskId.Kind kind, ItemStack stack,
                             Set<String> identities, boolean available) {

        private Candidate {
            identities = identities == null ? Set.of() : Set.copyOf(identities);
        }
    }
}
