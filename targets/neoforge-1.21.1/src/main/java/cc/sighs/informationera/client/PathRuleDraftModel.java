package cc.sighs.informationera.client;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.server.PathRule;
import cc.sighs.informationera.server.PathRulePath;
import cc.sighs.informationera.server.PathRuleSpecial;
import cc.sighs.informationera.server.PathRuleStore;
import cc.sighs.informationera.server.PathRuleTemplate;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 路径规则窗口的草稿模型：规则列表、根目录兜底目标、自动整理/自动建目录开关、
 * 特殊规则启用状态、revision 与撤销栈。
 *
 * <p>草稿完全在客户端编辑，保存时整份提交；服务端按 chip id、revision 与 id 重新校验。
 * 模型不碰 DOM，便于直接测试增删/复制/移动/撤销/脏状态、换芯片清状态与服务端快照合并策略。
 *
 * <p>根目录兜底规则不在 {@link #rules()} 里：它永远存在、永远最后，目标单独保存。
 * 初始化产生的特殊规则也不在用户规则列表里，只保留分类方式、分类树基准与启用状态；
 * 它的条件/目标/优先级由服务端固定，分类方式与基准可由玩家修改。
 */
final class PathRuleDraftModel {

    /** 与服务端 {@link PathRuleStore#MAX_RULES} 保持一致的用户规则上限。 */
    static final int MAX_RULES = PathRuleStore.MAX_RULES;
    static final int MAX_PRIORITY = PathRuleStore.MAX_PRIORITY;

    static final class Rule {
        String id;
        ExplorerFilterTemplate template;
        String destination;
        List<String> destinationPath;
        int priority;
        boolean enabled;
        /** 目标所属磁盘的稳定身份；旧草稿缺省为储存卡。 */
        String diskId;

        Rule(String id, ExplorerFilterTemplate template, String destination, List<String> destinationPath,
             int priority, boolean enabled) {
            this(id, template, destination, destinationPath, priority, enabled, DiskId.CARD.wire());
        }

        Rule(String id, ExplorerFilterTemplate template, String destination, List<String> destinationPath,
             int priority, boolean enabled, String diskId) {
            this.id = id == null ? "" : id;
            this.template = template;
            List<String> path = destinationPath == null ? List.of() : List.copyOf(destinationPath);
            if (path.isEmpty() && destination != null && !destination.isBlank()
                    && !"/".equals(destination.trim())) {
                List<String> parsed = PathRulePath.parseCanonical(destination);
                if (parsed != null && !parsed.isEmpty()) {
                    path = parsed;
                }
            }
            this.destination = path.isEmpty() ? "/" : PathRulePath.canonical(path);
            this.destinationPath = path;
            this.priority = priority;
            this.enabled = enabled;
            this.diskId = normalizeDiskId(diskId);
        }

        Rule copy() {
            return new Rule(id, template, destination, destinationPath, priority, enabled, diskId);
        }
    }

    /** 服务端状态与本地草稿合并的结果。 */
    enum Sync {
        /** 与服务端基线一致，无需处理。 */
        IGNORED,
        /** 已用服务端快照重载草稿。 */
        RELOADED,
        /** 本地有未保存修改，且服务端版本已变化：保留草稿并提示冲突。 */
        CONFLICT
    }

    private final List<Rule> rules = new ArrayList<>();
    private boolean loaded;
    private String sourceKey = "";
    private String sourceKind = "";
    private String sourceName = "";
    private UUID chipId;
    private boolean initialized;
    private String initMode = "";
    private String rootDestination = "/";
    private List<String> rootDestinationPath = List.of();
    private String rootDiskId = DiskId.CARD.wire();
    private boolean automatic;
    private boolean autoCreateFolders = true;
    private boolean specialEnabled = true;
    private boolean specialPresent;
    private boolean specialUseAutoCategorizationFolder;
    private String specialDiskId = DiskId.CARD.wire();
    private int revision;
    private String baseSignature = "";
    private final Deque<Snapshot> undoStack = new ArrayDeque<>();
    private final Deque<Snapshot> redoStack = new ArrayDeque<>();

    PathRuleDraftModel() {
        resetBlank();
    }

    // ------------------------------------------------------------ 加载与同步

    void load(UUID chipId, boolean initialized, String initMode, boolean automatic, boolean autoCreateFolders,
              int revision, String rootDestination, List<PathRule> serverRules) {
        load("", "", "", chipId, initialized, initMode, automatic, autoCreateFolders, revision,
                rootDestination, serverRules);
    }

    void load(String sourceKey, String sourceKind, String sourceName, UUID chipId,
              boolean initialized, String initMode, boolean automatic, boolean autoCreateFolders,
              int revision, String rootDestination, List<PathRule> serverRules) {
        rules.clear();
        this.loaded = true;
        this.sourceKey = sourceKey == null ? "" : sourceKey;
        this.sourceKind = sourceKind == null ? "" : sourceKind;
        this.sourceName = sourceName == null ? "" : sourceName;
        this.chipId = chipId;
        this.initialized = initialized;
        String mode = PathRuleSpecial.normalize(initMode);
        String root = rootDestination;
        List<String> rootPath = List.of();
        String rootDisk = DiskId.CARD.wire();
        String specialDisk = DiskId.CARD.wire();
        boolean special = false;
        boolean specialAutoFolder = false;
        this.specialEnabled = true;
        for (PathRule rule : serverRules == null ? List.<PathRule>of() : serverRules) {
            if (rule == null) {
                continue;
            }
            if (rule.isRoot()) {
                rootPath = portablePath(rule);
                root = PathRulePath.canonical(rootPath);
                rootDisk = rule.diskId();
                continue;
            }
            if (rule.isSpecial()) {
                special = true;
                this.specialPresent = true;
                specialEnabled = rule.enabled();
                specialDisk = rule.diskId();
                if (rule.special() != null) {
                    // 特殊规则自身携带的分类方式/基准优先于状态包里的初始化摘要。
                    mode = rule.special().mode();
                    specialAutoFolder = rule.special().useAutoCategorizationFolder();
                }
                continue;
            }
            List<String> path = portablePath(rule);
            rules.add(new Rule(rule.id(), clientTemplate(rule.template()),
                    PathRulePath.canonical(path), path, rule.priority(), rule.enabled(),
                    rule.diskId()));
        }
        this.initMode = mode;
        this.automatic = automatic;
        this.autoCreateFolders = autoCreateFolders;
        this.specialPresent = special;
        this.specialUseAutoCategorizationFolder = specialAutoFolder;
        this.specialDiskId = normalizeDiskId(specialDisk);
        this.revision = Math.max(0, revision);
        this.rootDestination = normalizeDestination(root);
        this.rootDestinationPath = rootPath == null ? List.of() : List.copyOf(rootPath);
        this.rootDiskId = normalizeDiskId(rootDisk);
        this.baseSignature = signature();
        undoStack.clear();
        redoStack.clear();
    }

    /**
     * 接收服务端权威快照。
     *
     * <p>四种情况：
     * <ul>
     *   <li>chip id 变了：无条件重载，绝不把上一枚芯片的草稿带到新芯片；</li>
     *   <li>本地没有未保存修改：直接重载；</li>
     *   <li>本地修改恰好等于服务端刚接受的快照（保存回声）：重载以采用服务端分配的 id；</li>
     *   <li>本地有别的未保存修改且服务端版本变了：保留草稿，报告冲突，绝不静默覆盖。</li>
     * </ul>
     */
    Sync serverState(UUID chipId, boolean initialized, String initMode, boolean automatic,
                     boolean autoCreateFolders, int revision, String rootDestination,
                     List<PathRule> serverRules, boolean accepted) {
        return serverState(sourceKey.isEmpty() ? "" : sourceKey, chipId, initialized, initMode,
                automatic, autoCreateFolders, revision, rootDestination, serverRules, accepted);
    }

    Sync serverState(String sourceKey, UUID chipId, boolean initialized, String initMode,
                     boolean automatic, boolean autoCreateFolders, int revision,
                     String rootDestination, List<PathRule> serverRules, boolean accepted) {
        if (!Objects.equals(chipId, this.chipId)
                || (!sourceKey.isEmpty() && !sourceKey.equals(this.sourceKey))) {
            load(sourceKey, sourceKind, sourceName, chipId, initialized, initMode, automatic,
                    autoCreateFolders, revision, rootDestination, serverRules);
            return Sync.RELOADED;
        }
        String incoming = signature(initialized, initMode, automatic, autoCreateFolders,
                rootPath(serverRules), specialPresent,
                specialUseAutoCategorizationFolder(serverRules), serverRules);
        if (accepted && incoming.equals(currentSignature())) {
            load(sourceKey, sourceKind, sourceName, chipId, initialized, initMode, automatic,
                    autoCreateFolders, revision, rootDestination, serverRules);
            return Sync.RELOADED;
        }
        if (!isDirty()) {
            load(sourceKey, sourceKind, sourceName, chipId, initialized, initMode, automatic,
                    autoCreateFolders, revision, rootDestination, serverRules);
            return Sync.RELOADED;
        }
        if (revision == this.revision) {
            // 例如保存被拒：服务端 revision 没变，回包只是旧快照，不能冲掉草稿。
            return Sync.IGNORED;
        }
        return Sync.CONFLICT;
    }

    /** 保存成功后本地基线前移；服务端回包到达前不把状态误判成脏。 */
    void markSaved(int revision) {
        this.revision = Math.max(0, revision);
        this.baseSignature = signature();
        undoStack.clear();
        redoStack.clear();
    }

    // ------------------------------------------------------------ 查询

    List<Rule> rules() {
        return rules;
    }

    Rule rule(int index) {
        return index >= 0 && index < rules.size() ? rules.get(index) : null;
    }

    int size() {
        return rules.size();
    }

    boolean hasDocument() {
        return loaded || !rules.isEmpty();
    }

    /** 回到 VS Code 式空白工作区：没有来源、没有默认根规则、没有可保存内容。 */
    void resetBlank() {
        rules.clear();
        loaded = false;
        sourceKey = "";
        sourceKind = "";
        sourceName = "";
        chipId = null;
        initialized = false;
        initMode = "";
        rootDestination = "/";
        rootDestinationPath = List.of();
        rootDiskId = DiskId.CARD.wire();
        specialDiskId = DiskId.CARD.wire();
        automatic = false;
        autoCreateFolders = true;
        specialEnabled = true;
        specialPresent = false;
        specialUseAutoCategorizationFolder = false;
        revision = 0;
        baseSignature = signature();
        undoStack.clear();
        redoStack.clear();
    }

    UUID chipId() {
        return chipId;
    }

    String sourceKey() {
        return sourceKey;
    }

    String sourceKind() {
        return sourceKind;
    }

    String sourceName() {
        return sourceName;
    }

    boolean initialized() {
        return initialized;
    }

    String initMode() {
        return initMode;
    }

    String rootDestination() {
        return rootDestination;
    }

    List<String> rootDestinationPath() {
        return rootDestinationPath;
    }

    String rootDiskId() {
        return rootDiskId;
    }

    String specialDiskId() {
        return specialDiskId;
    }

    boolean automatic() {
        return automatic;
    }

    boolean autoCreateFolders() {
        return autoCreateFolders;
    }

    boolean specialEnabled() {
        return specialEnabled;
    }

    boolean hasSpecial() {
        return specialPresent;
    }

    boolean specialUseAutoCategorizationFolder() {
        return specialUseAutoCategorizationFolder;
    }

    int revision() {
        return revision;
    }

    boolean isDirty() {
        return !signature().equals(baseSignature);
    }

    boolean canUndo() {
        return !undoStack.isEmpty();
    }

    boolean canRedo() {
        return !redoStack.isEmpty();
    }

    // ------------------------------------------------------------ 编辑操作

    void pushUndo() {
        undoStack.push(snapshot());
        redoStack.clear();
        if (undoStack.size() > 64) {
            undoStack.removeLast();
        }
    }

    boolean undo() {
        if (undoStack.isEmpty()) {
            return false;
        }
        redoStack.push(snapshot());
        restore(undoStack.pop());
        return true;
    }

    boolean redo() {
        if (redoStack.isEmpty()) {
            return false;
        }
        undoStack.push(snapshot());
        restore(redoStack.pop());
        return true;
    }

    /** 新增一条规则；条件必须非空，否则服务端也不会接受。 */
    boolean add(ExplorerFilterTemplate template, String destination, int priority) {
        return add(template, DiskId.CARD.wire(), destination, priority);
    }

    boolean add(ExplorerFilterTemplate template, String diskId, String destination, int priority) {
        if (template == null || !hasCondition(template) || template.name.isBlank()
                || rules.size() >= MAX_RULES) {
            return false;
        }
        pushUndo();
        loaded = true;
        rules.add(new Rule("", template, destination, List.of(), clampPriority(priority), true, diskId));
        return true;
    }

    /**
     * 新建一条尚未设置条件的草稿规则：编辑器先出现完整筛选视图，玩家填好条件后才能保存。
     *
     * <p>这是全新玩家唯一能进入筛选编辑器的入口——根目录兜底规则不可编辑模板；
     * 草稿无条件时客户端和服务端都会拒绝保存，因此不会出现“空模板吞掉所有物品”。
     */
    boolean addEmpty(String name, String destination, int priority) {
        return addEmpty(name, DiskId.CARD.wire(), destination, priority);
    }

    boolean addEmpty(String name, String diskId, String destination, int priority) {
        if (rules.size() >= MAX_RULES) {
            return false;
        }
        pushUndo();
        ExplorerFilterTemplate empty = new ExplorerFilterTemplate(
                name == null || name.isBlank() ? "Rule" : name, "", List.of(), List.of(), List.of(), List.of(),
                false, false);
        loaded = true;
        rules.add(new Rule("", empty, destination, List.of(), clampPriority(priority), true, diskId));
        return true;
    }

    /** 复制一条规则；副本名称由调用方给出（已含本地化后缀）。 */
    boolean duplicate(int index, String copyName) {
        Rule source = rule(index);
        if (source == null || rules.size() >= MAX_RULES) {
            return false;
        }
        ExplorerFilterTemplate copy = new ExplorerFilterTemplate(copyName, source.template.search,
                source.template.tags, source.template.mods, source.template.tabs, source.template.keywords,
                source.template.includeSubfolders, source.template.dedupe);
        pushUndo();
        loaded = true;
        rules.add(index + 1, new Rule("", copy, source.destination, source.destinationPath,
                source.priority, source.enabled, source.diskId));
        return true;
    }

    boolean remove(int index) {
        if (index < 0 || index >= rules.size()) {
            return false;
        }
        pushUndo();
        rules.remove(index);
        return true;
    }

    boolean toggleEnabled(int index) {
        Rule rule = rule(index);
        if (rule == null) {
            return false;
        }
        pushUndo();
        rule.enabled = !rule.enabled;
        return true;
    }

    /** 直接设置启用状态；下拉选择框重复提交同一值时不应产生撤销步骤。 */
    boolean setEnabled(int index, boolean enabled) {
        Rule rule = rule(index);
        if (rule == null) {
            return false;
        }
        if (rule.enabled == enabled) {
            return true;
        }
        pushUndo();
        rule.enabled = enabled;
        return true;
    }

    boolean toggleSpecialEnabled() {
        pushUndo();
        specialEnabled = !specialEnabled;
        return true;
    }

    boolean setSpecialEnabled(boolean enabled) {
        if (specialEnabled == enabled) {
            return true;
        }
        pushUndo();
        specialEnabled = enabled;
        return true;
    }

    /** 切换特殊规则的动态分类方式；条件仍由服务端固定。 */
    boolean setSpecialMode(String mode) {
        String normalized = PathRuleSpecial.normalize(mode);
        if (normalized.isEmpty() || initMode.equals(normalized)) {
            return !normalized.isEmpty();
        }
        pushUndo();
        initMode = normalized;
        return true;
    }

    /** 切换分类树基准：磁盘根，或磁盘根下的自动归类文件夹。 */
    boolean setSpecialUseAutoCategorizationFolder(boolean enabled) {
        if (specialUseAutoCategorizationFolder == enabled) {
            return true;
        }
        pushUndo();
        specialUseAutoCategorizationFolder = enabled;
        return true;
    }

    boolean setAutoCreateFolders(boolean enabled) {
        if (autoCreateFolders == enabled) {
            return true;
        }
        pushUndo();
        autoCreateFolders = enabled;
        return true;
    }

    boolean setPriority(int index, int priority) {
        return setPriority(index, priority, true);
    }

    /**
     * 设置优先级；{@code recordUndo} 为 false 时只改值。
     *
     * <p>数字输入框逐字符触发 input，撤销栈应该在一次编辑开始时压一次，而不是每敲一个数字压一次。
     */
    boolean setPriority(int index, int priority, boolean recordUndo) {
        Rule rule = rule(index);
        if (rule == null || priority < -MAX_PRIORITY || priority > MAX_PRIORITY) {
            return false;
        }
        if (rule.priority == priority) {
            return true;
        }
        if (recordUndo) {
            pushUndo();
        }
        rule.priority = priority;
        return true;
    }

    /**
     * 上下移动一条规则：相邻交换，并用优先级保证服务端排序后顺序仍是玩家看到的样子。
     *
     * <p>两条优先级不同就交换数值；相同或交换后仍违背降序时，把全部规则重新编号成
     * 连续降序（{@code 1000} 起），避免“向上移了但服务端按优先级又排回去”。
     */
    boolean move(int index, int delta) {
        int target = index + delta;
        if (index < 0 || index >= rules.size() || target < 0 || target >= rules.size()) {
            return false;
        }
        pushUndo();
        Rule moving = rules.get(index);
        rules.set(index, rules.get(target));
        rules.set(target, moving);
        boolean ordered = true;
        for (int i = 1; i < rules.size(); i++) {
            if (rules.get(i - 1).priority < rules.get(i).priority) {
                ordered = false;
                break;
            }
        }
        if (!ordered) {
            int next = 1000;
            for (Rule rule : rules) {
                rule.priority = next;
                next -= 10;
            }
        }
        return true;
    }

    void setAutomatic(boolean enabled) {
        if (automatic == enabled) {
            return;
        }
        pushUndo();
        automatic = enabled;
    }

    void setRootDestination(String destination) {
        setRootDestination(destination, List.of());
    }

    void setRootDestination(String destination, List<String> path) {
        setRootTarget(rootDiskId, destination, path);
    }

    /** 根兜底规则同时绑定磁盘与文件夹；切换磁盘时目标必须是该盘内的 id/名称链。 */
    void setRootTarget(String diskId, String destination, List<String> path) {
        String nextDisk = normalizeDiskId(diskId);
        List<String> nextPath = path == null ? List.of() : List.copyOf(path);
        String next = PathRulePath.canonical(nextPath);
        if (nextDisk.equals(rootDiskId) && next.equals(rootDestination)
                && nextPath.equals(rootDestinationPath)) {
            return;
        }
        pushUndo();
        rootDiskId = nextDisk;
        rootDestination = next;
        rootDestinationPath = nextPath;
    }

    void setDestination(int index, String destination) {
        setDestination(index, destination, List.of());
    }

    void setDestination(int index, String destination, List<String> path) {
        Rule rule = rule(index);
        if (rule == null) {
            return;
        }
        setDestination(index, rule.diskId, destination, path);
    }

    /** 用户规则同时绑定磁盘与文件夹。 */
    void setDestination(int index, String diskId, String destination, List<String> path) {
        Rule rule = rule(index);
        if (rule == null) {
            return;
        }
        String nextDisk = normalizeDiskId(diskId);
        List<String> nextPath = path == null ? List.of() : List.copyOf(path);
        String next = PathRulePath.canonical(nextPath);
        if (nextDisk.equals(rule.diskId) && next.equals(rule.destination)
                && nextPath.equals(rule.destinationPath)) {
            return;
        }
        pushUndo();
        rule.diskId = nextDisk;
        rule.destination = next;
        rule.destinationPath = nextPath;
    }

    /** 特殊规则的分类树基准固定为绑定磁盘根；只切换磁盘。 */
    boolean setSpecialDisk(String diskId) {
        String next = normalizeDiskId(diskId);
        if (next.equals(specialDiskId)) {
            return false;
        }
        pushUndo();
        specialDiskId = next;
        return true;
    }

    /** 更新一条规则的模板快照（编辑器实时改写）；不单独压撤销栈，由调用方在编辑开始时压。 */
    void updateTemplate(int index, ExplorerFilterTemplate template) {
        Rule rule = rule(index);
        if (rule == null || template == null) {
            return;
        }
        rule.template = template;
    }

    /** 是否有另一条同样优先级的规则；同级规则在服务端的先后由提交顺序决定，容易被玩家误读。 */
    boolean hasDuplicatePriority(int index) {
        Rule rule = rule(index);
        if (rule == null) {
            return false;
        }
        for (int i = 0; i < rules.size(); i++) {
            if (i != index && rules.get(i).priority == rule.priority) {
                return true;
            }
        }
        return false;
    }

    /** 另一条优先级更高、且模板条件完全相同的规则会先命中，当前规则可能永远不会生效。 */
    boolean hasShadowingRule(int index) {
        Rule rule = rule(index);
        if (rule == null || !rule.enabled) {
            return false;
        }
        for (int i = 0; i < rules.size(); i++) {
            Rule other = rules.get(i);
            if (i == index || !other.enabled || other.priority <= rule.priority) {
                continue;
            }
            if (sameConditions(other.template, rule.template)) {
                return true;
            }
        }
        return false;
    }

    /** 提交给服务端的用户规则（不含根目录兜底规则与特殊规则）。 */
    List<PathRule> toServerRules() {
        List<PathRule> out = new ArrayList<>(rules.size());
        for (Rule rule : rules) {
            out.add(new PathRule(rule.id, serverTemplate(rule.template),
                    PathRulePath.canonical(rule.destinationPath), rule.priority, rule.enabled,
                    null, rule.destinationPath, rule.diskId));
        }
        return out;
    }

    /** 当前内容签名，用于脏状态与“保存回声”判定。 */
    String currentSignature() {
        return signature();
    }

    /** 服务端快照的内容是否与本地草稿一致（忽略服务端分配的 id 与 revision）。 */
    boolean matchesDraft(UUID chipId, boolean initialized, String initMode, boolean automatic,
                         boolean autoCreateFolders, String rootDestination, List<PathRule> serverRules) {
        return signature(initialized, initMode, automatic, autoCreateFolders,
                rootPath(serverRules), specialPresent,
                specialUseAutoCategorizationFolder(serverRules), serverRules).equals(signature());
    }

    // ------------------------------------------------------------ 内部

    private String signature() {
        return signature(initialized, initMode, automatic, autoCreateFolders,
                rootDestinationPath, specialPresent, specialUseAutoCategorizationFolder,
                toServerRules());
    }

    private String signature(boolean initialized, String initMode, boolean automatic,
                             boolean autoCreateFolders, List<String> rootPath,
                             boolean specialPresent, boolean specialAutoFolder,
                             List<PathRule> serverRules) {
        StringBuilder sb = new StringBuilder();
        sb.append(initialized ? '1' : '0')
          .append('|').append(PathRuleSpecial.normalize(initMode))
          .append('|').append(automatic ? '1' : '0')
          .append('|').append(autoCreateFolders ? '1' : '0')
          .append('|').append(specialPresent ? '1' : '0')
          .append('|').append(specialEnabled ? '1' : '0')
          .append('|').append(specialAutoFolder ? '1' : '0')
          .append('|').append(PathRulePath.canonical(rootPath)).append('|');
        if (serverRules != null) {
            for (PathRule rule : serverRules) {
                if (rule == null || rule.isRoot() || rule.isSpecial()) {
                    continue;
                }
                List<String> path = portablePath(rule);
                sb.append(rule.enabled() ? '1' : '0')
                  .append(':').append(rule.priority()).append(':')
                  .append(PathRulePath.canonical(path))
                  .append(':').append(rule.template().encode()).append(';');
            }
        }
        return sb.toString();
    }

    /** 服务端规则的目标路径：优先名称链，其次可移植路径字符串；旧 folderId 不参与。 */
    static List<String> portablePath(PathRule rule) {
        if (rule == null) {
            return List.of();
        }
        List<String> path = PathRulePath.sanitize(rule.destinationPath());
        if (path != null) {
            return path;
        }
        return PathRulePath.parseCanonical(rule.destination());
    }

    private Snapshot snapshot() {
        List<Rule> copy = new ArrayList<>(rules.size());
        for (Rule rule : rules) {
            copy.add(rule.copy());
        }
        return new Snapshot(copy, initMode, rootDiskId, rootDestination, rootDestinationPath,
                specialDiskId, automatic, autoCreateFolders, specialEnabled, specialPresent,
                specialUseAutoCategorizationFolder);
    }

    private void restore(Snapshot snapshot) {
        rules.clear();
        for (Rule rule : snapshot.rules) {
            rules.add(rule.copy());
        }
        initMode = snapshot.initMode;
        rootDiskId = snapshot.rootDiskId;
        rootDestination = snapshot.rootDestination;
        rootDestinationPath = snapshot.rootDestinationPath;
        specialDiskId = snapshot.specialDiskId;
        automatic = snapshot.automatic;
        autoCreateFolders = snapshot.autoCreateFolders;
        specialEnabled = snapshot.specialEnabled;
        specialPresent = snapshot.specialPresent;
        specialUseAutoCategorizationFolder = snapshot.specialUseAutoCategorizationFolder;
    }

    private record Snapshot(List<Rule> rules, String initMode, String rootDiskId, String rootDestination,
                            List<String> rootDestinationPath, String specialDiskId, boolean automatic,
                            boolean autoCreateFolders, boolean specialEnabled, boolean specialPresent,
                            boolean specialUseAutoCategorizationFolder) { }

    private static boolean hasSpecialRule(List<PathRule> serverRules) {
        if (serverRules != null) {
            for (PathRule rule : serverRules) {
                if (rule != null && rule.isSpecial()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<String> rootPath(List<PathRule> serverRules) {
        if (serverRules != null) {
            for (PathRule rule : serverRules) {
                if (rule != null && rule.isRoot()) {
                    return portablePath(rule);
                }
            }
        }
        return List.of();
    }

    /** 服务端快照里根兜底规则绑定的磁盘；没有根规则时按储存卡。 */
    private static String rootDisk(List<PathRule> serverRules) {
        if (serverRules != null) {
            for (PathRule rule : serverRules) {
                if (rule != null && rule.isRoot()) {
                    return rule.diskId();
                }
            }
        }
        return DiskId.CARD.wire();
    }

    /** 服务端快照里特殊规则绑定的磁盘；没有特殊规则时按储存卡。 */
    private static String specialDisk(List<PathRule> serverRules) {
        if (serverRules != null) {
            for (PathRule rule : serverRules) {
                if (rule != null && rule.isSpecial()) {
                    return rule.diskId();
                }
            }
        }
        return DiskId.CARD.wire();
    }

    /** 磁盘身份统一成线上形式；空值按储存卡，非法值保留为空串交给服务端拒绝。 */
    static String normalizeDiskId(String raw) {
        if (raw == null || raw.isBlank()) {
            return DiskId.CARD.wire();
        }
        DiskId parsed = DiskId.parse(raw.trim());
        return parsed == null ? "" : parsed.wire();
    }

    /** 服务端快照里特殊规则的分类树基准；没有特殊规则时按 false（旧行为）。 */
    private static boolean specialUseAutoCategorizationFolder(List<PathRule> serverRules) {
        if (serverRules != null) {
            for (PathRule rule : serverRules) {
                if (rule != null && rule.isSpecial() && rule.special() != null) {
                    return rule.special().useAutoCategorizationFolder();
                }
            }
        }
        return false;
    }

    static ExplorerFilterTemplate clientTemplate(PathRuleTemplate template) {
        if (template == null) {
            return new ExplorerFilterTemplate("", "", List.of(), List.of(), List.of(), List.of(), false, false);
        }
        return new ExplorerFilterTemplate(template.name, template.search, template.tags, template.mods,
                template.tabs, template.keywords, template.includeSubfolders, template.dedupe);
    }

    static PathRuleTemplate serverTemplate(ExplorerFilterTemplate template) {
        return new PathRuleTemplate(template.name, template.search, template.tags, template.mods,
                template.tabs, template.keywords, template.includeSubfolders, template.dedupe);
    }

    static boolean hasCondition(ExplorerFilterTemplate template) {
        return template != null && (!template.search.isBlank() || !template.tags.isEmpty()
                || !template.mods.isEmpty() || !template.tabs.isEmpty() || !template.keywords.isEmpty());
    }

    private static boolean sameConditions(ExplorerFilterTemplate left, ExplorerFilterTemplate right) {
        return left.search.equals(right.search) && left.tags.equals(right.tags)
                && left.mods.equals(right.mods) && left.tabs.equals(right.tabs)
                && left.keywords.equals(right.keywords);
    }

    /** 根目录统一写成 {@code /}：设备根 id 与“/”是同一个目的地，避免切换后误判为脏状态。 */
    static String normalizeDestination(String destination) {
        if (destination == null || destination.isBlank()) {
            return "/";
        }
        return DiskFolder.ROOT_ID.equals(destination.trim()) ? "/" : destination.trim();
    }

    static int clampPriority(int priority) {
        return Math.max(-MAX_PRIORITY, Math.min(MAX_PRIORITY, priority));
    }

    /** 模板快照的显示签名，供列表摘要判断是否有条件。 */
    static String conditionSignature(ExplorerFilterTemplate template) {
        return Objects.toString(template == null ? null : serverTemplate(template).encode(), "");
    }
}
