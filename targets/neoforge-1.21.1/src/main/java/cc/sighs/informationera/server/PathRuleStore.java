package cc.sighs.informationera.server;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.PlayerDisk;
import net.minecraft.nbt.CompoundTag;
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
import java.util.function.Function;

/**
 * 路径规则集、自动整理开关与自动建目录设置，按**芯片 UUID** 分片的服务端权威持久化。
 *
 * <p>同一枚芯片在不同玩家/设备之间移动时看到同一套配置；换一枚芯片就是换一整套规则、
 * 根目录兜底目标、自动整理开关和自动建目录设置。芯片身份只从设备里真实的
 * {@code PathRuleChipItem} 组件读取，客户端提交的 chip id 必须与当前已装芯片一致，
 * 因而不可能借请求覆盖别的芯片。
 *
 * <p>每枚已初始化芯片永远有两条不可删除的服务端规则：初始化时产生的动态分类特殊规则
 * （{@link PathRule#SPECIAL_ID}，条件不可编辑，但分类方式、是否使用自动归类文件夹与启用
 * 状态可随时修改）和最后评估的根目录兜底规则（{@link PathRule#ROOT_ID}，模板/优先级固定，
 * 只能改目标）。特殊规则的分类树基准固定为磁盘根，可选追加
 * {@link PathRuleRouter#AUTO_CATEGORIZATION_FOLDER}，从不读取根兜底目标。用户规则最多
 * {@link #MAX_RULES} 条，按优先级从高到低执行；特殊规则固定优先级
 * {@link #SPECIAL_PRIORITY}，因此用户规则总是先于它，根兜底最后。
 *
 * <p>客户端提交的是带 {@code revision} 的整份快照。服务端只接受基于当前 revision 的提交，
 * 对已有规则只认已知 id，新增规则由服务端分配 id。规则目标同时保存文件夹 id 与恢复名称链：
 * id 有效时优先使用；id 因删除失效且自动建目录开启时，才按名称链安全重建。
 *
 * <p>旧存档按玩家保存的规则会迁移到该玩家第一次使用的芯片上（只迁移一次），迁移规则保留
 * 原始 id/优先级/目标，之后仍走同一套 revision 与校验。
 */
public final class PathRuleStore extends SavedData {
    private static final String DATA_NAME = "informationera_path_rules";
    private static final String TAG_VERSION = "version";
    private static final String TAG_CHIPS = "chips";
    private static final String TAG_LEGACY_PLAYERS = "players";
    /** 5：芯片/储存卡/其它磁盘各自独立容器，规则只保存可移植名称链；旧 4 数据保留迁移。 */
    private static final int FORMAT_VERSION = 5;
    private static final String TAG_CONTAINERS = "containers";

    /** 每枚芯片除特殊规则与根兜底外的用户规则上限。 */
    public static final int MAX_RULES = 16;
    public static final int MAX_PRIORITY = 10000;
    /** 特殊规则固定优先级：低于所有合法用户优先级，高于根兜底。 */
    public static final int SPECIAL_PRIORITY = -MAX_PRIORITY;
    /** 根目录兜底规则的固定优先级：低于任何合法用户优先级与特殊规则，保证永远最后评估。 */
    public static final int ROOT_PRIORITY = -MAX_PRIORITY - 1;
    /** 单条规则快照的编码长度上限，同时约束网络回包大小。 */
    public static final int MAX_ENCODED_TEMPLATE = 4096;
    /** 一枚芯片全部规则在存储/回包里的总字符预算；远低于网络单字符串 32767 上限。 */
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

    /** 特殊规则的固定模板；实际路由不使用模板条件，但线上/存档仍要求一个显式条件。 */
    private static final PathRuleTemplate SPECIAL_TEMPLATE = new PathRuleTemplate(
            "Auto categorization", "*", Set.of(), Set.of(), Set.of(), Set.of(), false, false);

    /** 服务端下发给客户端的一枚芯片完整状态。 */
    public record ChipState(UUID chipId, boolean initialized, String initMode,
                            boolean specialUseAutoCategorizationFolder,
                            boolean automatic, boolean autoCreateFolders, int revision, List<PathRule> rules) {
        public ChipState {
            initMode = initMode == null ? "" : initMode;
            rules = rules == null ? List.of() : List.copyOf(rules);
        }
    }

    /** 一个独立规则容器：芯片工作区、某张储存卡或某块槽位磁盘。 */
    private static final class ContainerRules {
        private boolean chip;
        private boolean initialized;
        private String initMode = "";
        private boolean specialUseAutoCategorizationFolder;
        private boolean automatic;
        private boolean autoCreateFolders = true;
        private int revision;
        private int sequence;
        private List<PathRule> rules = List.of();
    }

    /** 下发给客户端的完整容器快照。 */
    public record ContainerState(String key, boolean chip, boolean initialized, String initMode,
                                 boolean specialUseAutoCategorizationFolder, boolean automatic,
                                 boolean autoCreateFolders, int revision, List<PathRule> rules) {
        public ContainerState {
            key = key == null ? "" : key;
            initMode = initMode == null ? "" : initMode;
            rules = rules == null ? List.of() : List.copyOf(rules);
        }
    }

    private static final class ChipRules {
        private boolean initialized;
        private String initMode = "";
        private boolean specialUseAutoCategorizationFolder;
        private boolean automatic;
        private boolean autoCreateFolders = true;
        private int revision;
        private int sequence;
        private List<PathRule> rules = List.of();
    }

    /** 旧存档按玩家 uuid 保存的规则；只读，迁移到第一枚被该玩家使用的芯片。 */
    private static final class LegacyRules {
        private boolean automatic;
        private String rootDestination = DiskFolder.ROOT_ID;
        private List<String> rootPath = List.of();
        private int sequence;
        private List<PathRule> rules = List.of();
    }

    private final Map<UUID, ChipRules> chips = new HashMap<>();
    private final Map<String, ContainerRules> containers = new HashMap<>();
    private final Map<UUID, LegacyRules> legacy = new HashMap<>();

