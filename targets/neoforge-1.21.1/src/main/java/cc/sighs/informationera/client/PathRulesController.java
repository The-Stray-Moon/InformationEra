package cc.sighs.informationera.client;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.net.DiskStateHandler;
import cc.sighs.informationera.server.PathRule;
import cc.sighs.informationera.server.PathRulePath;
import cc.sighs.informationera.server.PathRuleSpecial;
import cc.sighs.informationera.server.PathRuleStore;
import cc.sighs.informationera.server.PathRuleTemplate;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 路径规则窗口的生命周期与权威状态入口。
 *
 * <p>路径规则和应用内的资源管理器一样允许多开：每次 {@link #openNew()} 创建独立 Document、
 * 独立草稿模型、独立几何与最小化状态；任务栏按 {@link DesktopWindowKind#PATH_RULES} 分组，
 * 预览只列这些实例。服务端同一时刻只有一个“当前选中规则容器”，因此容器状态只回送给
 * 发起加载/保存的那个实例，其它实例保留自己的草稿，不会被静默覆盖。
 *
 * <p>状态以芯片身份为核心：换芯片时 chip id 变化，窗口必须丢掉上一枚芯片的草稿和选择，
 * 重新载入新芯片的规则；空白芯片则先显示初始化方式选择，不自动写入任何规则。
 *
 * <p>规则芯片是编辑器的工作区：未安装芯片时，即使有磁盘，所有入口也只能提示先安装芯片，
 * 不能创建规则窗口。
 */
public final class PathRulesController {

    private static final String TEMPLATE = "screens/path-rules.html";

    private static final List<PathRulesWindowController> windows = new ArrayList<>();
    private static PathRulesWindowController pendingWindow;
    private static List<PathRule> lastRules = List.of(defaultRoot());
    private static UUID lastChipId;
    private static boolean lastInitialized;
    private static String lastInitMode = "";
    private static boolean lastAutomatic;
    private static boolean lastAutoCreate = true;
    private static int lastRevision;
    private static boolean hasSnapshot;
    private static List<Container> containers = List.of();
    private static String selectedKey = "";
    private static String selectedKind = "";
    private static String selectedName = "";
    private static boolean selectedChip;
    private static boolean selectedInitialized;
    private static String selectedInitMode = "";
    private static boolean selectedAutomatic;
    private static boolean selectedAutoCreate = true;
    private static int selectedRevision;
    private static boolean selectedPresent;
    private static String pendingContainerKey = "";

    /** 编辑器可见的规则容器；名称来自真实芯片/磁盘，不包含 UUID。 */
    public record Container(String key, String kind, String name, int revision, boolean initialized) { }

    private PathRulesController() {
    }

    /** 兼容入口：明确打开总是创建新的空白规则实例，不抢已有实例的草稿。 */
    public static void open() {
        openNew();
    }

    /** 创建一个新的路径规则窗口实例；每个实例有自己的草稿、焦点、几何与最小化状态。 */
    public static void openNew() {
        if (!DesktopScreenGate.isVisible()) {
            return;
        }
        if (!canOpen(DiskStateHandler.pathRuleChipInserted(), DiskStateHandler.hasAnyDrive())) {
            DiskClient.showMessage("informationera.rules.chip_required", null);
            return;
        }
        Document document = ApricityUI.createDocument(TEMPLATE);
        if (document == null) {
            return;
        }
        document.setReloadPersistent(true);
        ExplorerTheme.apply(document);
        PathRulesWindowController controller = new PathRulesWindowController();
        controller.mount(document);
        windows.add(controller);
        // VS Code 式空白工作区：新窗口不激活上一轮缓存或服务端当前选中容器。
        controller.resetBlankDocument();
        controller.onContainers(containers, selectedKey, selectedName);
        DiskClient.requestStatus();
    }

    /**
     * 路径规则窗口的唯一打开条件。
     *
     * <p>芯片提供编辑器的工作区，磁盘只提供可编辑的规则容器；有磁盘不能替代芯片。
     * 参数保留磁盘状态，用于明确这条规则并让测试覆盖“有磁盘但没芯片”的绕过路径。
     */
    static boolean canOpen(boolean chipInserted, boolean anyDrive) {
        return chipInserted;
    }

    /** 芯片被拔掉、离开世界等场景：直接收掉全部规则窗口。 */
    public static void close() {
        pendingWindow = null;
        pendingContainerKey = "";
        for (PathRulesWindowController controller : new ArrayList<>(windows)) {
            controller.closeWindow();
        }
        windows.clear();
    }

    public static boolean isOpen() {
        return !windows.isEmpty();
    }

    static List<PathRulesWindowController> windows() {
        return List.copyOf(windows);
    }

    /** 服务端状态到达：当前芯片身份、初始化状态、规则快照、两个开关与 revision。 */
    public static void apply(String encoded, String rawChipId, boolean initialized, String initMode,
                             boolean automatic, boolean autoCreate, int revision, boolean accepted,
                             String messageKey, String messageArg) {
        UUID chipId = parseUuid(rawChipId);
        lastChipId = chipId;
        lastInitialized = initialized && chipId != null;
        lastInitMode = PathRuleSpecial.normalize(initMode);
        lastRules = parse(encoded);
        lastAutomatic = automatic;
        lastAutoCreate = autoCreate;
        lastRevision = Math.max(0, revision);
        hasSnapshot = true;
        // 规则窗口的内容由 applyContainers 的选中容器快照负责；这里只保留芯片初始化所需摘要，
        // 否则旧芯片规则会把磁盘容器草稿覆盖掉。
    }

    /** 磁盘视图被替换（服务端状态刷新/换卡）：所有规则窗口里的目录树与候选需要重建。 */
    static void onViewReplaced() {
        for (PathRulesWindowController controller : windows()) {
            controller.onViewReplaced();
        }
    }

    /** 任务栏切换主题后同步规则窗口：标题栏/弹窗也要跟着变色。 */
    static void applyTheme() {
        for (PathRulesWindowController controller : windows()) {
            controller.applyTheme();
        }
    }

    /** 标签/创造标签页数据变化：筛选候选项需要重新读取。 */
    static void onFilterDataChanged() {
        for (PathRulesWindowController controller : windows()) {
            controller.onFilterDataChanged();
        }
    }

    static void forgetWindow(PathRulesWindowController controller) {
        windows.remove(controller);
        if (pendingWindow == controller) {
            pendingWindow = null;
            pendingContainerKey = "";
        }
    }

    /** 每客户端 tick：语言切换/配置延迟写盘等低频刷新。 */
    public static void tick() {
        for (PathRulesWindowController controller : windows()) {
            controller.tick();
        }
    }

    static List<PathRule> lastRules() {
        return lastRules;
    }

    static UUID lastChipId() {
        return lastChipId;
    }

    static boolean lastInitialized() {
        return lastInitialized;
    }

    static String lastInitMode() {
        return lastInitMode;
    }

    static boolean lastAutomatic() {
        return lastAutomatic;
    }

    static boolean lastAutoCreate() {
        return lastAutoCreate;
    }

    static int lastRevision() {
        return lastRevision;
    }

    static boolean hasSnapshot() {
        return hasSnapshot;
    }

    /** 服务端下发容器列表与当前选中容器状态。 */
    public static void applyContainers(String encodedInfos, String encodedState) {
        List<Container> next = new ArrayList<>();
        if (encodedInfos != null && !encodedInfos.isEmpty()) {
            for (String line : encodedInfos.split("\n")) {
                String[] p = line.split("\t", 5);
                if (p.length != 5) {
                    continue;
                }
                try {
                    next.add(new Container(p[0], p[1], p[2], Integer.parseInt(p[3]), "1".equals(p[4])));
                } catch (NumberFormatException ignored) {
                    // 单行坏数据只丢弃这一项。
                }
            }
        }
        containers = List.copyOf(next);
        if (encodedState == null || encodedState.isEmpty()) {
            selectedPresent = false;
            for (PathRulesWindowController controller : windows()) {
                controller.onContainers(containers, selectedKey, selectedName);
            }
            return;
        }
        String[] lines = encodedState.split("\n", 2);
        String[] header = lines[0].split("\t", 7);
        if (header.length != 7) {
            return;
        }
        try {
            selectedKey = header[0];
            selectedChip = "1".equals(header[1]);
            selectedInitialized = "1".equals(header[2]);
            selectedInitMode = PathRuleSpecial.normalize(header[3]);
            selectedAutomatic = "1".equals(header[4]);
            selectedAutoCreate = "1".equals(header[5]);
            selectedRevision = Math.max(0, Integer.parseInt(header[6]));
            selectedPresent = true;
            selectedKind = containerKind(selectedKey);
            selectedName = containerName(selectedKey, containers);
            lastRules = parse(lines.length > 1 ? lines[1] : "");
            lastInitialized = selectedInitialized;
            lastInitMode = selectedInitMode;
            lastAutomatic = selectedAutomatic;
            lastAutoCreate = selectedAutoCreate;
            lastRevision = selectedRevision;
        } catch (NumberFormatException ignored) {
            return;
        }
        for (PathRulesWindowController controller : windows()) {
            controller.onContainers(containers, selectedKey, selectedName);
        }
        // 服务端每个玩家只有一个“当前选中容器”。只把状态交给发起请求的实例；
        // 其它规则窗口保留自己的草稿，不因别人的加载/保存被覆盖。
        PathRulesWindowController target = pendingWindow;
        if (target != null && !pendingContainerKey.isEmpty()
                && pendingContainerKey.equals(selectedKey) && windows.contains(target)) {
            pendingContainerKey = "";
            pendingWindow = null;
            target.onContainerState(selectedKey, selectedKind, selectedName, lastChipId,
                    selectedInitialized, selectedInitMode, lastRules, selectedAutomatic,
                    selectedAutoCreate, selectedRevision, containers, true, "", "");
        }
    }

    public static List<Container> containers() {
        return containers;
    }

    public static String selectedKey() {
        return selectedKey;
    }

    public static String selectedName() {
        return selectedName;
    }

    public static boolean selectedPresent() {
        return selectedPresent;
    }

    /**
     * 从指定窗口实例加载容器。请求身份与窗口实例绑定，服务端回包只会落到这个实例。
     */
    static void requestContainer(PathRulesWindowController source, String key) {
        if (source == null || key == null || key.isBlank()) {
            return;
        }
        pendingWindow = source;
        pendingContainerKey = key;
        DiskClient.requestRuleContainer(key);
    }

    /** 保存/初始化后服务端会把该容器设为选中；只有发起实例可以接收这份权威快照。 */
    static void expectContainer(PathRulesWindowController source, String key) {
        pendingWindow = source;
        pendingContainerKey = key == null ? "" : key;
    }

    private static String containerKind(String key) {
        if (key == null) return "";
        int colon = key.indexOf(':');
        return colon < 0 ? "" : key.substring(0, colon);
    }

    private static String containerName(String key, List<Container> list) {
        for (Container container : list) {
            if (container.key().equals(key)) {
                return container.name();
            }
        }
        return "";
    }

    private static List<PathRule> parse(String encoded) {
        List<PathRule> rules = new ArrayList<>();
        if (encoded != null && !encoded.isEmpty()) {
            for (String line : encoded.split("\n")) {
                String[] parts = line.split("\t", 8);
                if (parts.length != 8) {
                    // 旧服务端/旧存档回包只有 7 个字段，按储存卡兼容。
                    parts = line.split("\t", 7);
                    if (parts.length != 7) {
                        continue;
                    }
                }
                String id = parts[0];
                if (!id.matches(PathRule.ID_PATTERN)) {
                    continue;
                }
                try {
                    boolean enabled = "1".equals(parts[1]);
                    int priority = Integer.parseInt(parts[2]);
                    String destination = parts[3] == null ? "" : parts[3].trim();
                    List<String> path = PathRulePath.decode(parts[4]);
                    PathRuleSpecial special = PathRuleSpecial.decode(parts[5]);
                    PathRuleTemplate template = PathRuleTemplate.decode(parts[6]);
                    String diskId = parts.length == 8 ? parts[7] : DiskId.CARD.wire();
                    if (path == null || template == null) {
                        continue;
                    }
                    if (special == null && PathRule.SPECIAL_ID.equals(id)) {
                        continue;
                    }
                    if (special != null && !PathRule.SPECIAL_ID.equals(id)) {
                        continue;
                    }
                    rules.add(new PathRule(id, template, destination, priority, enabled, special, path, diskId));
                } catch (NumberFormatException ignored) {
                    // 单条坏数据只丢弃这一条，不影响其它规则。
                }
            }
        }
        boolean hasRoot = false;
        for (PathRule rule : rules) {
            hasRoot |= rule.isRoot();
        }
        if (!hasRoot) {
            rules.add(defaultRoot());
        }
        return rules;
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    private static PathRule defaultRoot() {
        return new PathRule(PathRule.ROOT_ID, PathRuleStore.rootTemplate(), DiskFolder.ROOT_ID,
                PathRuleStore.ROOT_PRIORITY, true);
    }
}
