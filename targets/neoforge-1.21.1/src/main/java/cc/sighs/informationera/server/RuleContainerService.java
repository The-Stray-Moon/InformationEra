package cc.sighs.informationera.server;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.item.PathRuleChipData;
import cc.sighs.informationera.server.disk.DiskBackend;
import cc.sighs.informationera.server.disk.PlayerDiskService;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.util.DeviceSlots;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 规则容器（芯片 / 储存卡 / 其它磁盘）的发现、授权与状态编解码。
 *
 * <p>客户端只提交容器键；服务端从当前真实设备与玩家持有物重新解析。储存卡使用卡的
 * 真实 UUID，绝不能用通用 {@code card} 别名把上一张卡的规则套到新卡；其它盘按
 * {@link DiskId} 稳定身份。查不到的容器返回 null，绝不回退到另一块盘。
 */
public final class RuleContainerService {

    private RuleContainerService() {
    }

    /** 客户端选择列表中的一项。 */
    public record Info(String key, String kind, String name, int revision, boolean initialized) {
    }

    /** 服务端确认可访问的容器。 */
    public record Authorized(Info info, DiskBackend backend, UUID chipId, DiskId diskId) {
    }

    public static List<Info> list(ServerPlayer player, PathRuleStore store) {
        if (player == null || store == null) {
            return List.of();
        }
        PathRuleStore pathStore = store;
        List<Info> result = new ArrayList<>();
        DeviceSlots device = deviceOf(player);
        java.util.Set<UUID> seenChips = new java.util.HashSet<>();
        for (int i = 0; i < device.chipCount(); i++) {
            net.minecraft.world.item.ItemStack chipStack = device.chipAt(i);
            UUID chipId = PathRuleChipData.uuid(chipStack);
            if (!PathRuleChipData.isChip(chipStack) || chipId == null || !seenChips.add(chipId)) {
                continue;
            }
            String key = RuleContainerKey.chip(chipId);
            migrateChip(player, pathStore, key);
            String name = chipStack.getHoverName().getString();
            PathRuleStore.ContainerState state = pathStore.containerState(key);
            result.add(new Info(key, "chip", name, state.revision(), state.initialized()));
        }
        for (DiskBackend card : PlayerDiskService.cardBackends(player)) {
            String cardKey = RuleContainerKey.ofBackend(card);
            if (cardKey == null || result.stream().anyMatch(info -> info.key().equals(cardKey))) {
                continue;
            }
            result.add(new Info(cardKey, "card", card.displayName(),
                    pathStore.containerRevision(cardKey), true));
        }
        List<DiskBackend> extras = new ArrayList<>(PlayerDiskService.extraBackends(player));
        extras.sort(Comparator.comparing(backend -> backend.id().canonical()));
        for (DiskBackend backend : extras) {
            String key = RuleContainerKey.ofBackend(backend);
            if (key == null || result.stream().anyMatch(info -> info.key().equals(key))) {
                continue;
            }
            result.add(new Info(key, "disk", backend.displayName(),
                    pathStore.containerRevision(key), true));
        }
        return List.copyOf(result);
    }