    public static PathRuleStore get(net.minecraft.server.MinecraftServer server) {
        if (server == null || server.overworld() == null) return null;
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(PathRuleStore::new, PathRuleStore::load), DATA_NAME);
    }

    public static PathRuleTemplate rootTemplate() {
        return ROOT_TEMPLATE;
    }

    public static PathRuleTemplate specialTemplate() {
        return SPECIAL_TEMPLATE;
    }

    public static PathRule rootRule(String destination, List<String> path) {
        return rootRule(DiskId.CARD.wire(), destination, path);
    }

    public static PathRule rootRule(String diskId, String destination, List<String> path) {
        String disk = normalizeDisk(diskId);
        if (disk == null) {
            disk = DiskId.CARD.wire();
        }
        return new PathRule(PathRule.ROOT_ID, ROOT_TEMPLATE,
                destination == null || destination.isBlank() ? DiskFolder.ROOT_ID : destination,
                ROOT_PRIORITY, true, null, path, disk);
    }

    public static PathRule specialRule(String mode, boolean enabled) {
        return specialRule(mode, enabled, false);
    }

    public static PathRule specialRule(String mode, boolean enabled, boolean useAutoCategorizationFolder) {
        return specialRule(DiskId.CARD.wire(), mode, enabled, useAutoCategorizationFolder);
    }

    public static PathRule specialRule(String diskId, String mode, boolean enabled,
                                       boolean useAutoCategorizationFolder) {
        String disk = normalizeDisk(diskId);
        if (disk == null) {
            disk = DiskId.CARD.wire();
        }
        return new PathRule(PathRule.SPECIAL_ID, SPECIAL_TEMPLATE, DiskFolder.ROOT_ID,
                SPECIAL_PRIORITY, enabled, new PathRuleSpecial(mode, useAutoCategorizationFolder),
                List.of(), disk);
    }

    /** 可移植根兜底规则：目标只保存相对执行磁盘根的名称链。 */
    public static PathRule portableRootRule(List<String> path) {
        List<String> safe = PathRulePath.sanitize(path);
        if (safe == null) {
            safe = List.of();
        }
        return new PathRule(PathRule.ROOT_ID, ROOT_TEMPLATE, PathRulePath.canonical(safe),
                ROOT_PRIORITY, true, null, safe, "");
    }

    /** 可移植特殊规则：分类树固定相对执行磁盘根。 */
    public static PathRule portableSpecialRule(String mode, boolean enabled,
                                               boolean useAutoCategorizationFolder) {
        return new PathRule(PathRule.SPECIAL_ID, SPECIAL_TEMPLATE, "/", SPECIAL_PRIORITY, enabled,
                new PathRuleSpecial(mode, useAutoCategorizationFolder), List.of(), "");
    }

    /** 可移植普通规则。 */
    public static PathRule portableUserRule(String id, PathRuleTemplate template, List<String> path,
                                            int priority, boolean enabled) {
        List<String> safe = PathRulePath.sanitize(path);
        if (safe == null) {
            safe = List.of();
        }
        return new PathRule(id, template, PathRulePath.canonical(safe), priority, enabled, null,
                safe, "");
    }

    public static PathRule specialRule(PathRuleSpecial special, boolean enabled) {
        return special == null
                ? specialRule("", enabled, false)
                : specialRule(special.mode(), enabled, special.useAutoCategorizationFolder());
    }

    private static String normalizeDisk(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        DiskId parsed = DiskId.parse(raw);
        return parsed == null ? null : parsed.wire();
    }

    // ---------------------------------------------------------------- 查询

    public boolean initialized(UUID chipId) {
        ChipRules rules = chips.get(chipId);
        return rules != null && rules.initialized;
    }

    public String initMode(UUID chipId) {
        ChipRules rules = chips.get(chipId);
        return rules == null ? "" : rules.initMode;
    }

    public boolean specialUseAutoCategorizationFolder(UUID chipId) {
        ChipRules rules = chips.get(chipId);
        return rules != null && rules.specialUseAutoCategorizationFolder;
    }

    public boolean automatic(UUID chipId) {
        ChipRules rules = chips.get(chipId);
        return rules != null && rules.automatic;
    }

    public boolean autoCreateFolders(UUID chipId) {
        ChipRules rules = chips.get(chipId);
        return rules == null || rules.autoCreateFolders;
    }

    public int revision(UUID chipId) {
        ChipRules rules = chips.get(chipId);
        return rules == null ? 0 : rules.revision;
    }

    /** 完整规则集：用户规则按优先级降序，特殊规则（若已初始化）随后，根兜底永远最后。 */
    public List<PathRule> rules(UUID chipId) {
        ChipRules rules = chips.get(chipId);
        return rules == null ? List.of(rootRule(DiskFolder.ROOT_ID, List.of())) : List.copyOf(rules.rules);
    }

    public ChipState state(UUID chipId) {
        ChipRules rules = chips.get(chipId);
        if (rules == null) {
            return new ChipState(chipId, false, "", false, false, true, 0,
                    List.of(rootRule(DiskFolder.ROOT_ID, List.of())));
        }
        return new ChipState(chipId, rules.initialized, rules.initMode,
                rules.specialUseAutoCategorizationFolder, rules.automatic,
                rules.autoCreateFolders, rules.revision, rules.rules);
    }

    /** 兼容旧调用：初始化时分类树直接位于磁盘根。 */
    public boolean initializeChip(UUID chipId, String mode) {
        return initializeChip(chipId, mode, false);
    }

    /**
     * 初始化特殊规则；同一芯片重复调用是幂等的，不会产生第二条特殊规则，也不会用重试参数
     * 改写已经确认过的分类方式或分类树基准。
     */
    public boolean initializeChip(UUID chipId, String mode, boolean useAutoCategorizationFolder) {
        if (chipId == null || !PathRuleSpecial.isValid(mode)) {
            return false;
        }
        ChipRules chip = chips.computeIfAbsent(chipId, ignored -> new ChipRules());
        if (chip.initialized) {
            return true;
        }
        chip.initialized = true;
        chip.initMode = PathRuleSpecial.normalize(mode);
        chip.specialUseAutoCategorizationFolder = useAutoCategorizationFolder;
        chip.rules = budgeted(insertSpecial(rebuild(chip, userRules(chip.rules), rootOf(chip.rules)),
                specialRule(chip.initMode, true, chip.specialUseAutoCategorizationFolder)));
        chip.revision = bump(chip.revision);
        setDirty();
        return true;
    }

    /**
     * 把旧存档中该玩家的规则迁到一枚还没有配置的芯片上；只迁移一次，之后其它芯片保持独立。
     */
    public void migrateLegacy(UUID chipId, UUID playerId) {
        if (chipId == null || playerId == null || chips.containsKey(chipId)) {
            return;
        }
        LegacyRules old = legacy.get(playerId);
        if (old == null) {
            return;
        }
        ChipRules chip = new ChipRules();
        chip.initialized = false;
        chip.automatic = old.automatic;
        chip.autoCreateFolders = true;
        chip.sequence = old.sequence;
        chip.revision = 0;
        PathRule oldRoot = old.rules.stream().filter(PathRule::isRoot).findFirst().orElse(null);
        PathRule root = oldRoot == null
                ? rootRule(old.rootDestination, old.rootPath)
                : oldRoot.withDestination(old.rootDestination,
                        oldRoot.destinationPath().isEmpty() ? old.rootPath : oldRoot.destinationPath());
        chip.rules = budgeted(rebuild(chip, old.rules.stream()
                .filter(rule -> !rule.isRoot() && !rule.isSpecial())
                .toList(), root));
        chips.put(chipId, chip);
        legacy.remove(playerId);
        setDirty();
    }

    /** 磁盘可用时补齐旧规则缺失的恢复路径；id 仍有效的规则保持原 id。 */
    public boolean fillPaths(UUID chipId, PlayerDisk disk) {
        return fillPaths(chipId, diskId -> DiskId.CARD.wire().equals(diskId) ? disk : null);
    }

    /** 按每条规则绑定的磁盘补齐恢复路径；绑定盘当前不可用时保持原样，不重定向。 */
    public boolean fillPaths(UUID chipId, Function<String, PlayerDisk> disks) {
        ChipRules chip = chips.get(chipId);
        if (chip == null || disks == null) {
            return false;
        }
        List<PathRule> filled = new ArrayList<>(chip.rules.size());
        boolean changed = false;
        for (PathRule rule : chip.rules) {
            if (rule.isSpecial()) {
                filled.add(rule);
                continue;
            }
            PlayerDisk disk = disks.apply(rule.diskId());
            if (disk == null) {
                filled.add(rule);
                continue;
            }
            String destination = rule.destination();
            if (!DiskFolder.ROOT_ID.equals(destination) && isUsableFolder(disk, destination)) {
                List<String> path = PathRulePath.pathOf(disk, destination);
                if (path != null && !path.equals(rule.destinationPath())) {
                    filled.add(rule.withDestination(destination, path));
                    changed = true;
                    continue;
                }
            }
            filled.add(rule);
        }
        if (changed) {
            chip.rules = List.copyOf(filled);
            setDirty();
        }
        return changed;
    }

    // ---------------------------------------------------------------- 独立规则容器

    /** 读取容器快照；旧芯片数据在没有新容器时按可移植路径迁移一次。 */
    public ContainerState containerState(String key) {
        RuleContainerKey.Parsed parsed = RuleContainerKey.parse(key);
        if (parsed == null) {
            return emptyContainerState(key, false);
        }
        ContainerRules container = containers.get(parsed.key());
        if (container == null && parsed.kind() == RuleContainerKey.Kind.CHIP) {
            migrateChipContainer(parsed.key(), null);
            container = containers.get(parsed.key());
        }
        if (container == null) {
            return emptyContainerState(parsed.key(), parsed.kind() != RuleContainerKey.Kind.CHIP);
        }
        return new ContainerState(parsed.key(), container.chip, container.initialized,
                container.initMode, container.specialUseAutoCategorizationFolder,
                container.automatic, container.autoCreateFolders, container.revision,
                container.rules);
    }

    public boolean hasContainer(String key) {
        RuleContainerKey.Parsed parsed = RuleContainerKey.parse(key);
        return parsed != null && containers.containsKey(parsed.key());
    }

    public int containerRevision(String key) {
        return containerState(key).revision();
    }

    public List<PathRule> containerRules(String key) {
        return containerState(key).rules();
    }

    public boolean containerAutomatic(String key) {
        return containerState(key).automatic();
    }

    public boolean containerAutoCreateFolders(String key) {
        return containerState(key).autoCreateFolders();
    }

    public boolean containerInitialized(String key) {
        return containerState(key).initialized();
    }

    /** 初始化芯片容器；磁盘容器不需要初始化，重复调用幂等。 */
    public boolean initializeContainer(String key, String mode, boolean useAutoCategorizationFolder) {
        RuleContainerKey.Parsed parsed = RuleContainerKey.parse(key);
        if (parsed == null || parsed.kind() != RuleContainerKey.Kind.CHIP
                || !PathRuleSpecial.isValid(mode)) {
            return false;
        }
        ContainerRules container = containers.computeIfAbsent(parsed.key(), ignored -> newContainer(true));
        if (container.initialized) {
            return true;
        }
        container.initialized = true;
        container.initMode = PathRuleSpecial.normalize(mode);
        container.specialUseAutoCategorizationFolder = useAutoCategorizationFolder;
        container.rules = List.of(portableSpecialRule(container.initMode, true,
                useAutoCategorizationFolder), portableRootRule(List.of()));
        container.revision = bump(container.revision);
        setDirty();
        return true;
    }

    /**
     * 保存任意容器的整份规则集。
     *
     * <p>{@code sourceKey} 与 {@code targetKey} 不同表示跨容器另存：目标容器重新分配全部
     * 用户规则 id，绝不会复用源容器 id；相同时才按目标容器的已知 id 严格校验。目标 revision
     * 独立校验，源 revision 不参与目标提交。
     */
    public boolean saveContainer(String targetKey, String sourceKey, int baseRevision,
                                 boolean enabled, boolean autoCreateFolders, List<String> rootPath,
                                 boolean specialEnabled, String specialMode, Boolean specialAutoCategorization,
                                 List<PathRule> incoming) {
        RuleContainerKey.Parsed target = RuleContainerKey.parse(targetKey);
        RuleContainerKey.Parsed source = RuleContainerKey.parse(sourceKey);
        if (target == null || source == null || incoming == null) {
            return false;
        }
        String targetId = target.key();
        boolean existed = containers.containsKey(targetId);
        ContainerRules container = containers.computeIfAbsent(targetId,
                ignored -> newContainer(target.kind() == RuleContainerKey.Kind.CHIP));
        if (container.chip && !container.initialized) {
            // 空白芯片必须走初始化流程；不能借另存把未初始化的芯片变成已初始化。
            if (!existed) {
                containers.remove(targetId);
            }
            return false;
        }
        if (baseRevision != container.revision) {
            if (!existed) {
                containers.remove(targetId);
            }
            return false;
        }
        boolean sameContainer = targetId.equals(source.key());
        Set<String> known = sameContainer ? knownPortableIds(container) : Set.of();
        List<PathRule> accepted = validatePortableRules(incoming, known, sameContainer);
        if (accepted == null) {
            if (!existed) {
                containers.remove(targetId);
            }
            return false;
        }
        List<String> safeRoot = PathRulePath.sanitize(rootPath);
        if (safeRoot == null) {
            if (!existed) {
                containers.remove(targetId);
            }
            return false;
        }
        List<PathRule> assigned = new ArrayList<>(accepted.size());
        for (PathRule rule : accepted) {
            String id;
            if (sameContainer && !rule.id().isBlank()) {
                id = rule.id();
            } else {
                id = nextPortableId(container, knownPortableIds(container));
            }
            assigned.add(portableUserRule(id, rule.template(), rule.destinationPath(),
                    rule.priority(), rule.enabled()));
        }
        assigned.sort(Comparator.comparingInt(PathRule::priority).reversed());
        PathRule existingSpecial = specialOf(container.rules);
        String requestedMode = specialMode == null ? "" : PathRuleSpecial.normalize(specialMode);
        if (specialMode != null && !specialMode.isBlank() && requestedMode.isEmpty()) {
            if (!existed) {
                containers.remove(targetId);
            }
            return false;
        }
        String mode = !requestedMode.isEmpty() ? requestedMode
                : existingSpecial != null && existingSpecial.special() != null
                        ? existingSpecial.special().mode() : container.initMode;
        boolean specialAuto = specialAutoCategorization != null
                ? specialAutoCategorization
                : existingSpecial != null && existingSpecial.special() != null
                        ? existingSpecial.special().useAutoCategorizationFolder()
                        : container.specialUseAutoCategorizationFolder;
        List<PathRule> rebuilt = new ArrayList<>(assigned.size() + 2);
        rebuilt.addAll(assigned);
        if (!mode.isEmpty()) {
            rebuilt.add(portableSpecialRule(mode, specialEnabled, specialAuto));
        }
        rebuilt.add(portableRootRule(safeRoot));
        if (!fitsBudget(rebuilt)) {
            if (!existed) {
                containers.remove(targetId);
            }
            return false;
        }
        container.chip = target.kind() == RuleContainerKey.Kind.CHIP;
        container.initialized = true;
        container.initMode = mode;
        container.specialUseAutoCategorizationFolder = specialAuto;
        container.automatic = enabled;
        container.autoCreateFolders = autoCreateFolders;
        container.rules = List.copyOf(rebuilt);
        container.revision = existed ? bump(container.revision) : 1;
        setDirty();
        return true;
    }

    /** 从旧芯片数据迁移出容器；有磁盘可用时先补齐旧 folderId 对应的名称链。 */
    public boolean migrateChipContainer(String key, Function<String, PlayerDisk> disks) {
        RuleContainerKey.Parsed parsed = RuleContainerKey.parse(key);
        if (parsed == null || parsed.kind() != RuleContainerKey.Kind.CHIP
                || containers.containsKey(parsed.key())) {
            return false;
        }
        ChipRules chip = chips.get(parsed.uuid());
        if (chip == null) {
            return false;
        }
        if (disks != null) {
            fillPaths(parsed.uuid(), disks);
        }
        containers.put(parsed.key(), portableFromChip(chip));
        setDirty();
        return true;
    }

    /** 把旧 v4 芯片规则转换为可移植规则；无法证明名称链的非根目标会被禁用，绝不静默改成根。 */
    private static ContainerRules portableFromChip(ChipRules chip) {
        ContainerRules container = newContainer(true);
        container.initialized = chip.initialized;
        container.initMode = chip.initMode;
        container.specialUseAutoCategorizationFolder = chip.specialUseAutoCategorizationFolder;
        container.automatic = chip.automatic;
        container.autoCreateFolders = chip.autoCreateFolders;
        container.revision = chip.revision;
        container.sequence = chip.sequence;
        List<PathRule> portable = new ArrayList<>();
        PathRule oldRoot = rootOf(chip.rules);
        List<String> rootPath = PathRulePath.sanitize(oldRoot.destinationPath());
        if (rootPath == null) {
            rootPath = List.of();
        }
        if (rootPath.isEmpty() && !isRootDestination(oldRoot.destination())) {
            // 旧目标只有 folderId、没有名称链：无法安全迁移，关闭自动整理让玩家先确认。
            container.automatic = false;
        }
        for (PathRule rule : userRules(chip.rules)) {
            List<String> path = PathRulePath.sanitize(rule.destinationPath());
            boolean enabled = rule.enabled();
            if (path == null || (path.isEmpty() && !isRootDestination(rule.destination()))) {
                path = List.of();
                enabled = false;
            }
            portable.add(portableUserRule(rule.id(), rule.template(), path,
                    rule.priority(), enabled));
        }
        portable.add(portableRootRule(rootPath));
        PathRule special = specialOf(chip.rules);
        if (special != null && special.special() != null) {
            portable.add(portableSpecialRule(special.special().mode(), special.enabled(),
                    special.special().useAutoCategorizationFolder()));
            container.initMode = special.special().mode();
            container.specialUseAutoCategorizationFolder =
                    special.special().useAutoCategorizationFolder();
        } else if (container.initialized && !container.initMode.isEmpty()) {
            portable.add(portableSpecialRule(container.initMode, true,
                    container.specialUseAutoCategorizationFolder));
        }
        container.rules = List.copyOf(portable);
        return container;
    }

    private static boolean isRootDestination(String destination) {
        return destination == null || destination.isBlank()
                || DiskFolder.ROOT_ID.equals(destination) || "/".equals(destination);
    }

    private static ContainerRules newContainer(boolean chip) {
        ContainerRules container = new ContainerRules();
        container.chip = chip;
        container.initialized = !chip;
        container.rules = List.of(portableRootRule(List.of()));
        return container;
    }

    private static ContainerState emptyContainerState(String key, boolean initialized) {
        return new ContainerState(key, !initialized, initialized, "", false, false, true, 0,
                List.of(portableRootRule(List.of())));
    }

    private static List<PathRule> validatePortableRules(List<PathRule> incoming, Set<String> known,
                                                       boolean requireKnownIds) {
        if (incoming.size() > MAX_RULES) {
            return null;
        }
        List<PathRule> accepted = new ArrayList<>(incoming.size());
        Set<String> seen = new HashSet<>();
        for (PathRule rule : incoming) {
            if (rule == null || rule.template() == null || rule.isRoot() || rule.isSpecial()) {
                return null;
            }
            PathRuleTemplate template = rule.template();
            if (template.name.isBlank() || !template.hasCondition()
                    || template.encode().length() > MAX_ENCODED_TEMPLATE
                    || rule.priority() < -MAX_PRIORITY || rule.priority() > MAX_PRIORITY) {
                return null;
            }
            List<String> path = PathRulePath.sanitize(rule.destinationPath());
            if (path == null) {
                return null;
            }
            String id = rule.id() == null ? "" : rule.id().trim();
            if (!id.isEmpty()) {
                if (!id.matches(PathRule.ID_PATTERN) || PathRule.ROOT_ID.equals(id)
                        || PathRule.SPECIAL_ID.equals(id) || !seen.add(id)) {
                    return null;
                }
                if (requireKnownIds && !known.contains(id)) {
                    return null;
                }
            }
            accepted.add(portableUserRule(id, template, path, rule.priority(), rule.enabled()));
        }
        return accepted;
    }

    private static Set<String> knownPortableIds(ContainerRules container) {
        Set<String> ids = new HashSet<>();
        for (PathRule rule : container.rules) {
            if (rule != null && !rule.isRoot() && !rule.isSpecial() && !rule.id().isBlank()) {
                ids.add(rule.id());
            }
        }
        return ids;
    }

    private static String nextPortableId(ContainerRules container, Set<String> known) {
        int sequence = container.sequence;
        String id;
        do {
            sequence++;
            id = "r" + sequence;
        } while ((known.contains(id) || PathRule.SPECIAL_ID.equals(id)) && sequence < MAX_REVISION);
        container.sequence = sequence;
        return id;
    }

    // ---------------------------------------------------------------- 保存

    /**
     * 保存一枚芯片的整份快照。
     *
     * <p>目标文件夹仍存在时用磁盘现状校准 id/名称链；已经删除但名称链安全的目标也允许保存，
     * 由执行阶段按自动建目录开关决定重建或让规则安全失败。
     *
     * @param disk              当前设备里储存卡对应的磁盘
     * @param rootDestination   根兜底目标文件夹 id
     * @param rootPath          根兜底目标的恢复名称链
     * @param specialEnabled    特殊规则是否启用（条件/目标/优先级不可由客户端改）
     */
    public boolean update(UUID chipId, PlayerDisk disk, boolean enabled, boolean autoCreateFolders,
                          int baseRevision, String rootDestination, List<String> rootPath,
                          boolean specialEnabled, List<PathRule> incoming) {
        return update(chipId, disk, enabled, autoCreateFolders, baseRevision, rootDestination, rootPath,
                specialEnabled, null, null, incoming);
    }

    public boolean update(UUID chipId, PlayerDisk disk, boolean enabled, boolean autoCreateFolders,
                          int baseRevision, String rootDestination, List<String> rootPath,
                          boolean specialEnabled, String specialMode,
                          Boolean specialUseAutoCategorization, List<PathRule> incoming) {
        return update(chipId, diskId -> DiskId.CARD.wire().equals(diskId) ? disk : null,
                enabled, autoCreateFolders, baseRevision, DiskId.CARD.wire(), rootDestination, rootPath,
                specialEnabled, specialMode, specialUseAutoCategorization, null, incoming);
    }

    /**
     * 保存整份快照，规则目标按各自绑定的磁盘解析。
     *
     * @param disks                        磁盘身份 -> 当前可用的磁盘；不可用时返回 null
     * @param rootDiskId                   根兜底绑定磁盘
     * @param specialDiskId                特殊规则绑定磁盘；null 表示保留服务端当前值
     */
    public boolean update(UUID chipId, Function<String, PlayerDisk> disks, boolean enabled,
                          boolean autoCreateFolders, int baseRevision, String rootDiskId,
                          String rootDestination, List<String> rootPath, boolean specialEnabled,
                          String specialMode, Boolean specialUseAutoCategorization,
                          String specialDiskId, List<PathRule> incoming) {
        if (chipId == null || disks == null || incoming == null) {
            return false;
        }
        String requestedMode = specialMode == null ? "" : PathRuleSpecial.normalize(specialMode);
        if (specialMode != null && requestedMode.isEmpty()) {
            return false;
        }
        ChipRules chip = chips.get(chipId);
        if (chip == null || !chip.initialized) {
            return false;
        }
        if (baseRevision != chip.revision) {
            // 面板基于旧快照：整份拒绝，客户端保留草稿并提示重新载入，不做“猜意图”的合并。
            return false;
        }
        DiskTargetResolver resolver = (diskId, destination, path) ->
                resolveTarget(disks.apply(diskId), destination, path);
        List<PathRule> accepted = validateRules(incoming, knownIds(chip), resolver);
        if (accepted == null) {
            return false;
        }
        String rootDisk;
        if (rootDiskId == null || rootDiskId.isBlank()) {
            rootDisk = DiskId.CARD.wire();
        } else {
            rootDisk = normalizeDisk(rootDiskId);
            if (rootDisk == null) {
                // 非法磁盘身份直接拒绝，不能把根兜底悄悄改绑到储存卡。
                return false;
            }
        }
        PathRulePath.Target rootTarget = resolver.resolve(rootDisk, rootDestination, rootPath);
        if (rootTarget == null) {
            // 根兜底永久存在：目标无效时回到同一绑定磁盘的根，绝不改绑到别的盘。
            rootTarget = new PathRulePath.Target(DiskFolder.ROOT_ID, List.of());
        }
        PathRule root = new PathRule(PathRule.ROOT_ID, ROOT_TEMPLATE, rootTarget.folderId(),
                ROOT_PRIORITY, true, null, rootTarget.path(), rootDisk);
        List<PathRule> assigned = new ArrayList<>(accepted.size() + 2);
        for (PathRule rule : accepted) {
            String id = rule.id().isBlank() ? nextRuleId(chip) : rule.id();
            assigned.add(new PathRule(id, rule.template(), rule.destination(),
                    rule.priority(), rule.enabled(), null, rule.destinationPath(), rule.diskId()));
        }
        assigned.sort(Comparator.comparingInt(PathRule::priority).reversed());
        PathRule existingSpecial = specialOf(chip.rules);
        boolean nextAutoFolder = specialUseAutoCategorization != null
                ? specialUseAutoCategorization
                : existingSpecial != null
                        ? existingSpecial.special().useAutoCategorizationFolder()
                        : chip.specialUseAutoCategorizationFolder;
        String nextMode = requestedMode.isEmpty()
                ? existingSpecial != null ? existingSpecial.special().mode() : chip.initMode
                : requestedMode;
        if (nextMode.isEmpty()) {
            return false;
        }
        String nextSpecialDisk = specialDiskId == null
                ? existingSpecial != null ? existingSpecial.diskId() : DiskId.CARD.wire()
                : normalizeDisk(specialDiskId);
        if (nextSpecialDisk == null) {
            return false;
        }
        PathRule special = specialRule(nextSpecialDisk, nextMode, specialEnabled, nextAutoFolder);
        List<PathRule> rebuilt = rebuild(chip, assigned, root);
        rebuilt = insertSpecial(rebuilt, special);
        if (!fitsBudget(rebuilt)) {
            return false;
        }
        chip.rules = List.copyOf(rebuilt);
        chip.initMode = nextMode;
        chip.specialUseAutoCategorizationFolder = nextAutoFolder;
        chip.automatic = enabled;
        chip.autoCreateFolders = autoCreateFolders;
        chip.revision = bump(chip.revision);
        setDirty();
        return true;
    }

    /**
     * 校验并规范化一批用户规则；任一条不合法就整批拒绝，避免客户端看到「部分保存」的歧义。
     *
     * <p>只校验结构与语义，不分配 id：新增规则允许空 id，已有规则必须使用当前集合里的 id。
     * 根/特殊规则不允许出现在提交列表里（它们由服务端单独维护）。
     */
    static List<PathRule> validateRules(List<PathRule> incoming, Set<String> knownIds, TargetResolver resolver) {
        if (resolver == null) {
            return null;
        }
        return validateRules(incoming, knownIds, (diskId, destination, path) ->
                resolver.resolve(destination, path));
    }

    static List<PathRule> validateRules(List<PathRule> incoming, Set<String> knownIds,
                                        DiskTargetResolver resolver) {
        if (incoming == null || incoming.size() > MAX_RULES || knownIds == null || resolver == null) {
            return null;
        }
        List<PathRule> accepted = new ArrayList<>(incoming.size());
        Set<String> seen = new LinkedHashSet<>();
        for (PathRule rule : incoming) {
            if (rule == null || rule.template() == null || rule.isSpecial()) {
                return null;
            }
            if (rule.isRoot()) {
                return null;
            }
            String id = rule.id();
            if (!id.isEmpty()) {
                if (!id.matches(PathRule.ID_PATTERN) || PathRule.SPECIAL_ID.equals(id)
                        || !knownIds.contains(id) || !seen.add(id)) {
                    return null;
                }
            }
            String diskId = normalizeDisk(rule.diskId());
            if (diskId == null) {
                return null;
            }
            PathRuleTemplate template = rule.template();
            if (template.name.isBlank() || !template.hasCondition()) {
                return null;
            }
            if (template.encode().length() > MAX_ENCODED_TEMPLATE) {
                return null;
            }
            if (rule.priority() < -MAX_PRIORITY || rule.priority() > MAX_PRIORITY) {
                return null;
            }
            PathRulePath.Target target = resolver.resolve(diskId, rule.destination(), rule.destinationPath());
            if (target == null || target.folderId().isEmpty()) {
                return null;
            }
            accepted.add(new PathRule(id, template, target.folderId(), rule.priority(), rule.enabled(),
                    null, target.path(), diskId));
        }
        return accepted;
    }

    @FunctionalInterface
    interface TargetResolver {
        PathRulePath.Target resolve(String destination, List<String> path);
    }

    @FunctionalInterface
    interface DiskTargetResolver {
        PathRulePath.Target resolve(String diskId, String destination, List<String> path);
    }

    /**
     * 目标决议：id 有效时以磁盘现状为准；id 缺失时保留安全的名称链，由执行阶段决定是否重建。
     * 已存在但位于回收站树/是文件的目标直接拒绝。
     */
    static PathRulePath.Target resolveTarget(PlayerDisk disk, String destination, List<String> path) {
        if (disk == null) {
            return null;
        }
        String id = normalizeFolderId(destination);
        if (id == null || id.isEmpty()) {
            return null;
        }
        if (!id.isEmpty() && isUsableFolder(disk, id)) {
            List<String> canonical = PathRulePath.pathOf(disk, id);
            return canonical == null ? null : new PathRulePath.Target(id, canonical);
        }
        if (!id.isEmpty() && disk.isFolder(id)) {
            // 目标确实存在但位于回收站树里：绝不再按名称链重建到别处。
            return null;
        }
        if (!id.isEmpty() && disk.exists(id)) {
            // 目标是文件而不是文件夹：不作为自动入库目标。
            return null;
        }
        if (id.equals(DiskFolder.RECYCLE_ID) || id.equals(DiskFolder.HOST_ID)) {
            return null;
        }
        // 目标当前不存在时仍接受安全的名称链：自动建目录只在执行时决定是否创建；
        // 关闭时该规则会安全失败并保留物品，而不是阻止玩家保存其它规则。
        List<String> safe = PathRulePath.sanitize(path);
        if (safe == null || safe.isEmpty()) {
            return null;
        }
        return new PathRulePath.Target(id, safe);
    }

    private static String normalizeFolderId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return sanitizePath(raw);
    }

    // ---------------------------------------------------------------- 内部规则集合

    private static List<PathRule> rebuild(ChipRules chip, List<PathRule> users, PathRule root) {
        List<PathRule> out = new ArrayList<>(users.size() + 2);
        out.addAll(users);
        out.sort(Comparator.comparingInt(PathRule::priority).reversed());
        PathRule special = specialOf(chip.rules);
        if (special != null) {
            out.add(special);
        }
        out.add(root == null ? rootRule(DiskFolder.ROOT_ID, List.of()) : root);
        return out;
    }

    private static List<PathRule> insertSpecial(List<PathRule> rules, PathRule special) {
        List<PathRule> out = new ArrayList<>(rules.size() + 1);
        PathRule root = null;
        for (PathRule rule : rules) {
            if (rule.isRoot()) {
                root = rule;
            } else if (!rule.isSpecial()) {
                out.add(rule);
            }
        }
        out.add(special);
        out.add(root == null ? rootRule(DiskFolder.ROOT_ID, List.of()) : root);
        return out;
    }

    private static List<PathRule> userRules(List<PathRule> rules) {
        List<PathRule> users = new ArrayList<>();
        if (rules != null) {
            for (PathRule rule : rules) {
                if (rule != null && !rule.isRoot() && !rule.isSpecial()) {
                    users.add(rule);
                }
            }
        }
        return users;
    }

    private static PathRule rootOf(List<PathRule> rules) {
        if (rules != null) {
            for (PathRule rule : rules) {
                if (rule.isRoot()) {
                    return rule;
                }
            }
        }
        return rootRule(DiskFolder.ROOT_ID, List.of());
    }

    private static PathRule specialOf(List<PathRule> rules) {
        if (rules != null) {
            for (PathRule rule : rules) {
                if (rule.isSpecial()) {
                    return rule;
                }
            }
        }
        return null;
    }

    private Set<String> knownIds(ChipRules chip) {
        Set<String> ids = new HashSet<>();
        for (PathRule rule : chip.rules) {
            if (!rule.isRoot() && !rule.isSpecial() && !rule.id().isBlank()) {
                ids.add(rule.id());
            }
        }
        return ids;
    }

    /** 顺序生成 {@code r1}、{@code r2}…；持久化序号，删除规则后也不会复用旧 id。 */
    private String nextRuleId(ChipRules chip) {
        int sequence = chip.sequence;
        String id;
        Set<String> taken = knownIds(chip);
        do {
            sequence++;
            id = "r" + sequence;
        } while ((taken.contains(id) || PathRule.SPECIAL_ID.equals(id)) && sequence < MAX_REVISION);
        chip.sequence = sequence;
        return id;
    }

    private static int bump(int revision) {
        return revision >= MAX_REVISION ? 1 : revision + 1;
    }

    public static boolean fitsBudget(List<PathRule> rules) {
        int total = 0;
        for (PathRule rule : rules) {
            total += ruleLine(rule).length() + 1;
            if (total > MAX_TOTAL_ENCODED_RULES) {
                return false;
            }
        }
        return true;
    }

    /** 保留固定的特殊/根规则，按原顺序尽量保留用户规则，保证回包永远不超预算。 */
    static List<PathRule> budgeted(List<PathRule> rules) {
        PathRule root = rootOf(rules);
        PathRule special = specialOf(rules);
        int total = ruleLine(root).length() + 1;
        if (special != null) {
            total += ruleLine(special).length() + 1;
        }
        List<PathRule> out = new ArrayList<>();
        for (PathRule rule : rules) {
            if (rule == null || rule.isRoot() || rule.isSpecial()) {
                continue;
            }
            int length = ruleLine(rule).length() + 1;
            if (total + length > MAX_TOTAL_ENCODED_RULES) {
                break;
            }
            total += length;
            out.add(rule);
        }
        if (special != null) {
            out.add(special);
        }
        out.add(root);
        return List.copyOf(out);
    }

    /** 一条规则在 DiskStatePacket 里的单行文本；字段顺序与客户端解析保持一致。 */
    static String ruleLine(PathRule rule) {
        return rule.id() + '\t' + (rule.enabled() ? "1" : "0") + '\t' + rule.priority()
                + '\t' + rule.destination()
                + '\t' + PathRulePath.encode(rule.destinationPath())
                + '\t' + (rule.isSpecial() ? rule.special().encode() : "")
                + '\t' + rule.template().encode()
                + '\t' + rule.diskId();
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

    // ---------------------------------------------------------------- 目标校验

    /**
     * 目标必须是磁盘里真实存在、且不在回收站树里的文件夹。
     *
     * <p>回收站内的文件夹仍在磁盘结构里（{@code isFolder} 为真），但往里入库的文件会随回收站
     * 一起被清掉，所以这里连同祖先链一起排除。
     */
    public static boolean isUsableFolder(PlayerDisk disk, String path) {
        if (disk == null || path == null || !disk.isFolder(path)) {
            return false;
        }
        String cursor = path;
        for (int depth = 0; depth <= DiskFolder.MAX_DEPTH && cursor != null && !cursor.isEmpty(); depth++) {
            if (DiskFolder.RECYCLE_ID.equals(cursor) || disk.isUnderRecycleBin(cursor)) {
                return false;
            }
            DiskFolder folder = disk.folder(cursor);
            if (folder == null) {
                return false;
            }
            if (DiskFolder.ROOT_ID.equals(cursor)) {
                return true;
            }
            cursor = folder.parentId();
        }
        return false;
    }

    /**
     * 规范化目标文件夹 id：{@code /} 与设备根 id 都表示根目录，其余只接受安全 id 段。
     * 回收站/玩家名虚拟目录不是合法目的地，会被显式拒绝。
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

    // ---------------------------------------------------------------- 持久化

    @Override
    public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        tag.putInt(TAG_VERSION, FORMAT_VERSION);
        CompoundTag all = new CompoundTag();
        for (Map.Entry<UUID, ChipRules> entry : chips.entrySet()) {
            UUID chipId = entry.getKey();
            ChipRules chip = entry.getValue();
            CompoundTag chipTag = new CompoundTag();
            chipTag.putBoolean("initialized", chip.initialized);
            chipTag.putString("initMode", chip.initMode);
            chipTag.putBoolean("specialAutoCategorization", chip.specialUseAutoCategorizationFolder);
            chipTag.putBoolean("automatic", chip.automatic);
            chipTag.putBoolean("autoCreate", chip.autoCreateFolders);
            chipTag.putInt("revision", chip.revision);
            chipTag.putInt("sequence", chip.sequence);
            int count = Math.min(MAX_RULES + 2, chip.rules.size());
            chipTag.putInt("count", count);
            for (int i = 0; i < count; i++) {
                PathRule r = chip.rules.get(i);
                CompoundTag item = new CompoundTag();
                item.putString("id", r.id());
                item.putBoolean("enabled", r.enabled());
                item.putString("template", r.template().encode());
                item.putString("destination", r.destination());
                item.putString("path", PathRulePath.encode(r.destinationPath()));
                item.putString("disk", r.diskId());
                if (r.isSpecial()) {
                    item.putString("special", r.special().encode());
                }
                item.putInt("priority", r.priority());
                chipTag.put("r" + i, item);
            }
            all.put(chipId.toString(), chipTag);
        }
        tag.put(TAG_CHIPS, all);
        CompoundTag containerTags = new CompoundTag();
        for (Map.Entry<String, ContainerRules> entry : containers.entrySet()) {
            ContainerRules container = entry.getValue();
            CompoundTag item = new CompoundTag();
            item.putBoolean("chip", container.chip);
            item.putBoolean("initialized", container.initialized);
            item.putString("initMode", container.initMode);
            item.putBoolean("specialAutoCategorization", container.specialUseAutoCategorizationFolder);
            item.putBoolean("automatic", container.automatic);
            item.putBoolean("autoCreate", container.autoCreateFolders);
            item.putInt("revision", container.revision);
            item.putInt("sequence", container.sequence);
            int count = Math.min(MAX_RULES + 2, container.rules.size());
            item.putInt("count", count);
            for (int i = 0; i < count; i++) {
                PathRule rule = container.rules.get(i);
                CompoundTag value = new CompoundTag();
                value.putString("id", rule.id());
                value.putBoolean("enabled", rule.enabled());
                value.putString("path", PathRulePath.encode(rule.destinationPath()));
                value.putString("template", rule.template().encode());
                value.putInt("priority", rule.priority());
                if (rule.isSpecial()) {
                    value.putString("special", rule.special().encode());
                }
                item.put("r" + i, value);
            }
            containerTags.put(entry.getKey(), item);
        }
        tag.put(TAG_CONTAINERS, containerTags);
        tag.put(TAG_LEGACY_PLAYERS, saveLegacy());
        return tag;
    }

    private CompoundTag saveLegacy() {
        CompoundTag all = new CompoundTag();
        for (Map.Entry<UUID, LegacyRules> entry : legacy.entrySet()) {
            UUID playerId = entry.getKey();
            LegacyRules old = entry.getValue();
            CompoundTag player = new CompoundTag();
            player.putBoolean("automatic", old.automatic);
            player.putInt("sequence", old.sequence);
            int count = Math.min(MAX_RULES + 1, old.rules.size());
            player.putInt("count", count);
            for (int i = 0; i < count; i++) {
                PathRule r = old.rules.get(i);
                CompoundTag item = new CompoundTag();
                item.putString("id", r.id());
                item.putBoolean("enabled", r.enabled());
                item.putString("template", r.template().encode());
                item.putString("destination", r.destination());
                item.putString("path", PathRulePath.encode(r.destinationPath()));
                item.putInt("priority", r.priority());
                player.put("r" + i, item);
            }
            all.put(playerId.toString(), player);
        }
        return all;
    }

    private static PathRuleStore load(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        PathRuleStore store = new PathRuleStore();
        CompoundTag chipTags = tag.getCompound(TAG_CHIPS);
        for (String key : chipTags.getAllKeys()) {
            UUID chipId = parseUuid(key);
            if (chipId == null) {
                continue;
            }
            try {
                store.chips.put(chipId, loadChip(chipTags.getCompound(key)));
            } catch (RuntimeException ignored) {
                // 单枚芯片坏数据只丢弃该芯片，不拖垮整个世界存档。
            }
        }
        CompoundTag containerTags = tag.getCompound(TAG_CONTAINERS);
        for (String key : containerTags.getAllKeys()) {
            if (RuleContainerKey.parse(key) == null) {
                continue;
            }
            try {
                store.containers.put(key, loadContainer(containerTags.getCompound(key)));
            } catch (RuntimeException ignored) {
                // 单个容器坏数据只丢弃该容器。
            }
        }
        CompoundTag legacyTags = tag.getCompound(TAG_LEGACY_PLAYERS);
        for (String key : legacyTags.getAllKeys()) {
            UUID playerId = parseUuid(key);
            if (playerId == null) {
                continue;
            }
            try {
                store.legacy.put(playerId, loadLegacy(legacyTags.getCompound(key)));
            } catch (RuntimeException ignored) {
                // 同上。
            }
        }
        return store;
    }

    private static ContainerRules loadContainer(CompoundTag tag) {
        ContainerRules container = new ContainerRules();
        container.chip = tag.getBoolean("chip");
        container.initialized = tag.getBoolean("initialized");
        container.initMode = PathRuleSpecial.normalize(tag.getString("initMode"));
        container.specialUseAutoCategorizationFolder = tag.getBoolean("specialAutoCategorization");
        container.automatic = tag.getBoolean("automatic");
        container.autoCreateFolders = !tag.contains("autoCreate") || tag.getBoolean("autoCreate");
        container.revision = clampRevision(tag.getInt("revision"));
        container.sequence = Math.max(0, tag.getInt("sequence"));
        int count = Math.min(MAX_RULES + 2, Math.max(0, tag.getInt("count")));
        List<PathRule> rules = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < count; i++) {
            CompoundTag item = tag.getCompound("r" + i);
            String id = item.getString("id");
            List<String> path = PathRulePath.decode(item.getString("path"));
            if (path == null) {
                continue;
            }
            PathRuleSpecial special = PathRuleSpecial.decode(item.getString("special"));
            if (special != null) {
                if (!PathRule.SPECIAL_ID.equals(id) || !PathRuleSpecial.isValid(special.mode())) {
                    continue;
                }
                rules.add(portableSpecialRule(special.mode(), item.getBoolean("enabled"),
                        special.useAutoCategorizationFolder()));
                continue;
            }
            if (PathRule.ROOT_ID.equals(id)) {
                rules.add(portableRootRule(path));
                continue;
            }
            PathRuleTemplate template = PathRuleTemplate.decode(item.getString("template"));
            if (template == null || !template.hasCondition() || template.name.isBlank()
                    || template.encode().length() > MAX_ENCODED_TEMPLATE) {
                continue;
            }
            int priority = item.getInt("priority");
            if (id.isBlank() || !id.matches(PathRule.ID_PATTERN) || PathRule.SPECIAL_ID.equals(id)
                    || !seen.add(id) || priority < -MAX_PRIORITY || priority > MAX_PRIORITY) {
                continue;
            }
            if (id.matches("r\\d+")) {
                try {
                    container.sequence = Math.max(container.sequence, Integer.parseInt(id.substring(1)));
                } catch (NumberFormatException ignored) {
                    // 超长 id 不会走到这里；保留当前序号即可。
                }
            }
            rules.add(portableUserRule(id, template, path, priority,
                    !item.contains("enabled") || item.getBoolean("enabled")));
        }
        List<PathRule> users = new ArrayList<>();
        PathRule root = null;
        PathRule special = null;
        for (PathRule rule : rules) {
            if (rule.isRoot()) {
                root = rule;
            } else if (rule.isSpecial()) {
                special = rule;
            } else {
                users.add(rule);
            }
        }
        users.sort(Comparator.comparingInt(PathRule::priority).reversed());
        List<PathRule> ordered = new ArrayList<>(users.size() + 2);
        ordered.addAll(users);
        if (special != null) {
            ordered.add(special);
        }
        ordered.add(root == null ? portableRootRule(List.of()) : root);
        container.rules = List.copyOf(ordered);
        return container;
    }

    private static ChipRules loadChip(CompoundTag tag) {        ChipRules chip = new ChipRules();
        chip.initialized = tag.getBoolean("initialized");
        chip.initMode = PathRuleSpecial.normalize(tag.getString("initMode"));
        // 旧存档没有这个键：默认 false，保持“分类树直接在磁盘根”的既有行为。
        chip.specialUseAutoCategorizationFolder = tag.getBoolean("specialAutoCategorization");
        chip.automatic = tag.getBoolean("automatic");
        chip.autoCreateFolders = !tag.contains("autoCreate") || tag.getBoolean("autoCreate");
        chip.revision = clampRevision(tag.getInt("revision"));
        chip.sequence = Math.max(0, tag.getInt("sequence"));
        int count = Math.min(MAX_RULES + 2, Math.max(0, tag.getInt("count")));
        List<PathRule> users = new ArrayList<>();
        PathRule root = null;
        PathRule special = null;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < count; i++) {
            CompoundTag item = tag.getCompound("r" + i);
            String ruleId = item.getString("id");
            String destination = normalizeFolderId(item.getString("destination"));
            List<String> path = PathRulePath.decode(item.getString("path"));
            int priority = item.getInt("priority");
            boolean enabled = !item.contains("enabled") || item.getBoolean("enabled");
            String diskId = loadDisk(item);
            if (PathRule.ROOT_ID.equals(ruleId)) {
                if (destination != null && diskId != null) {
                    root = new PathRule(PathRule.ROOT_ID, ROOT_TEMPLATE, destination, ROOT_PRIORITY,
                            true, null, path == null ? List.of() : path, diskId);
                }
                continue;
            }
            PathRuleSpecial specialConfig = PathRuleSpecial.decode(item.getString("special"));
            if (specialConfig != null || PathRule.SPECIAL_ID.equals(ruleId)) {
                if (specialConfig != null && diskId != null) {
                    special = new PathRule(PathRule.SPECIAL_ID, SPECIAL_TEMPLATE, DiskFolder.ROOT_ID,
                            SPECIAL_PRIORITY, enabled, specialConfig, List.of(), diskId);
                    // 分类方式与分类树基准以特殊规则自身编码为准；旧编码（无 :auto）自动为 false。
                    chip.initMode = specialConfig.mode();
                    chip.specialUseAutoCategorizationFolder =
                            specialConfig.useAutoCategorizationFolder();
                }
                continue;
            }
            PathRuleTemplate template = PathRuleTemplate.decode(item.getString("template"));
            if (template == null || !template.hasCondition() || template.name.isBlank()
                    || template.encode().length() > MAX_ENCODED_TEMPLATE) {
                continue;
            }
            if (diskId == null || destination == null || destination.isEmpty()
                    || DiskFolder.RECYCLE_ID.equals(destination)
                    || priority < -MAX_PRIORITY || priority > MAX_PRIORITY) {
                continue;
            }
            if (ruleId.isBlank()) {
                int sequence = chip.sequence;
                do {
                    sequence++;
                    ruleId = "r" + sequence;
                } while (seen.contains(ruleId));
                chip.sequence = sequence;
            } else if (!ruleId.matches(PathRule.ID_PATTERN) || PathRule.SPECIAL_ID.equals(ruleId)
                    || !seen.add(ruleId)) {
                continue;
            }
            seen.add(ruleId);
            if (ruleId.matches("r\\d+")) {
                try {
                    chip.sequence = Math.max(chip.sequence, Integer.parseInt(ruleId.substring(1)));
                } catch (NumberFormatException ignored) {
                    // 合法 id 才走到这里；超长数字就当没有序号，下一次分配从当前值继续。
                }
            }
            users.add(new PathRule(ruleId, template, destination, priority, enabled, null,
                    path == null ? List.of() : path, diskId));
        }
        users.sort(Comparator.comparingInt(PathRule::priority).reversed());
        if (users.size() > MAX_RULES) {
            users = new ArrayList<>(users.subList(0, MAX_RULES));
        }
        if (special == null && chip.initialized && !chip.initMode.isEmpty()) {
            special = specialRule(chip.initMode, true, chip.specialUseAutoCategorizationFolder);
        }
        if (special == null) {
            // 没有可恢复的特殊规则时不要假装已初始化：规则保留，界面重新要求初始化。
            chip.initialized = false;
            chip.initMode = "";
            chip.specialUseAutoCategorizationFolder = false;
        } else {
            chip.initialized = true;
            if (special.special() != null) {
                chip.initMode = special.special().mode();
                chip.specialUseAutoCategorizationFolder =
                        special.special().useAutoCategorizationFolder();
            }
        }
        PathRule fixedRoot = root == null ? rootRule(DiskFolder.ROOT_ID, List.of()) : root;
        int total = ruleLine(fixedRoot).length() + 1;
        if (special != null) {
            total += ruleLine(special).length() + 1;
        }
        List<PathRule> withinBudget = new ArrayList<>();
        for (PathRule rule : users) {
            int length = ruleLine(rule).length() + 1;
            if (total + length > MAX_TOTAL_ENCODED_RULES) {
                break;
            }
            total += length;
            withinBudget.add(rule);
        }
        if (special != null) {
            withinBudget.add(special);
        }
        withinBudget.add(fixedRoot);
        chip.rules = List.copyOf(withinBudget);
        return chip;
    }

    /**
     * 读取规则绑定的磁盘身份。旧存档没有该字段时按储存卡恢复；字段存在但无法解析时返回
     * null，让调用方丢弃该条规则，绝不把损坏身份猜成卡或别的盘。
     */
    private static String loadDisk(CompoundTag item) {
        if (item == null || !item.contains("disk")) {
            return DiskId.CARD.wire();
        }
        return normalizeDisk(item.getString("disk"));
    }

    private static LegacyRules loadLegacy(CompoundTag player) {
        LegacyRules old = new LegacyRules();
        old.automatic = player.getBoolean("automatic");
        old.sequence = Math.max(0, player.getInt("sequence"));
        int count = Math.min(MAX_RULES + 1, Math.max(0, player.getInt("count")));
        List<PathRule> list = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String rootDestination = DiskFolder.ROOT_ID;
        List<String> rootPath = List.of();
        for (int i = 0; i < count; i++) {
            CompoundTag item = player.getCompound("r" + i);
            PathRuleTemplate template = PathRuleTemplate.decode(item.getString("template"));
            String destination = normalizeFolderId(item.getString("destination"));
            List<String> path = PathRulePath.decode(item.getString("path"));
            int priority = item.getInt("priority");
            String ruleId = item.getString("id");
            boolean enabled = !item.contains("enabled") || item.getBoolean("enabled");
            if (PathRule.ROOT_ID.equals(ruleId)) {
                if (destination != null) {
                    rootDestination = destination;
                }
                if (path != null) {
                    rootPath = path;
                }
                continue;
            }
            if (template == null || !template.hasCondition() || template.name.isBlank()
                    || template.encode().length() > MAX_ENCODED_TEMPLATE) {
                continue;
            }
            if (destination == null || destination.isEmpty() || DiskFolder.RECYCLE_ID.equals(destination)
                    || priority < -MAX_PRIORITY || priority > MAX_PRIORITY) {
                continue;
            }
            if (ruleId.isBlank()) {
                do {
                    old.sequence++;
                    ruleId = "r" + old.sequence;
                } while (seen.contains(ruleId));
            } else if (!ruleId.matches(PathRule.ID_PATTERN) || PathRule.SPECIAL_ID.equals(ruleId)
                    || !seen.add(ruleId)) {
                continue;
            }
            seen.add(ruleId);
            if (ruleId.matches("r\\d+")) {
                try {
                    old.sequence = Math.max(old.sequence, Integer.parseInt(ruleId.substring(1)));
                } catch (NumberFormatException ignored) {
                    // 同上。
                }
            }
            list.add(new PathRule(ruleId, template, destination, priority, enabled, null,
                    path == null ? List.of() : path));
        }
        list.sort(Comparator.comparingInt(PathRule::priority).reversed());
        if (list.size() > MAX_RULES) {
            list = new ArrayList<>(list.subList(0, MAX_RULES));
        }
        list.add(rootRule(rootDestination, rootPath));
        old.rootDestination = rootDestination;
        old.rootPath = rootPath;
        PathRule fixedRoot = list.get(list.size() - 1);
        int total = ruleLine(fixedRoot).length() + 1;
        List<PathRule> withinBudget = new ArrayList<>();
        for (PathRule rule : list) {
            if (rule.isRoot()) {
                continue;
            }
            int length = ruleLine(rule).length() + 1;
            if (total + length > MAX_TOTAL_ENCODED_RULES) {
                break;
            }
            total += length;
            withinBudget.add(rule);
        }
        withinBudget.add(fixedRoot);
        old.rules = List.copyOf(withinBudget);
        return old;
    }

    private static int clampRevision(int revision) {
        return Math.max(0, Math.min(MAX_REVISION, revision));
    }

    private static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    // ---------------------------------------------------------------- 测试入口

    void setInitializedForTest(UUID chipId, boolean initialized, String mode) {
        ChipRules chip = chips.computeIfAbsent(chipId, ignored -> new ChipRules());
        chip.initialized = initialized;
        chip.initMode = PathRuleSpecial.normalize(mode);
    }

    void setAutomaticForTest(UUID chipId, boolean enabled) {
        chips.computeIfAbsent(chipId, ignored -> new ChipRules()).automatic = enabled;
    }

    void setAutoCreateForTest(UUID chipId, boolean enabled) {
        chips.computeIfAbsent(chipId, ignored -> new ChipRules()).autoCreateFolders = enabled;
    }

    void setRulesForTest(UUID chipId, List<PathRule> playerRules) {
        ChipRules chip = chips.computeIfAbsent(chipId, ignored -> new ChipRules());
        List<PathRule> users = userRules(playerRules);
        PathRule root = rootOf(playerRules);
        chip.rules = rebuild(chip, users, root);
        PathRule special = specialOf(playerRules);
        if (special != null) {
            chip.rules = insertSpecial(chip.rules, special);
            if (special.special() != null) {
                chip.initMode = special.special().mode();
                chip.specialUseAutoCategorizationFolder =
                        special.special().useAutoCategorizationFolder();
            }
        }
    }

    void setRevisionForTest(UUID chipId, int revision) {
        chips.computeIfAbsent(chipId, ignored -> new ChipRules()).revision = revision;
    }

    /** 测试旧存档迁移：直接灌入旧格式规则，模拟 loadLegacy 的结果。 */
    void setLegacyForTest(UUID playerId, boolean automatic, List<PathRule> rules) {
        LegacyRules old = new LegacyRules();
        old.automatic = automatic;
        List<PathRule> list = new ArrayList<>(userRules(rules));
        list.add(rootOf(rules));
        old.rules = List.copyOf(list);
        old.rootDestination = rootOf(rules).destination();
        old.rootPath = rootOf(rules).destinationPath();
        legacy.put(playerId, old);
    }

    boolean hasLegacyForTest(UUID playerId) {
        return legacy.containsKey(playerId);
    }

    static PathRuleStore loadForTest(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        return load(tag, registries);
    }
}
