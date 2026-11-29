package cc.sighs.informationera.server;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.item.ModItems;
import cc.sighs.informationera.item.StorageCardItem;
import cc.sighs.informationera.util.DeviceSlots;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 规则集与自动整理开关，服务端权威持久化。
 *
 * <p>规则里保存的是筛选模板的快照，之后编辑模板不会反过来改已存的规则；只有芯片插在设备里
 * 时才能写入规则，规则目标必须是「当前磁盘里真实存在的普通文件夹」。
 *
 * <p>每个玩家永远有一条根目录兜底规则（{@link PathRule#ROOT_ID}）：它使用服务端固定的
 * 模板，优先级固定最低，只允许修改目标文件夹。其余规则最多 {@link #MAX_RULES} 条，按优先级
 * 从高到低执行；同一优先级保持客户端提交顺序（稳定排序）。
 *
 * <p>客户端提交的是带 {@code revision} 的整份快照。服务端只接受基于当前 revision 的提交，
 * 对已有规则只认已知 id，新增规则由服务端分配 id——客户端既不能伪造别的玩家的规则，
 * 也不能靠猜 id 覆盖或重排服务端不认识的数据。
 */
public final class PathRuleStore extends SavedData {
    private static final String DATA_NAME = "informationera_path_rules";
    /** 每个玩家除根目录兜底规则外的规则上限。 */
    public static final int MAX_RULES = 16;
    public static final int MAX_PRIORITY = 10000;
    /** 根目录兜底规则的固定优先级：低于任何合法用户优先级，保证永远最后评估。 */
    public static final int ROOT_PRIORITY = -MAX_PRIORITY - 1;
    /** 单条规则快照的编码长度上限，同时约束网络回包大小。 */
    public static final int MAX_ENCODED_TEMPLATE = 4096;
    /** 一个玩家全部规则在存储/回包里的总字符预算；远低于网络单字符串 32767 上限。 */
    public static final int MAX_TOTAL_ENCODED_RULES = 24_000;
    /** 发给客户端的规则串硬上限；正常数据受上一项约束，不会触达。 */
    public static final int MAX_WIRE_RULES = 30_000;
    private static final int MAX_PATH = 240;
    private static final int MAX_REVISION = 1_000_000_000;

    /**
     * 兜底规则固定使用的模板。
     *
     * <p>它必须带一个<b>明确非空</b>的条件（{@code *} 通配符），而不是“没有条件”的模板：
     * 空模板在语义上和“匹配所有物品”无法区分，容易被误当成普通规则保存或校验。
     * 兜底只依赖它排在最后，普通规则永远不会被它抢先。
     */
    private static final PathRuleTemplate ROOT_TEMPLATE = new PathRuleTemplate(
            "root", "*", Set.of(), Set.of(), Set.of(), Set.of(), false, false);

    private final Map<UUID, List<PathRule>> rules = new HashMap<>();
    private final Map<UUID, Boolean> automatic = new HashMap<>();
    private final Map<UUID, Integer> revisions = new HashMap<>();
    private final Map<UUID, Integer> idSequences = new HashMap<>();

    public static PathRuleStore get(net.minecraft.server.MinecraftServer server) {
        if (server == null || server.overworld() == null) return null;
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(PathRuleStore::new, PathRuleStore::load), DATA_NAME);
    }

    public static PathRuleTemplate rootTemplate() {
        return ROOT_TEMPLATE;
    }

    /** 完整规则集：用户规则按优先级降序，根目录兜底规则永远在最后。 */
    public List<PathRule> rules(UUID id) {
        List<PathRule> stored = rules.get(id);
        if (stored == null || stored.isEmpty()) {
            // 从未保存过的玩家也永远有一条兜底规则：界面不需要为空列表编造“默认规则”，
            // 自动归类也不会在没有任何规则时把物品留在物品栏之外。
            return List.of(new PathRule(PathRule.ROOT_ID, ROOT_TEMPLATE, DiskFolder.ROOT_ID,
                    ROOT_PRIORITY, true));
        }
        return List.copyOf(stored);
    }

    /** 当前服务端版本号；客户端保存时必须回传收到的版本，避免旧面板覆盖新状态。 */
    public int revision(UUID id) {
        return revisions.getOrDefault(id, 0);
    }

    public void setDirty() { super.setDirty(); }
    void setAutomaticForTest(UUID id, boolean enabled) { automatic.put(id, enabled); }
    void setRulesForTest(UUID id, List<PathRule> playerRules) { rules.put(id, List.copyOf(playerRules)); }
    void setRevisionForTest(UUID id, int revision) { revisions.put(id, revision); }
    static PathRuleStore loadForTest(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        return load(tag, registries);
    }
    public boolean automatic(UUID id) { return automatic.getOrDefault(id, false); }

    public boolean update(ServerPlayer player, boolean enabled, int baseRevision, String rootDestination,
                          List<PathRule> incoming) {
        if (player == null || incoming == null) return false;
        UUID playerId = player.getUUID();
        if (baseRevision != revision(playerId)) {
            // 面板基于旧快照：整份拒绝，客户端保留草稿并提示重新载入，不做“猜意图”的合并。
            return false;
        }
        PlayerDiskStore playerStore = PlayerDiskStore.get(player.getServer());
        if (playerStore == null) return false;
        DeviceSlots device = playerStore.deviceOf(playerId);
        if (device.pathRuleChip().isEmpty() || !device.pathRuleChip().is(ModItems.PATH_RULE_CHIP.get())) {
            return false;
        }
        PlayerDisk disk = resolveDisk(playerStore, device, playerId);
        if (disk == null) return false;
        List<PathRule> accepted = validateRules(incoming, knownIds(playerId), path -> isUsableFolder(disk, path));
        if (accepted == null) {
            return false;
        }
        List<PathRule> assigned = new ArrayList<>(accepted.size() + 1);
        for (PathRule rule : accepted) {
            String id = rule.id().isBlank() ? nextRuleId(playerId) : rule.id();
            assigned.add(new PathRule(id, rule.template(), rule.destination(), rule.priority(), rule.enabled()));
        }
        assigned.sort(Comparator.comparingInt(PathRule::priority).reversed());
        assigned.add(new PathRule(PathRule.ROOT_ID, ROOT_TEMPLATE,
                usableRootDestination(disk, rootDestination), ROOT_PRIORITY, true));
        if (!fitsBudget(assigned)) {
            return false;
        }
        rules.put(playerId, List.copyOf(assigned));
        automatic.put(playerId, enabled);
        revisions.put(playerId, bump(revision(playerId)));
        setDirty();
        return true;
    }

    /**
     * 校验并规范化一批用户规则；任一条不合法就整批拒绝，避免客户端看到「部分保存」的歧义。
     *
     * <p>只校验结构与语义，不分配 id：新增规则允许空 id，已有规则必须使用当前集合里的 id。
     * 根目录兜底规则不允许出现在提交列表里（目标文件夹单独提交）。
     */
    static List<PathRule> validateRules(List<PathRule> incoming, Set<String> knownIds,
                                       Predicate<String> folderExists) {
        if (incoming == null || incoming.size() > MAX_RULES || knownIds == null) {
            return null;
        }
        List<PathRule> accepted = new ArrayList<>(incoming.size());
        Set<String> seen = new LinkedHashSet<>();
        for (PathRule rule : incoming) {
            if (rule == null || rule.template() == null) {
                return null;
            }
            if (rule.isRoot()) {
                return null;
            }
            String id = rule.id();
            if (!id.isEmpty()) {
                if (!id.matches(PathRule.ID_PATTERN) || !knownIds.contains(id) || !seen.add(id)) {
                    return null;
                }
            }
            PathRuleTemplate template = rule.template();
            if (template.name.isBlank() || !template.hasCondition()) {
                return null;
            }
            if (template.encode().length() > MAX_ENCODED_TEMPLATE) {
                return null;
            }
            String path = sanitizePath(rule.destination());
            if (path == null || DiskFolder.RECYCLE_ID.equals(path) || !folderExists.test(path)) {
                return null;
            }
            if (rule.priority() < -MAX_PRIORITY || rule.priority() > MAX_PRIORITY) {
                return null;
            }
            accepted.add(new PathRule(id, template, path, rule.priority(), rule.enabled()));
        }
        return accepted;
    }

    /** 兜底规则的目标：非法/回收站/已删除时回到磁盘根目录，绝不因为目标失效整体拒绝保存。 */
    private static String usableRootDestination(PlayerDisk disk, String raw) {
        String path = sanitizePath(raw);
        return path != null && isUsableFolder(disk, path) ? path : DiskFolder.ROOT_ID;
    }

    private Set<String> knownIds(UUID playerId) {
        Set<String> ids = new HashSet<>();
        for (PathRule rule : rules.getOrDefault(playerId, List.of())) {
            if (!rule.isRoot() && !rule.id().isBlank()) {
                ids.add(rule.id());
            }
        }
        return ids;
    }

    /** 顺序生成 {@code r1}、{@code r2}…；持久化序号，删除规则后也不会复用旧 id。 */
    private String nextRuleId(UUID playerId) {
        int sequence = idSequences.getOrDefault(playerId, 0);
        String id;
        Set<String> taken = knownIds(playerId);
        do {
            sequence++;
            id = "r" + sequence;
        } while (taken.contains(id) && sequence < MAX_REVISION);
        idSequences.put(playerId, sequence);
        return id;
    }

    private static int bump(int revision) {
        return revision >= MAX_REVISION ? 1 : revision + 1;
    }

    static boolean fitsBudget(List<PathRule> rules) {
        int total = 0;
        for (PathRule rule : rules) {
            total += ruleLine(rule).length() + 1;
            if (total > MAX_TOTAL_ENCODED_RULES) {
                return false;
            }
        }
        return true;
    }

    /** 一条规则在 DiskStatePacket 里的单行文本；字段顺序与客户端解析保持一致。 */
    static String ruleLine(PathRule rule) {
        return rule.id() + '\t' + (rule.enabled() ? "1" : "0") + '\t' + rule.priority()
                + '\t' + rule.destination() + '\t' + rule.template().encode();
    }

    /**
     * 把规则集合编码成客户端回包；超过硬上限时按整行截断。
     *
     * <p>正常数据已受 {@link #MAX_TOTAL_ENCODED_RULES} 约束，这里只是最后一道防线，
     * 避免任何内存态异常把状态包撑过网络字符串上限，导致整个状态同步失败。
     */
    public static String wireText(List<PathRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (PathRule rule : rules) {
            if (rule == null) {
                continue;
            }
            String line = ruleLine(rule);
            if (sb.length() + line.length() + 1 > MAX_WIRE_RULES) {
                break;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
        }
        return sb.toString();
    }

    private static PlayerDisk resolveDisk(PlayerDiskStore store, DeviceSlots device, UUID playerId) {
        if (device.card().isEmpty()) return null;
        UUID cardId = StorageCardItem.ensureDiskId(device.card());
        store.adoptLegacyDisk(playerId, cardId);
        return store.diskOfCard(cardId, StorageCardItem.defaultDiskName(cardId));
    }

    /**
     * 目标必须是磁盘里真实存在、且不在回收站树里的文件夹。
     *
     * <p>回收站内的文件夹仍在磁盘结构里（{@code isFolder} 为真），但往里入库的文件会随回收站
     * 一起被清掉，所以这里连同祖先链一起排除。
     */
    static boolean isUsableFolder(PlayerDisk disk, String path) {
        if (disk == null || path == null || !disk.isFolder(path)) {
            return false;
        }
        String cursor = path;
        for (int depth = 0; depth <= DiskFolder.MAX_DEPTH && cursor != null && !cursor.isEmpty(); depth++) {
            if (DiskFolder.RECYCLE_ID.equals(cursor) || disk.isInRecycleBin(cursor)) {
                return false;
            }
            DiskFolder folder = disk.folder(cursor);
            if (folder == null) {
                return false;
            }
            cursor = folder.parentId();
        }
        return true;
    }

    /**
     * 规范化目标文件夹 id：{@code /} 与设备根 id 都表示根目录，其余只接受单段安全 id。
     * 回收站不是合法目的地，会被下面显式拒绝。
     */
    public static String sanitizePath(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_PATH) return null;
        String trimmed = raw.trim();
        if (trimmed.equals("/") || trimmed.equals(DiskFolder.ROOT_ID)) return DiskFolder.ROOT_ID;
        if (trimmed.equals(DiskFolder.HOST_ID) || trimmed.equals(DiskFolder.RECYCLE_ID)) return null;
        String[] parts = trimmed.split("/", -1);
        StringBuilder canonical = new StringBuilder();
        for (String part : parts) {
            if (part.isBlank()) continue;
            if (part.equals("..") || part.equals(".")) return null;
            if (!part.matches("[A-Za-z0-9_-]{1,80}")) return null;
            if (canonical.length() > 0) canonical.append('/');
            canonical.append(part);
        }
        return canonical.length() == 0 ? DiskFolder.ROOT_ID : canonical.toString();
    }

    @Override public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        CompoundTag all = new CompoundTag();
        Set<UUID> playerIds = new LinkedHashSet<>(rules.keySet());
        playerIds.addAll(automatic.keySet());
        playerIds.addAll(revisions.keySet());
        playerIds.addAll(idSequences.keySet());
        for (UUID playerId : playerIds) {
            List<PathRule> playerRules = rules.getOrDefault(playerId, List.of());
            CompoundTag player = new CompoundTag();
            player.putBoolean("automatic", automatic(playerId));
            player.putInt("revision", revision(playerId));
            player.putInt("sequence", idSequences.getOrDefault(playerId, 0));
            int count = Math.min(MAX_RULES + 1, playerRules.size());
            player.putInt("count", count);
            for (int i = 0; i < count; i++) {
                PathRule r = playerRules.get(i);
                CompoundTag item = new CompoundTag();
                item.putString("id", r.id());
                item.putBoolean("enabled", r.enabled());
                item.putString("template", r.template().encode());
                item.putString("destination", r.destination());
                item.putInt("priority", r.priority());
                player.put("r" + i, item);
            }
            all.put(playerId.toString(), player);
        }
        tag.put("players", all);
        return tag;
    }

    private static PathRuleStore load(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        PathRuleStore store = new PathRuleStore();
        CompoundTag all = tag.getCompound("players");
        for (String key : all.getAllKeys()) try {
            UUID id = UUID.fromString(key);
            CompoundTag player = all.getCompound(key);
            int count = Math.min(MAX_RULES + 1, Math.max(0, player.getInt("count")));
            List<PathRule> list = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            String rootDestination = DiskFolder.ROOT_ID;
            int sequence = Math.max(0, player.getInt("sequence"));
            for (int i = 0; i < count; i++) {
                CompoundTag item = player.getCompound("r" + i);
                PathRuleTemplate template = PathRuleTemplate.decode(item.getString("template"));
                String destination = sanitizePath(item.getString("destination"));
                int priority = item.getInt("priority");
                String ruleId = item.getString("id");
                boolean enabled = !item.contains("enabled") || item.getBoolean("enabled");
                if (PathRule.ROOT_ID.equals(ruleId)) {
                    // 兜底规则的目标单独保存；模板/优先级/启用状态一律以服务端固定值为准。
                    if (destination != null) {
                        rootDestination = destination;
                    }
                    continue;
                }
                if (template == null || !template.hasCondition() || template.name.isBlank()
                        || template.encode().length() > MAX_ENCODED_TEMPLATE) continue;
                if (destination == null || DiskFolder.RECYCLE_ID.equals(destination)
                        || priority < -MAX_PRIORITY || priority > MAX_PRIORITY) continue;
                if (ruleId.isBlank()) {
                    do {
                        sequence++;
                        ruleId = "r" + sequence;
                    } while (seen.contains(ruleId));
                } else if (!ruleId.matches(PathRule.ID_PATTERN) || !seen.add(ruleId)) {
                    continue;
                }
                seen.add(ruleId);
                if (ruleId.matches("r\\d+")) {
                    try {
                        sequence = Math.max(sequence, Integer.parseInt(ruleId.substring(1)));
                    } catch (NumberFormatException ignored) {
                        // 合法 id 才走到这里；超长数字就当没有序号，下一次分配从当前值继续。
                    }
                }
                list.add(new PathRule(ruleId, template, destination, priority, enabled));
            }
            list.sort(Comparator.comparingInt(PathRule::priority).reversed());
            if (list.size() > MAX_RULES) {
                list = new ArrayList<>(list.subList(0, MAX_RULES));
            }
            PathRule root = new PathRule(PathRule.ROOT_ID, ROOT_TEMPLATE, rootDestination, ROOT_PRIORITY, true);
            int rootLength = ruleLine(root).length() + 1;
            int total = rootLength;
            List<PathRule> withinBudget = new ArrayList<>();
            for (PathRule rule : list) {
                int length = ruleLine(rule).length() + 1;
                if (total + length > MAX_TOTAL_ENCODED_RULES) {
                    break;
                }
                total += length;
                withinBudget.add(rule);
            }
            withinBudget.add(root);
            store.rules.put(id, List.copyOf(withinBudget));
            store.automatic.put(id, player.getBoolean("automatic"));
            store.revisions.put(id, Math.max(0, Math.min(MAX_REVISION, player.getInt("revision"))));
            store.idSequences.put(id, sequence);
        } catch (IllegalArgumentException ignored) { }
        return store;
    }
}