    public static Authorized resolve(ServerPlayer player, PathRuleStore store, String rawKey) {
        if (player == null || store == null) {
            return null;
        }
        RuleContainerKey.Parsed parsed = RuleContainerKey.parse(rawKey);
        if (parsed == null) {
            return null;
        }
        if (parsed.kind() == RuleContainerKey.Kind.CHIP) {
            DeviceSlots device = deviceOf(player);
            net.minecraft.world.item.ItemStack matchedChip = ItemStack.EMPTY;
            UUID installed = null;
            for (int i = 0; i < device.chipCount(); i++) {
                net.minecraft.world.item.ItemStack chip = device.chipAt(i);
                UUID chipId = PathRuleChipData.uuid(chip);
                if (PathRuleChipData.isChip(chip) && chipId != null && chipId.equals(parsed.uuid())) {
                    matchedChip = chip;
                    installed = chipId;
                    break;
                }
            }
            if (installed == null) {
                return null;
            }
            migrateChip(player, store, parsed.key());
            PathRuleStore.ContainerState state = store.containerState(parsed.key());
            Info info = new Info(parsed.key(), "chip", matchedChip.getHoverName().getString(),
                    state.revision(), state.initialized());
            return new Authorized(info, null, installed, null);
        }
        if (parsed.kind() == RuleContainerKey.Kind.CARD) {
            for (DiskBackend backend : PlayerDiskService.cardBackends(player)) {
                if (!RuleContainerKey.matchesBackend(parsed.key(), backend)) {
                    continue;
                }
                Info info = new Info(parsed.key(), "card", backend.displayName(),
                        store.containerRevision(parsed.key()), true);
                return new Authorized(info, backend, null, backend.id());
            }
            return null;
        }
        DiskBackend backend = PlayerDiskService.resolveLocal(player, parsed.diskId());
        if (!RuleContainerKey.matchesBackend(parsed.key(), backend)) {
            return null;
        }
        Info info = new Info(parsed.key(), "disk", backend.displayName(),
                store.containerRevision(parsed.key()), true);
        return new Authorized(info, backend, null, parsed.diskId());
    }

    /** 当前可解析的磁盘 → 规则绑定身份，用于旧芯片 folderId 迁移时补名称链。 */
    public static Map<String, cc.sighs.informationera.disk.PlayerDisk> disks(ServerPlayer player) {
        Map<String, cc.sighs.informationera.disk.PlayerDisk> result = new HashMap<>();
        if (player == null) {
            return result;
        }
        for (DiskBackend card : PlayerDiskService.cardBackends(player)) {
            result.put(card.id().wire(), card.disk());
            if (card.id().isCard()) {
                result.put(DiskId.CARD.wire(), card.disk());
            }
        }
        for (DiskBackend backend : PlayerDiskService.extraBackends(player)) {
            result.putIfAbsent(backend.id().wire(), backend.disk());
        }
        return result;
    }

    private static DeviceSlots deviceOf(ServerPlayer player) {
        PlayerDiskStore store = PlayerDiskStore.get(player.getServer());
        return store == null ? new DeviceSlots() : store.deviceOf(player.getUUID());
    }

    private static void migrateChip(ServerPlayer player, PathRuleStore store, String key) {
        Map<String, cc.sighs.informationera.disk.PlayerDisk> disks = disks(player);
        store.migrateChipContainer(key, disks::get);
    }

    /** 列表编码：每行 key \t kind \t 名称 \t revision \t initialized。 */
    public static String encodeInfos(List<Info> infos) {
        if (infos == null || infos.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Info info : infos) {
            if (info == null || info.key().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(info.key()).append('\t').append(info.kind()).append('\t')
                    .append(safe(info.name())).append('\t').append(info.revision()).append('\t')
                    .append(info.initialized() ? '1' : '0');
        }
        return sb.toString();
    }

    private static String safe(String value) {
        return value == null ? "" : value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    /**
     * 当前选中容器状态编码：
     * 首行 key \t chip \t initialized \t initMode \t automatic \t autoCreate \t revision，
     * 后续为规则行；空串表示没有可用容器。
     */
    public static String encodeState(PathRuleStore.ContainerState state) {
        if (state == null || state.key().isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(state.key()).append('\t').append(state.chip() ? '1' : '0')
                .append('\t').append(state.initialized() ? '1' : '0')
                .append('\t').append(PathRuleSpecial.normalize(state.initMode()))
                .append('\t').append(state.automatic() ? '1' : '0')
                .append('\t').append(state.autoCreateFolders() ? '1' : '0')
                .append('\t').append(state.revision());
        String rules = PathRuleStore.wireText(state.rules());
        if (!rules.isEmpty()) {
            sb.append('\n').append(rules);
        }
        return sb.toString();
    }
}
