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
import com.sighs.apricityui.init.Window;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 路径规则窗口的生命周期与权威状态入口。
 *
 * <p>窗口和资源管理器同级：独立 Document、可拖动/缩放/最大化，不是覆盖在任务栏上的小面板。
 * 服务端每次状态包都会把当前芯片的规则快照送到这里；窗口打开时转交
 * {@link PathRulesWindowController}，未打开时也保留最后一份快照，重新开窗立即可用。
 *
 * <p>状态以芯片身份为核心：换芯片时 chip id 变化，窗口必须丢掉上一枚芯片的草稿和选择，
 * 重新载入新芯片的规则；空白芯片则先显示初始化方式选择，不自动写入任何规则。
 */
public final class PathRulesController {

    private static final String TEMPLATE = "screens/path-rules.html";

    private static PathRulesWindowController window;
    private static boolean viewportHookInstalled;
    private static List<PathRule> lastRules = List.of(defaultRoot());
    private static UUID lastChipId;
    private static boolean lastInitialized;
    private static String lastInitMode = "";
    private static boolean lastAutomatic;
    private static boolean lastAutoCreate = true;
    private static int lastRevision;
    private static boolean hasSnapshot;

    private PathRulesController() {
    }

    /** 打开（或从最小化恢复）规则窗口。 */
    public static void open() {
        if (!DiskStateHandler.pathRuleChipInserted()) {
            DiskClient.showMessage("informationera.rules.chip_required", null);
            return;
        }
        if (window != null) {
            window.restore();
            return;
        }
        installViewportHook();
        Document document = ApricityUI.createDocument(TEMPLATE);
        if (document == null) {
            return;
        }
        document.setReloadPersistent(true);
        ExplorerTheme.apply(document);
        PathRulesWindowController controller = new PathRulesWindowController();
        controller.mount(document);
        window = controller;
        controller.onServerState(lastChipId, lastInitialized, lastInitMode, lastRules,
                lastAutomatic, lastAutoCreate, lastRevision, true, "", "");
        // 规则窗口可能先于资源管理器打开：主动问一次权威状态，目录树/候选才有内容。
        DiskClient.requestStatus();
    }

    /** 任务栏按钮：无窗口时打开；最小化时恢复；已显示时最小化（关闭走标题栏 ×）。 */
    public static void toggle() {
        if (window == null) {
            open();
        } else if (window.isMinimized()) {
            window.restore();
        } else {
            window.minimize();
        }
    }

    /** 芯片被拔掉、离开世界等场景：直接收掉窗口。 */
    public static void close() {
        if (window != null) {
            window.closeWindow();
        }
    }

    public static boolean isOpen() {
        return window != null;
    }

    /** 服务端状态到达：当前芯片身份、初始化状态、规则快照、两个开关与 revision。 */
    public static void apply(String encoded, String rawChipId, boolean initialized, String initMode,
                             boolean automatic, boolean autoCreate, int revision, boolean accepted,
                             String messageKey, String messageArg) {
        UUID chipId = parseUuid(rawChipId);
        boolean chipChanged = !Objects.equals(lastChipId, chipId);
        lastChipId = chipId;
        lastInitialized = initialized && chipId != null;
        lastInitMode = PathRuleSpecial.normalize(initMode);
        lastRules = parse(encoded);
        lastAutomatic = automatic;
        lastAutoCreate = autoCreate;
        lastRevision = Math.max(0, revision);
        hasSnapshot = true;
        if (window != null) {
            if (chipChanged) {
                // 换芯片：先丢弃上一枚芯片的草稿/选择/弹窗，再载入新芯片状态。
                window.onChipChanged(chipId);
            }
            window.onServerState(chipId, lastInitialized, lastInitMode, lastRules, lastAutomatic,
                    lastAutoCreate, lastRevision, accepted, messageKey, messageArg);
        }
    }

    /** 磁盘视图被替换（服务端状态刷新/换卡）：规则窗口里的目录树与候选需要重建。 */
    static void onViewReplaced() {
        if (window != null) {
            window.onViewReplaced();
        }
    }

    /** 任务栏切换主题后同步规则窗口：标题栏/弹窗也要跟着变色。 */
    static void applyTheme() {
        if (window != null) {
            window.applyTheme();
        }
    }

    /** 标签/创造标签页数据变化：筛选候选项需要重新读取。 */
    static void onFilterDataChanged() {
        if (window != null) {
            window.onFilterDataChanged();
        }
    }

    static void forgetWindow(PathRulesWindowController controller) {
        if (window == controller) {
            window = null;
        }
    }

    /** 每客户端 tick：语言切换/配置延迟写盘等低频刷新。 */
    public static void tick() {
        if (window != null) {
            window.tick();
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

    /** 视口变化时让规则窗口重新贴合；AUI 的 resize 监听只挂一次。 */
    private static void installViewportHook() {
        if (viewportHookInstalled) {
            return;
        }
        viewportHookInstalled = true;
        Window.window.addEventListener("resize", event -> {
            if (window != null) {
                window.adaptToViewport();
            }
        });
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
