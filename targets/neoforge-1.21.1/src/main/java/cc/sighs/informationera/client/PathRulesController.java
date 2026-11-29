package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.net.DiskStateHandler;
import cc.sighs.informationera.server.PathRule;
import cc.sighs.informationera.server.PathRuleStore;
import cc.sighs.informationera.server.PathRuleTemplate;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Window;

import java.util.ArrayList;
import java.util.List;

/**
 * 路径规则窗口的生命周期与权威状态入口。
 *
 * <p>窗口和资源管理器同级：独立 Document、可拖动/缩放/最大化，不是覆盖在任务栏上的小面板。
 * 服务端每次状态包都会把规则快照送到这里；窗口打开时转交 {@link PathRulesWindowController}，
 * 未打开时也保留最后一份快照，重新开窗立即可用。
 *
 * <p>只有装了 Path Rules Chip 才会打开：芯片是服务端校验规则写入的硬性前提，没有它连保存
 * 都会失败，提前拦住比让玩家白填一遍更好。
 */
public final class PathRulesController {

    private static final String TEMPLATE = "screens/path-rules.html";

    private static PathRulesWindowController window;
    private static boolean viewportHookInstalled;
    private static List<PathRule> lastRules = List.of(defaultRoot());
    private static boolean lastAutomatic;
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
        controller.onServerState(lastRules, lastAutomatic, lastRevision, true, "", "");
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

    /** 服务端状态到达：规则快照 + 自动整理开关 + revision。 */
    public static void apply(String encoded, boolean automatic, int revision, boolean accepted,
                             String messageKey, String messageArg) {
        lastRules = parse(encoded);
        lastAutomatic = automatic;
        lastRevision = Math.max(0, revision);
        hasSnapshot = true;
        if (window != null) {
            window.onServerState(lastRules, lastAutomatic, lastRevision, accepted, messageKey, messageArg);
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

    static boolean lastAutomatic() {
        return lastAutomatic;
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
                String[] parts = line.split("\t", 5);
                if (parts.length != 5) {
                    continue;
                }
                PathRuleTemplate template = PathRuleTemplate.decode(parts[4]);
                if (template == null) {
                    continue;
                }
                String id = parts[0];
                if (!id.matches(PathRule.ID_PATTERN)) {
                    continue;
                }
                try {
                    boolean enabled = "1".equals(parts[1]);
                    int priority = Integer.parseInt(parts[2]);
                    String destination = PathRuleStore.sanitizePath(parts[3]);
                    if (destination == null) {
                        continue;
                    }
                    rules.add(new PathRule(id, template, destination, priority, enabled));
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

    private static PathRule defaultRoot() {
        return new PathRule(PathRule.ROOT_ID, PathRuleStore.rootTemplate(), DiskFolder.ROOT_ID,
                PathRuleStore.ROOT_PRIORITY, true);
    }
}
