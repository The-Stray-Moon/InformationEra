package cc.sighs.informationera.client;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.DriveKey;
import cc.sighs.informationera.server.PathRule;
import cc.sighs.informationera.server.PathRuleSpecial;
import cc.sighs.informationera.server.PathRulePath;
import cc.sighs.informationera.server.PathRuleRouter;
import cc.sighs.informationera.server.PathRuleStore;
import cc.sighs.informationera.server.RuleContainerKey;
import cc.sighs.informationera.util.ItemStacks;
import com.sighs.apricityui.element.Item;
import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static cc.sighs.informationera.client.FileExplorerText.t;

/**
 * 路径规则窗口：和文件资源管理器同等级的独立窗口（拖动/缩放/最大化/最小化），
 * 左侧是规则列表，右侧是完整筛选视图 + 目标文件夹 + 优先级 + 命中预览 + 校验与状态。
 *
 * <p>编辑器直接挂载 {@link ExplorerFilterPanel}：条件 chip、搜索、展开/去重、标签/模组/
 * 创造标签页/关键词的四类候选弹窗、高频/最近历史、模板 chip 与五区模板选择弹窗全部复用
 * 资源管理器的同一份实现，不存在“规则窗口专用的简化筛选”。
 *
 * <p>规则修改先在本地草稿里进行（{@link PathRuleDraftModel}），保存时整份提交；服务端按
 * revision 与规则 id 校验后回推权威快照。被拒时保留草稿并显示原因，不会用旧快照覆盖输入。
 */
final class PathRulesWindowController {

    /** 没有选中任何规则。 */
    private static final int NONE = -2;
    /** 选中永久存在的根目录兜底规则。 */
    private static final int ROOT = -1;
    /** 选中动态分类特殊规则：条件固定，但分类方式/分类树基准/启用状态可编辑。 */
    private static final int SPECIAL = -3;

    private static final double TITLEBAR_HEIGHT = 40;
    private static final double DEFAULT_WIDTH = 1120;
    private static final double DEFAULT_HEIGHT = 700;
    private static final int PREVIEW_LIMIT = 24;

    private enum Status { NORMAL, OK, ERROR }

    private final PathRuleDraftModel model = new PathRuleDraftModel();
    private final ExplorerFilterPanel filterPanel = new ExplorerFilterPanel(new ExplorerFilterPanel.Host() {
        @Override
        public Document document() {
            return document;
        }

        @Override
        public String searchText() {
            return editorSearch;
        }

        @Override
        public void setSearchText(String text) {
            editorSearch = text == null ? "" : text;
            Element field = document == null ? null : document.getElementById("pr-search");
            if (field != null) {
                field.setValue(editorSearch);
            }
        }

        @Override
        public List<VirtualFileSystem.Entry> filterScopeEntries(boolean includeSubfolders) {
            // 规则不绑定当前目录：候选与资源管理器的“展开所有子文件夹”使用同一批全盘物品。
            return allItems();
        }

        @Override
        public void onFilterChanged() {
            PathRulesWindowController.this.onFilterChanged();
        }

        @Override
        public void setStatusMessage(String message) {
            setStatus(message, Status.NORMAL);
        }

        @Override
        public void dismissTransientUi() {
            // 规则窗口没有物品提示/右键菜单；筛选弹窗本身由组件管理。
        }
    });

    private Document document;
    private Element window;
    private ExplorerFolderPicker folderPicker;

    private int selected = NONE;
    private boolean syncing;
    private boolean saving;
    private long savingSince;
    private boolean conflict;
    private boolean closeArmed;
    private boolean minimized;
    private boolean pendingTextUndo = true;
    private boolean pendingPriorityUndo = true;
    private boolean initDialogOpen;
    private boolean initSaving;
    private boolean initUseAutoCategorizationFolder = true;
    private String currentChipId = "";
    private String currentSourceKey = "";
    private String currentSourceKind = "";
    private String currentSourceName = "";
    private boolean currentSourceChip;
    private boolean chipInitialized;
    private String chipInitMode = "";
    private List<PathRulesController.Container> containers = List.of();
    private boolean containerDialogSaveMode;
    private String containerDialogKey = "";
    private boolean confirmDialogOpen;
    private Runnable confirmAction;
    private boolean forceNextState;

    private String editorSearch = "";
    private String editorName = "";
    private String statusText = "";
    private Status statusKind = Status.NORMAL;
    private List<VirtualFileSystem.Entry> previewEntries = List.of();

    private double windowX;
    private double windowY;
    private double windowWidth = DEFAULT_WIDTH;
    private double windowHeight = DEFAULT_HEIGHT;
    private final ExplorerWindowMode mode = new ExplorerWindowMode();

    private String interaction = "none";
    private String resizeHandle = "";
    private boolean interactionMoved;
    private double startMouseX;
    private double startMouseY;
    private double startWinX;
    private double startWinY;
    private double startWinW;
    private double startWinH;
    private double listWidth = 340;
    private double listStartWidth;

    PathRulesWindowController() {
    }

    Document document() {
        return document;
    }

    boolean isMinimized() {
        return minimized;
    }

    // ------------------------------------------------------------ 生命周期

    void mount(Document document) {
        this.document = document;
        this.window = document.getElementById("pr-window");
        this.folderPicker = new ExplorerFolderPicker(document);
        initGeometry();
        localizeStatic();
        bindStatic();
        bindKeyboard();
        filterPanel.bindDialogs();
        folderPicker.bind();
        promoteModalsToTopLayer();
        bindInitDialog();
        applyPaneWidths();
        resetBlankDocument();
    }

    void resetBlankDocument() {
        model.resetBlank();
        currentSourceKey = "";
        currentSourceKind = "";
        currentSourceName = "";
        currentSourceChip = false;
        chipInitialized = false;
        chipInitMode = "";
        currentChipId = "";
        selected = NONE;
        conflict = false;
        saving = false;
        initSaving = false;
        closeArmed = false;
        containerDialogKey = "";
        containerDialogSaveMode = false;
        confirmDialogOpen = false;
        confirmAction = null;
        forceNextState = false;
        hideContainerDialog();
        hideConfirmDialog();
        hideInitDialog();
        renderAll();
    }

    void closeWindow() {
        if (document == null) {
            return;
        }
        filterPanel.closeDialogs();
        folderPicker.close();
        // 关闭时总是记录几何：规则窗口是单实例，不存在多窗口互相覆盖的问题。
        ExplorerWindowState.remember(ExplorerWindowState.RULES,
                mode.normalFrame(visibleFrame()), mode.isMaximized());
        document.remove();
        document = null;
        window = null;
        PathRulesController.forgetWindow(this);
    }

    void restore() {
        if (minimized) {
            minimized = false;
            mode.restoreFromMinimize(visibleFrame(), document.getViewportSize());
            applyWindowGeometry();
            if (window != null) {
                window.setInlineStyleProperty("display", "flex");
            }
            setInitDialogDisplay(initDialogOpen);
        }
        renderAll();
    }

    void applyTheme() {
        if (document != null) {
            ExplorerTheme.apply(document);
        }
    }

    void onViewReplaced() {
        if (document == null) {
            return;
        }
        // 目录树/候选/预览都依赖最新磁盘视图；只刷新列表与元信息，不重建正在编辑的控件，
        // 避免服务端状态包把输入焦点冲掉。
        renderList();
        refreshEditorMeta();
        renderPreview();
    }

    /** 标签/创造标签页数据同步后：重建候选与预览，但不重建正在编辑的输入控件。 */
    void onFilterDataChanged() {
        if (document == null || selected < 0) {
            return;
        }
        filterPanel.onFilterDataChanged();
        refreshEditorMeta();
        renderPreview();
    }

    /** 客户端 tick：语言切换后重画，配置写入也在这里合并。 */
    void tick() {
        if (document == null) {
            return;
        }
        ExplorerPreferences.tick();
        if (saving && System.currentTimeMillis() - savingSince > 15_000L) {
            saving = false;
            setStatus(t("informationera.rules.save_timeout"), Status.ERROR);
            renderToolbar();
        }
        if (filterPanel.tickLanguage()) {
            localizeStatic();
            if (initDialogOpen) {
                selectInitMode(selectedInitMode());
            }
            renderAll();
        }
    }

    // ------------------------------------------------------------ 服务端状态

    /** 服务端容器列表更新；只刷新选择项，不改变当前草稿。 */
    void onContainers(List<PathRulesController.Container> list, String selectedKey, String selectedName) {
        if (document == null) {
            return;
        }
        containers = list == null ? List.of() : List.copyOf(list);
        if (selectedKey != null && !selectedKey.isEmpty()) {
            for (PathRulesController.Container container : containers) {
                if (container.key().equals(selectedKey)) {
                    currentSourceName = container.name();
                    break;
                }
            }
        }
        if (containerDialogKey != null && !containerDialogKey.isEmpty()) {
            renderContainerDialog();
        }
    }

    /** 服务端推送当前选中容器的权威快照。 */
    void onContainerState(String sourceKey, String kind, String name, UUID chipId,
                          boolean initialized, String initMode, List<PathRule> rules,
                          boolean automatic, boolean autoCreate, int revision,
                          List<PathRulesController.Container> list, boolean accepted,
                          String messageKey, String messageArg) {
        if (document == null) {
            return;
        }
        if (list != null) {
            containers = List.copyOf(list);
        }
        String nextSource = sourceKey == null ? "" : sourceKey;
        boolean sourceChanged = !nextSource.equals(currentSourceKey);
        if (sourceChanged) {
            conflict = false;
            closeArmed = false;
            selected = NONE;
        }
        currentSourceKey = nextSource;
        currentSourceKind = kind == null ? "" : kind;
        currentSourceName = name == null ? "" : name;
        currentSourceChip = "chip".equals(currentSourceKind);
        currentChipId = chipId == null ? "" : chipId.toString();
        chipInitialized = initialized;
        chipInitMode = PathRuleSpecial.normalize(initMode);
        boolean wasSaving = saving;
        saving = false;
        if (currentSourceKey.isEmpty()) {
            initSaving = false;
            resetBlankDocument();
            return;
        }
        if (currentSourceChip && !initialized) {
            initSaving = false;
            String root = rootDestination(rules);
            model.load(currentSourceKey, currentSourceKind, currentSourceName, chipId, false,
                    chipInitMode, false, autoCreate, revision, root, rules);
            conflict = false;
            selected = NONE;
            showInitDialog();
            if (accepted && messageKey != null && !messageKey.isBlank()) {
                setStatus(message(messageKey, messageArg), Status.OK);
            }
            renderAll();
            return;
        }
        if (initSaving) {
            initSaving = false;
            PathRuleSpecial mode = PathRuleSpecial.decode(chipInitMode);
            setStatus(t("informationera.rules.init_done",
                    mode == null ? t("informationera.rules.special.unknown") : t(mode.labelKey())), Status.OK);
        }
        hideInitDialog();
        String root = rootDestination(rules);
        List<String> rootPath = rootPath(rules);
        boolean force = forceNextState;
        forceNextState = false;
        if (force && !wasSaving) {
            model.load(currentSourceKey, currentSourceKind, currentSourceName, chipId,
                    initialized, chipInitMode, automatic, autoCreate, revision, root, rules);
            conflict = false;
            closeArmed = false;
            clampSelection();
            if (selected == ROOT || selected == SPECIAL) {
                clearFilterEditor();
            }
            pendingTextUndo = true;
            setStatus(t("informationera.rules.container_loaded"), Status.OK);
            renderAll();
            return;
        }
        if (wasSaving) {
            boolean acceptedSave = accepted
                    && (revision > model.revision()
                        || model.matchesDraft(chipId, initialized, chipInitMode, automatic,
                        autoCreate, root, rules));
            if (accepted && !acceptedSave) {
                saving = true;
                renderFooter();
                return;
            }
            if (acceptedSave) {
                model.load(currentSourceKey, currentSourceKind, currentSourceName, chipId,
                        initialized, chipInitMode, automatic, autoCreate, revision, root, rules);
                conflict = false;
                closeArmed = false;
                clampSelection();
                if (selected == ROOT || selected == SPECIAL) {
                    clearFilterEditor();
                }
                setStatus(t("informationera.rules.saved"), Status.OK);
                pendingTextUndo = true;
                renderAll();
            } else {
                if (revision > model.revision()) {
                    conflict = true;
                }
                setStatus(message(messageKey, messageArg), Status.ERROR);
                renderToolbar();
                renderList();
                renderFooter();
            }
            return;
        }
        PathRuleDraftModel.Sync sync = model.serverState(currentSourceKey, chipId, initialized,
                chipInitMode, automatic, autoCreate, revision, root, rules, accepted);
        if (sync == PathRuleDraftModel.Sync.RELOADED) {
            conflict = false;
            if (sourceChanged) {
                setStatus(t("informationera.rules.container_loaded"), Status.OK);
            }
            clampSelection();
            if (selected == ROOT || selected == SPECIAL) {
                clearFilterEditor();
            }
            pendingTextUndo = true;
            renderAll();
        } else if (sync == PathRuleDraftModel.Sync.CONFLICT) {
            conflict = true;
            setStatus(t("informationera.rules.conflict"), Status.ERROR);
            renderAll();
        }
    }

    private String message(String messageKey, String messageArg) {
        return messageKey == null || messageKey.isBlank()
                ? t("informationera.msg.rules_rejected")
                : (messageArg == null || messageArg.isBlank() ? t(messageKey) : t(messageKey, messageArg));
    }

    private static String rootDestination(List<PathRule> rules) {
        for (PathRule rule : rules) {
            if (rule.isRoot()) {
                return rule.destination();
            }
        }
        return "/";
    }

    private static List<String> rootPath(List<PathRule> rules) {
        for (PathRule rule : rules) {
            if (rule.isRoot()) {
                return rule.destinationPath();
            }
        }
        return List.of();
    }

    // ------------------------------------------------------------ 静态区域

    private void initGeometry() {
        Size viewport = document.getViewportSize();
        ExplorerWindowGeometry.Frame saved = ExplorerWindowState.frame(ExplorerWindowState.RULES);
        ExplorerWindowGeometry.Frame normal = saved == null
                ? ExplorerWindowGeometry.fit(new ExplorerWindowGeometry.Frame(
                        (viewport.width() - DEFAULT_WIDTH) / 2, (viewport.height() - DEFAULT_HEIGHT) / 2,
                        DEFAULT_WIDTH, DEFAULT_HEIGHT), viewport)
                : ExplorerWindowGeometry.fit(saved, viewport);
        if (ExplorerWindowState.maximized(ExplorerWindowState.RULES)) {
            mode.startMaximized(normal);
            applyFrame(ExplorerWindowGeometry.maximizedFrame(viewport));
        } else {
            applyFrame(normal);
        }
        applyWindowGeometry();
        updateMaximizeControl();
    }

    private void localizeStatic() {
        setText("pr-title", t("informationera.rules.window_title"));
        setText("pr-add-label", t("informationera.rules.new"));
        setText("pr-duplicate-label", t("informationera.rules.duplicate"));
        setText("pr-delete-label", t("informationera.rules.delete"));
        setText("pr-undo-label", t("informationera.rules.undo"));
        setText("pr-redo-label", t("informationera.rules.redo"));
        setText("pr-open-label", t("informationera.rules.open"));
        setText("pr-save-as-label", t("informationera.rules.save_as"));
        setText("pr-cancel-label", t("informationera.rules.discard"));
        setText("pr-list-title", t("informationera.rules.list_title"));
        setText("pr-automatic-label", t("informationera.rules.automatic_short"));
        setText("pr-auto-create-label", t("informationera.rules.auto_create_short"));
        Element automaticSwitch = document.getElementById("pr-automatic");
        if (automaticSwitch != null) {
            automaticSwitch.setAttribute("title", t("informationera.rules.automatic"));
        }
        Element autoCreateSwitch = document.getElementById("pr-auto-create");
        if (autoCreateSwitch != null) {
            autoCreateSwitch.setAttribute("title", t("informationera.rules.auto_create"));
        }
        setText("pr-chip-label", t("informationera.rules.chip_label"));
        setText("pr-init-title", t("informationera.rules.init_title"));
        setText("pr-init-desc", t("informationera.rules.init_desc"));
        setText("pr-init-confirm", t("informationera.rules.init_confirm"));
        setText("pr-init-cancel", t("informationera.rules.init_cancel"));
        setText("pr-init-option-tag", t("informationera.rules.special.tag"));
        setText("pr-init-option-mod", t("informationera.rules.special.mod"));
        setText("pr-init-option-tab", t("informationera.rules.special.tab"));
        setText("pr-init-option-initial", t("informationera.rules.special.initial"));
        setText("pr-init-help-tag", t("informationera.rules.special.tag_help"));
        setText("pr-init-help-mod", t("informationera.rules.special.mod_help"));
        setText("pr-init-help-tab", t("informationera.rules.special.tab_help"));
        setText("pr-init-help-initial", t("informationera.rules.special.initial_help"));
        setText("pr-init-auto-label", t("informationera.rules.special.auto_folder_label"));
        setText("pr-init-auto-help", t("informationera.rules.special.auto_folder_help"));
        Element min = document.getElementById("pr-min");
        if (min != null) {
            min.setAttribute("aria-label", t("informationera.fe.min"));
            min.setAttribute("title", t("informationera.fe.min"));
        }
        Element max = document.getElementById("pr-max");
        if (max != null) {
            max.setAttribute("aria-label", t("informationera.fe.max"));
            max.setAttribute("title", t("informationera.fe.max"));
        }
        Element close = document.getElementById("pr-close");
        if (close != null) {
            close.setAttribute("aria-label", t("informationera.fe.close"));
            close.setAttribute("title", t("informationera.fe.close"));
        }
        setTitle("pr-add", t("informationera.rules.new_tooltip"));
        setTitle("pr-duplicate", t("informationera.rules.duplicate_tooltip"));
        setTitle("pr-delete", t("informationera.rules.delete_tooltip"));
        setTitle("pr-undo", t("informationera.rules.undo_tooltip"));
        setTitle("pr-redo", t("informationera.rules.redo_tooltip"));
        setTitle("pr-open", t("informationera.rules.open_tooltip"));
        setTitle("pr-save-as", t("informationera.rules.save_as_tooltip"));
        setTitle("pr-cancel", t("informationera.rules.discard_tooltip"));
    }

    private void bindStatic() {
        if (window != null) {
            window.setInlineStyleProperty("display", "flex");
        }
        Element titlebar = document.getElementById("pr-titlebar");
        if (titlebar != null) {
            titlebar.addEventListener("mousedown", e -> {
                if (e instanceof MouseEvent me && me.button == 0) {
                    if (me.clickCount >= 2) {
                        toggleMaximize();
                    } else {
                        beginDrag(me.clientX, me.clientY);
                    }
                }
            });
        }
        bindClick("pr-min", this::toggleMinimize);
        bindClick("pr-max", this::toggleMaximize);
        bindClick("pr-close", this::requestClose);
        bindClick("pr-automatic", () -> {
            model.setAutomatic(!model.automatic());
            renderAll();
        });
        bindClick("pr-auto-create", () -> {
            model.setAutoCreateFolders(!model.autoCreateFolders());
            renderAll();
        });
        bindClick("pr-add", this::addRule);
        bindClick("pr-duplicate", this::duplicateRule);
        bindClick("pr-delete", this::deleteRule);
        bindClick("pr-undo", this::undo);
        bindClick("pr-redo", this::redo);
        bindClick("pr-open", this::openContainerDialog);
        bindClick("pr-save-as", this::openSaveToDialog);
        bindClick("pr-cancel", this::requestDiscard);
        bindContainerDialog();
        bindConfirmDialog();

        for (Element handle : document.querySelectorAll(".fe-resize")) {
            String handleName = handle.getAttribute("data-resize");
            handle.addEventListener("mousedown", e -> {
                if (e instanceof MouseEvent me && me.button == 0) {
                    beginResize(handleName, me.clientX, me.clientY);
                }
            });
        }
        Element listResizer = document.getElementById("pr-list-resizer");
        if (listResizer != null) {
            listResizer.addEventListener("mousedown", e -> {
                if (e instanceof MouseEvent me && me.button == 0) {
                    beginResize("list", me.clientX, me.clientY);
                }
            });
        }
        document.addEventListener("mousemove", e -> {
            if (e instanceof MouseEvent me && !"none".equals(interaction)) {
                onInteractionMove(me);
            }
        });
        document.addEventListener("mouseup", e -> {
            if (e instanceof MouseEvent && !"none".equals(interaction)) {
                endInteraction();
            }
        });
    }

    private void bindClick(String id, Runnable action) {
        Element element = document.getElementById(id);
        if (element != null) {
            element.addEventListener("click", e -> {
                e.stopPropagation();
                if ("true".equals(element.getAttribute("aria-disabled"))) {
                    return;
                }
                action.run();
            });
        }
    }

    /**
     * 规则窗口里的模态统一提升到 AUI top layer。
     *
     * <p>规则窗口和资源管理器是不同 Document，弹窗又叠加了 translateZ；Document 的基础深度
     * 会随同时打开的窗口数量变化，固定 translateZ 可能把弹窗推出裁剪范围，表现为只看见遮罩。
     * top layer 在文档末尾绘制并关闭深度测试，不依赖当前 Document 的基础深度。
     */
    private void promoteModalsToTopLayer() {
        String[] ids = {
                "fe-filter-dialog-overlay", "fe-filter-dialog",
                "fe-template-save-overlay", "fe-template-save-dialog",
                "pr-folder-overlay", "pr-folder-dialog",
                "pr-container-overlay",
                "pr-confirm-overlay",
                "pr-init-overlay", "pr-init-dialog"
        };
        for (String id : ids) {
            Element element = document.getElementById(id);
            if (element != null) {
                element.setTopLayer(true);
            }
        }
    }

    /**
     * 初始化弹窗：只在服务端明确给出“芯片未初始化”时显示。玩家必须主动选择四种分类方式之一，
     * 芯片插入时不会自动写入规则。
     */
    private void bindInitDialog() {
        Element confirm = document.getElementById("pr-init-confirm");
        if (confirm != null) {
            confirm.addEventListener("click", e -> {
                e.stopPropagation();
                if (initSaving) {
                    return;
                }
                String mode = selectedInitMode();
                UUID chip = parseUuid(currentChipId);
                if (mode.isEmpty()) {
                    setStatus(t("informationera.rules.init_choose"), Status.ERROR);
                    return;
                }
                if (chip == null) {
                    setStatus(t("informationera.rules.waiting_state"), Status.ERROR);
                    return;
                }
                initSaving = true;
                confirm.setAttribute("aria-disabled", "true");
                confirm.getClassList().add("disabled");
                setStatus(t("informationera.rules.init_saving"), Status.NORMAL);
                PathRulesController.expectContainer(RuleContainerKey.chip(chip));
                DiskClient.initializePathRuleChip(chip, mode, initUseAutoCategorizationFolder);
            });
        }
        Element cancel = document.getElementById("pr-init-cancel");
        if (cancel != null) {
            cancel.addEventListener("click", e -> {
                e.stopPropagation();
                // 初始化不是强制阻断：玩家可以先关掉窗口，芯片保持空白。
                hideInitDialog();
            });
        }
        for (Element option : document.querySelectorAll(".pr-init-option")) {
            option.addEventListener("click", e -> {
                e.stopPropagation();
                selectInitMode(option.getAttribute("data-mode"));
            });
        }
        Element autoFolder = document.getElementById("pr-init-auto-folder");
        if (autoFolder != null) {
            autoFolder.addEventListener("change", e -> {
                e.stopPropagation();
                initUseAutoCategorizationFolder = autoFolder.isChecked();
            });
        }
        Element autoFolderRow = document.getElementById("pr-init-auto-row");
        if (autoFolderRow != null) {
            autoFolderRow.addEventListener("click", e -> e.stopPropagation());
        }
    }

    private void setInitUseAutoCategorizationFolder(boolean enabled) {
        initUseAutoCategorizationFolder = enabled;
        Element checkbox = document.getElementById("pr-init-auto-folder");
        if (checkbox != null) {
            checkbox.setChecked(enabled);
        }
    }

    private void selectInitMode(String mode) {
        String normalized = PathRuleSpecial.normalize(mode);
        for (Element option : document.querySelectorAll(".pr-init-option")) {
            boolean on = normalized.equals(option.getAttribute("data-mode"));
            option.getClassList().remove("selected");
            option.setAttribute("aria-checked", on ? "true" : "false");
            if (on) {
                option.getClassList().add("selected");
            }
        }
        Element note = document.getElementById("pr-init-mode-note");
        if (note != null) {
            PathRuleSpecial special = PathRuleSpecial.decode(normalized);
            note.setTextContent(special == null ? "" : t(special.helpKey()));
        }
    }

    private String selectedInitMode() {
        for (Element option : document.querySelectorAll(".pr-init-option")) {
            if ("true".equals(option.getAttribute("aria-checked"))) {
                return PathRuleSpecial.normalize(option.getAttribute("data-mode"));
            }
        }
        return "";
    }

    private void showInitDialog() {
        if (PathRuleChipInitPrompt.isOpenFor(currentChipId)) {
            // 设备界面的自动初始化弹窗已经在显示，规则窗口不要叠加第二份。
            renderToolbar();
            renderList();
            renderDetail();
            renderFooter();
            return;
        }
        boolean first = !initDialogOpen;
        initDialogOpen = true;
        initSaving = false;
        setInitDialogDisplay(!minimized);
        if (first) {
            selectInitMode(PathRuleSpecial.TAG);
            setInitUseAutoCategorizationFolder(true);
        }
        Element confirm = document.getElementById("pr-init-confirm");
        if (confirm != null) {
            confirm.setAttribute("aria-disabled", "false");
            confirm.getClassList().remove("disabled");
        }
        renderToolbar();
        renderList();
        renderDetail();
        renderFooter();
    }

    private void hideInitDialog() {
        initDialogOpen = false;
        initSaving = false;
        setInitDialogDisplay(false);
        renderToolbar();
        renderFooter();
    }

    private void setInitDialogDisplay(boolean visible) {
        Element overlay = document.getElementById("pr-init-overlay");
        Element dialog = document.getElementById("pr-init-dialog");
        if (overlay != null) {
            overlay.setInlineStyleProperty("display", visible ? "block" : "none");
        }
        if (dialog != null) {
            dialog.setInlineStyleProperty("display", visible ? "flex" : "none");
        }
    }

    void onChipChanged(UUID chipId) {
        // 换芯片/拔芯片：上一枚芯片的草稿、选择、草稿弹窗全部作废，避免把规则写到新芯片上。
        saving = false;
        conflict = false;
        closeArmed = false;
        initSaving = false;
        filterPanel.closeDialogs();
        folderPicker.close();
        selected = NONE;
        currentChipId = chipId == null ? "" : chipId.toString();
        chipInitialized = false;
        chipInitMode = "";
        model.load(chipId, false, "", false, true, 0, "/", List.of());
        hideInitDialog();
        renderAll();
    }

    private void bindKeyboard() {
        document.addEventListener("keydown", e -> {
            if (!(e instanceof KeyEvent ke)) {
                return;
            }
            String key = ke.key == null ? "" : ke.key;
            boolean ctrl = ke.controlKey;
            boolean shift = ke.shiftKey;
            boolean typing = isTextInputFocused();
            if (ctrl && "o".equalsIgnoreCase(key)) {
                e.stopPropagation();
                openContainerDialog();
                return;
            }
            if (ctrl && "s".equalsIgnoreCase(key)) {
                e.stopPropagation();
                openSaveToDialog();
                return;
            }
            if (!typing && ctrl && "z".equalsIgnoreCase(key)) {
                e.stopPropagation();
                if (shift) {
                    redo();
                } else {
                    undo();
                }
                return;
            }
            if (!typing && ctrl && "y".equalsIgnoreCase(key)) {
                e.stopPropagation();
                redo();
                return;
            }
            if (!typing && ctrl && "d".equalsIgnoreCase(key)) {
                e.stopPropagation();
                duplicateRule();
                return;
            }
            if (!typing && ("Delete".equalsIgnoreCase(key) || "Backspace".equalsIgnoreCase(key))) {
                if (selected >= 0) {
                    e.stopPropagation();
                    deleteRule();
                }
                return;
            }
            if ("Escape".equalsIgnoreCase(key)) {
                if (confirmDialogOpen) {
                    hideConfirmDialog();
                    return;
                }
                if (isContainerDialogOpen()) {
                    hideContainerDialog();
                    return;
                }
                if (initDialogOpen) {
                    hideInitDialog();
                    return;
                }
                if (filterPanel.isDialogOpen() || filterPanel.isSaveDialogOpen() || folderPicker.isOpen()) {
                    return;
                }
                requestClose();
            }
        });
    }

    private boolean isTextInputFocused() {
        Element active = document == null ? null : document.getActiveElement();
        if (active == null || active.tagName == null) {
            return false;
        }
        String tag = active.tagName.toLowerCase(Locale.ROOT);
        return tag.equals("input") || tag.equals("textarea") || tag.equals("select");
    }

    // ------------------------------------------------------------ 渲染：标题/工具栏/列表

    private void renderAll() {
        renderTitle();
        renderToolbar();
        renderList();
        renderDetail();
        renderFooter();
    }

    private void renderTitle() {
        setText("pr-title", t("informationera.rules.window_title"));
        if (!model.hasDocument()) {
            setText("pr-subtitle", t("informationera.rules.no_document"));
            Element emptyChip = document.getElementById("pr-chip-info");
            if (emptyChip != null) {
                emptyChip.setTextContent("");
                emptyChip.setAttribute("title", "");
            }
            Element emptyDirty = document.getElementById("pr-title-dirty");
            if (emptyDirty != null) {
                emptyDirty.setInlineStyleProperty("display", "none");
            }
            return;
        }
        setText("pr-subtitle", t("informationera.rules.window_subtitle", model.size()));
        Element chip = document.getElementById("pr-chip-info");
        if (chip != null) {
            String name = currentSourceName.isBlank()
                    ? t("informationera.rules.container_none") : currentSourceName;
            String mode = currentSourceChip
                    ? (chipInitialized ? specialModeLabel(chipInitMode)
                            : t("informationera.rules.chip_uninitialized"))
                    : t("informationera.rules.container_relative");
            chip.setTextContent(name + " · " + mode);
            chip.setAttribute("title", name);
        }
        Element dirty = document.getElementById("pr-title-dirty");
        if (dirty != null) {
            boolean show = model.isDirty() || conflict || saving;
            dirty.setInlineStyleProperty("display", show ? "inline-flex" : "none");
            dirty.setTextContent(saving ? t("informationera.rules.saving_short")
                    : conflict ? t("informationera.rules.conflict_short")
                    : t("informationera.rules.unsaved"));
            dirty.setAttribute("title", conflict ? t("informationera.rules.conflict")
                    : t("informationera.rules.unsaved_tooltip"));
        }
    }

    private void renderToolbar() {
        boolean document = model.hasDocument();
        boolean editable = document && chipInitialized && !initDialogOpen;
        boolean hasRule = document && selected >= 0;
        setDisabled("pr-add", !editable || model.size() >= PathRuleDraftModel.MAX_RULES);
        setDisabled("pr-duplicate", !editable || !hasRule || model.size() >= PathRuleDraftModel.MAX_RULES);
        setDisabled("pr-delete", !editable || !hasRule);
        setDisabled("pr-undo", !editable || !model.canUndo());
        setDisabled("pr-redo", !editable || !model.canRedo());
        setDisabled("pr-cancel", !editable || (!model.isDirty() && !conflict));
        setDisabled("pr-save-as", !document || saving || conflict);
        renderSwitch("pr-automatic", document && model.automatic(), editable);
        renderSwitch("pr-auto-create", document && model.autoCreateFolders(), editable);
        setText("pr-list-count", document ? String.valueOf(model.size()) : "");
        setText("pr-list-foot", document ? t("informationera.rules.root_hint") : "");
    }

    private void renderSwitch(String id, boolean on, boolean editable) {
        Element element = document.getElementById(id);
        if (element == null) {
            return;
        }
        element.setAttribute("aria-checked", on ? "true" : "false");
        element.setAttribute("aria-disabled", editable ? "false" : "true");
        Element knob = element.querySelector(".fe-filter-switch");
        if (knob != null) {
            knob.setAttribute("aria-checked", on ? "true" : "false");
            if (on) {
                knob.getClassList().add("on");
            } else {
                knob.getClassList().remove("on");
            }
        }
    }

    private void renderList() {
        Element list = document.getElementById("pr-list");
        if (list == null) {
            return;
        }
        if (!model.hasDocument()) {
            list.setInnerHTML("<div class=\"pr-list-empty\">"
                    + escape(t("informationera.rules.no_document_hint")) + "</div>");
            return;
        }
        double scroll = list.getScrollTop();
        StringBuilder sb = new StringBuilder();
        if (conflict) {
            sb.append("<div class=\"pr-conflict-banner\">")
              .append(escape(t("informationera.rules.conflict_banner")))
              .append("<button class=\"pr-conflict-reload button button-normal button-small\" type=\"button\">")
              .append(escape(t("informationera.rules.reload"))).append("</button></div>");
        }
        if (model.size() == 0) {
            sb.append("<div class=\"pr-list-empty\">").append(escape(t("informationera.rules.empty")))
              .append("</div>");
        }
        for (int i = 0; i < model.size(); i++) {
            appendRuleRow(sb, i);
        }
        if (chipInitialized) {
            if (model.hasSpecial()) {
                appendSpecialRow(sb);
            }
        }
        appendRootRow(sb);
        list.setInnerHTML(sb.toString());
        list.setScrollTop(scroll);
        bindListRows(list);

        Element conflictReload = list.querySelector(".pr-conflict-reload");
        if (conflictReload != null) {
            conflictReload.addEventListener("click", e -> {
                e.stopPropagation();
                openContainerDialog();
            });
        }
    }

    /** 列表里的启用状态：复用项目/AUI 的 checkbox 外观，单击勾选/取消。 */
    private void appendRuleStateCheckbox(StringBuilder sb, String dataAttribute, boolean enabled) {
        sb.append("<span class=\"pr-rule-check checkbox").append(enabled ? " on" : "")
          .append("\" ").append(dataAttribute).append(" role=\"checkbox\" aria-checked=\"")
          .append(enabled ? "true" : "false").append("\" title=\"")
          .append(escape(t("informationera.rules.enable_tooltip"))).append("\"></span>");
    }

    private void appendRuleRow(StringBuilder sb, int index) {
        PathRuleDraftModel.Rule rule = model.rule(index);
        if (rule == null) {
            return;
        }
        boolean invalid = !portablePathValid(rule.destinationPath)
                || rule.template.name.isBlank()
                || !PathRuleDraftModel.hasCondition(rule.template);
        sb.append("<div class=\"pr-rule-row").append(index == selected ? " selected" : "")
          .append(rule.enabled ? " enabled" : " disabled")
          .append(invalid ? " invalid" : "")
          .append("\" data-index=\"").append(index).append("\" role=\"option\" tabindex=\"0\" title=\"")
          .append(escape(rule.template.name)).append("\">");
        appendRuleStateCheckbox(sb, "data-check-index=\"" + index + "\"", rule.enabled);
        sb.append("<div class=\"pr-rule-body\">");
        sb.append("<div class=\"pr-rule-line\">");
        sb.append("<span class=\"pr-rule-name\">").append(escape(ruleName(rule))).append("</span>");
        if (invalid) {
            sb.append("<span class=\"pr-rule-flag pr-rule-flag-error\" title=\"")
              .append(escape(t("informationera.rules.badge_invalid"))).append("\"></span>");
        }
        sb.append("<span class=\"pr-rule-priority\">")
          .append(escape(t("informationera.rules.priority_short", rule.priority))).append("</span>");
        sb.append("</div>");
        sb.append("<div class=\"pr-rule-meta\">")
          .append("<span class=\"pr-rule-dest\">")
          .append(escape(PathRulePath.canonical(rule.destinationPath)))
          .append("</span></div>");
        sb.append("</div>");
        sb.append("<div class=\"pr-rule-actions\">");
        sb.append("<button class=\"pr-rule-btn\" type=\"button\" data-move=\"").append(index).append(":-1\" title=\"")
          .append(escape(t("informationera.rules.move_up"))).append("\" aria-label=\"")
          .append(escape(t("informationera.rules.move_up"))).append("\">↑</button>");
        sb.append("<button class=\"pr-rule-btn\" type=\"button\" data-move=\"").append(index).append(":1\" title=\"")
          .append(escape(t("informationera.rules.move_down"))).append("\" aria-label=\"")
          .append(escape(t("informationera.rules.move_down"))).append("\">↓</button>");
        sb.append("</div>");
        sb.append("</div>");
    }

    /**
     * 特殊动态分类规则：条件/目标/优先级由服务端固定，分类方式、分类树基准与绑定磁盘可编辑。
     * 它的优先级低于所有用户规则、高于根兜底，因此用户规则可以覆盖特定物品。
     */
    private void appendSpecialRow(StringBuilder sb) {
        boolean enabled = model.specialEnabled();
        sb.append("<div class=\"pr-rule-row pr-rule-special").append(selected == SPECIAL ? " selected" : "")
          .append(enabled ? " enabled" : " disabled")
          .append("\" data-index=\"").append(SPECIAL).append("\" role=\"option\" tabindex=\"0\">");
        appendRuleStateCheckbox(sb, "data-check-special=\"1\"", enabled);
        sb.append("<div class=\"pr-rule-body\">");
        sb.append("<div class=\"pr-rule-line\">");
        sb.append("<span class=\"pr-rule-name\">").append(escape(t("informationera.rules.special.name"))).append("</span>");
        sb.append("<span class=\"pr-rule-priority\">")
          .append(escape(t("informationera.rules.priority_short", PathRuleStore.SPECIAL_PRIORITY)))
          .append("</span></div>");
        sb.append("<div class=\"pr-rule-meta\">")
          .append("<span class=\"pr-rule-dest\">").append(escape(specialModeLabel(model.initMode()))).append("</span>")
          .append("<span class=\"pr-rule-base\">")
          .append(escape(specialBaseLabel(model.specialUseAutoCategorizationFolder()))).append("</span></div>");
        sb.append("</div><div class=\"pr-rule-actions\"></div></div>");
    }

    private void appendRootRow(StringBuilder sb) {
        boolean valid = portablePathValid(model.rootDestinationPath());
        sb.append("<div class=\"pr-rule-row pr-rule-root").append(selected == ROOT ? " selected" : "")
          .append(valid ? "" : " invalid")
          .append("\" data-index=\"").append(ROOT).append("\" role=\"option\" tabindex=\"0\">");
        sb.append("<span class=\"pr-rule-lock\" title=\"").append(escape(t("informationera.rules.root_locked")))
          .append("\">🔒</span>");
        sb.append("<div class=\"pr-rule-body\">");
        sb.append("<div class=\"pr-rule-line\">");
        sb.append("<span class=\"pr-rule-name\">").append(escape(t("informationera.rules.root_name"))).append("</span>");
        if (!valid) {
            sb.append("<span class=\"pr-rule-flag pr-rule-flag-warn\" title=\"")
              .append(escape(t("informationera.rules.badge_root_reset"))).append("\"></span>");
        }
        sb.append("<span class=\"pr-rule-priority\">")
          .append(escape(t("informationera.rules.priority_short", PathRuleStore.ROOT_PRIORITY)))
          .append("</span></div>");
        sb.append("<div class=\"pr-rule-meta\">")
          .append("<span class=\"pr-rule-dest\">")
          .append(escape(PathRulePath.canonical(model.rootDestinationPath())))
          .append("</span></div>");
        sb.append("</div><div class=\"pr-rule-actions\"></div></div>");
    }

    private void bindListRows(Element list) {
        for (Element row : list.querySelectorAll(".pr-rule-row")) {
            String raw = row.getAttribute("data-index");
            int index = parseInt(raw, NONE);
            row.addEventListener("click", e -> {
                e.stopPropagation();
                select(index);
            });
            row.addEventListener("keydown", e -> {
                if (e instanceof KeyEvent ke && ("Enter".equals(ke.key) || " ".equals(ke.key))) {
                    e.stopPropagation();
                    select(index);
                }
            });
        }
        for (Element check : list.querySelectorAll("[data-check-index]")) {
            int index = parseInt(check.getAttribute("data-check-index"), NONE);
            check.addEventListener("click", e -> {
                e.stopPropagation();
                boolean next = !"true".equals(check.getAttribute("aria-checked"));
                if (index >= 0 && model.setEnabled(index, next)) {
                    closeArmed = false;
                    renderAll();
                }
            });
        }
        for (Element check : list.querySelectorAll("[data-check-special]")) {
            check.addEventListener("click", e -> {
                e.stopPropagation();
                boolean next = !"true".equals(check.getAttribute("aria-checked"));
                if (model.setSpecialEnabled(next)) {
                    closeArmed = false;
                    renderAll();
                }
            });
        }
        for (Element button : list.querySelectorAll("[data-move]")) {
            String raw = button.getAttribute("data-move");
            if (raw == null) {
                continue;
            }
            String[] parts = raw.split(":");
            int index = parseInt(parts[0], NONE);
            int delta = parts.length > 1 ? parseInt(parts[1], 0) : 0;
            button.addEventListener("click", e -> {
                e.stopPropagation();
                if (model.move(index, delta)) {
                    selected = index + delta;
                    closeArmed = false;
                    renderAll();
                }
            });
        }
    }

    // ------------------------------------------------------------ 渲染：详情与编辑器

    private void renderDetail() {
        Element detail = document.getElementById("pr-detail");
        if (detail == null) {
            return;
        }
        if (!model.hasDocument()) {
            detail.setInnerHTML("<div class=\"pr-detail-empty\">"
                    + escape(t("informationera.rules.no_document_detail")) + "</div>");
            return;
        }
        if (selected == NONE) {
            detail.setInnerHTML("<div class=\"pr-detail-empty\">"
                    + escape(t("informationera.rules.no_selection")) + "</div>");
            return;
        }
        if (!chipInitialized) {
            detail.setInnerHTML("<div class=\"pr-detail-empty\">"
                    + escape(t("informationera.rules.init_required")) + "</div>");
            return;
        }
        if (selected == ROOT) {
            detail.setInnerHTML(rootEditorHtml());
            bindRootEditor();
            refreshEditorMeta();
            renderPreview();
            return;
        }
        if (selected == SPECIAL) {
            detail.setInnerHTML(specialEditorHtml());
            bindSpecialEditor();
            refreshEditorMeta();
            renderPreview();
            return;
        }
        PathRuleDraftModel.Rule rule = model.rule(selected);
        if (rule == null) {
            selected = NONE;
            renderDetail();
            return;
        }
        editorName = rule.template.name;
        editorSearch = rule.template.search;
        detail.setInnerHTML(userEditorHtml(rule));
        bindUserEditor();
        syncing = true;
        try {
            filterPanel.loadTemplate(rule.template);
        } finally {
            syncing = false;
        }
        refreshEditorMeta();
        renderPreview();
    }

    private String userEditorHtml(PathRuleDraftModel.Rule rule) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"pr-editor\">");
        sb.append("<div class=\"pr-editor-head\">");
        sb.append("<span class=\"pr-editor-title\">").append(escape(t("informationera.rules.editor_title"))).append("</span>");
        sb.append("<input class=\"form-input-2 pr-name-input\" id=\"pr-name\" type=\"text\" value=\"")
          .append(escape(rule.template.name)).append("\" placeholder=\"")
          .append(escape(t("informationera.rules.name_placeholder"))).append("\" title=\"")
          .append(escape(t("informationera.rules.name_tooltip"))).append("\">");
        sb.append("<span class=\"pr-editor-id\">")
          .append(escape(rule.id.isBlank() ? t("informationera.rules.new_rule_id") : "#" + rule.id))
          .append("</span>");
        sb.append("<span class=\"pr-editor-enabled\" id=\"pr-editor-enabled\" role=\"switch\" aria-checked=\"")
          .append(rule.enabled ? "true" : "false").append("\" title=\"")
          .append(escape(t("informationera.rules.enable_tooltip"))).append("\">")
          .append("<span class=\"pr-editor-switch switch").append(rule.enabled ? " on" : "").append("\"></span>")
          .append("<span>").append(escape(t("informationera.rules.enabled"))).append("</span></span>");
        sb.append("</div>");
        sb.append("<div class=\"pr-editor-columns\">");

        sb.append("<div class=\"pr-editor-main\">");
        sb.append("<div class=\"pr-section-head\"><span class=\"pr-section-title\">")
          .append(escape(t("informationera.rules.conditions_title"))).append("</span>")
          .append("<button class=\"pr-template-pick button button-normal button-small\" id=\"pr-template-pick\" type=\"button\" title=\"")
          .append(escape(t("informationera.rules.template_tooltip"))).append("\">")
          .append(escape(t("informationera.rules.template_pick"))).append(" ▾</button></div>");
        sb.append("<div class=\"pr-search-wrap\"><input class=\"form-input-2\" id=\"pr-search\" type=\"text\" value=\"")
          .append(escape(editorSearch)).append("\" placeholder=\"")
          .append(escape(t("informationera.rules.search_placeholder"))).append("\" title=\"")
          .append(escape(t("informationera.rules.search_tooltip"))).append("\">");
        sb.append("<svg class=\"fe-search-icon\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\"><circle cx=\"11\" cy=\"11\" r=\"7\"/><line x1=\"21\" y1=\"21\" x2=\"16.65\" y2=\"16.65\"/></svg></div>");
        sb.append("<div class=\"fe-filter-pane pr-filter-pane\" id=\"fe-filter-pane\"></div>");
        sb.append("<div class=\"pr-summary\" id=\"pr-summary\"></div>");
        sb.append("<div class=\"pr-card-help\">").append(escape(t("informationera.rules.flags_note")))
          .append("</div>");
        sb.append("</div>");

        sb.append("<div class=\"pr-editor-side\">");
        sb.append("<div class=\"pr-card\"><div class=\"pr-card-title\">")
          .append(escape(t("informationera.rules.destination_title"))).append("</div>");
        sb.append("<div class=\"pr-destination-row\"><input class=\"form-input-2 pr-destination-path\" id=\"pr-destination-path\" type=\"text\" value=\"")
          .append(escape(PathRulePath.canonical(rule.destinationPath))).append("\">")
          .append("<button class=\"pr-browse button button-normal button-small\" id=\"pr-browse\" type=\"button\" title=\"")
          .append(escape(t("informationera.rules.browse_tooltip"))).append("\">")
          .append(escape(t("informationera.rules.browse"))).append("</button></div>");
        sb.append("<div class=\"pr-card-help\">").append(escape(t("informationera.rules.destination_help")))
          .append("</div></div>");

        sb.append("<div class=\"pr-card\"><div class=\"pr-card-title\">")
          .append(escape(t("informationera.rules.priority_title"))).append("</div>");
        sb.append("<div class=\"pr-priority-row\">")
          .append("<input class=\"form-input-2 pr-priority-input\" id=\"pr-priority\" type=\"number\" min=\"-10000\" max=\"10000\" value=\"")
          .append(rule.priority).append("\" title=\"").append(escape(t("informationera.rules.priority_tooltip")))
          .append("\">")
          .append("<button class=\"pr-rule-btn\" id=\"pr-up\" type=\"button\" title=\"")
          .append(escape(t("informationera.rules.move_up"))).append("\" aria-label=\"")
          .append(escape(t("informationera.rules.move_up"))).append("\">↑</button>")
          .append("<button class=\"pr-rule-btn\" id=\"pr-down\" type=\"button\" title=\"")
          .append(escape(t("informationera.rules.move_down"))).append("\" aria-label=\"")
          .append(escape(t("informationera.rules.move_down"))).append("\">↓</button>")
          .append("</div>");
        sb.append("<div class=\"pr-card-help\">").append(escape(t("informationera.rules.priority_help")))
          .append("</div></div>");

        sb.append("<div class=\"pr-card\"><div class=\"pr-card-title\">")
          .append(escape(t("informationera.rules.preview_title"))).append("</div>")
          .append("<div id=\"pr-preview\"></div></div>");
        sb.append("<div class=\"pr-issues\" id=\"pr-issues\"></div>");
        sb.append("<div class=\"pr-rule-status\" id=\"pr-rule-status\"></div>");
        sb.append("</div>");

        sb.append("</div></div>");
        return sb.toString();
    }

    private String rootEditorHtml() {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"pr-editor pr-editor-root\">");
        sb.append("<div class=\"pr-editor-head\">");
        sb.append("<span class=\"pr-editor-title\">🔒 ").append(escape(t("informationera.rules.root_name"))).append("</span>");
        sb.append("<span class=\"pr-editor-id\">#").append(escape(PathRule.ROOT_ID)).append("</span>");
        sb.append("</div>");
        sb.append("<div class=\"pr-root-note\">").append(escape(t("informationera.rules.root_help"))).append("</div>");
        sb.append("<div class=\"pr-card\"><div class=\"pr-card-title\">")
          .append(escape(t("informationera.rules.destination_title"))).append("</div>");
        sb.append("<div class=\"pr-destination-row\"><input class=\"form-input-2 pr-destination-path\" id=\"pr-destination-path\" type=\"text\" value=\"")
          .append(escape(PathRulePath.canonical(model.rootDestinationPath()))).append("\">")
          .append("<button class=\"pr-browse button button-normal button-small\" id=\"pr-browse\" type=\"button\" title=\"")
          .append(escape(t("informationera.rules.browse_tooltip"))).append("\">")
          .append(escape(t("informationera.rules.browse"))).append("</button></div>");
        sb.append("<div class=\"pr-card-help\">").append(escape(t("informationera.rules.root_destination_help")))
          .append("</div></div>");
        sb.append("<div class=\"pr-card\"><div class=\"pr-card-title\">")
          .append(escape(t("informationera.rules.preview_title"))).append("</div>")
          .append("<div id=\"pr-preview\"></div></div>");
        sb.append("<div class=\"pr-issues\" id=\"pr-issues\"></div>");
        sb.append("</div>");
        return sb.toString();
    }

    private String specialEditorHtml() {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"pr-editor pr-editor-special\">");
        sb.append("<div class=\"pr-editor-head\">");
        sb.append("<span class=\"pr-editor-title\">").append(escape(t("informationera.rules.special.name"))).append("</span>");
        sb.append("<span class=\"pr-editor-id\">#").append(escape(PathRule.SPECIAL_ID)).append("</span>");
        sb.append("<span class=\"pr-editor-enabled switch").append(model.specialEnabled() ? " on" : "")
          .append("\" id=\"pr-special-enabled\" role=\"switch\" aria-checked=\"")
          .append(model.specialEnabled() ? "true" : "false").append("\" tabindex=\"0\" title=\"")
          .append(escape(t("informationera.rules.enable_tooltip"))).append("\">")
          .append(escape(t("informationera.rules.enabled"))).append("</span>");
        sb.append("</div>");
        sb.append("<div class=\"pr-root-note\">").append(escape(t("informationera.rules.special.help"))).append("</div>");
        sb.append("<div class=\"pr-card\"><div class=\"pr-card-title\">")
          .append(escape(t("informationera.rules.special.mode_title"))).append("</div>")
          .append("<div class=\"segmented pr-special-mode-options\" role=\"radiogroup\" aria-label=\"")
          .append(escape(t("informationera.rules.special.mode_title"))).append("\">");
        appendSpecialModeOption(sb, PathRuleSpecial.TAG);
        appendSpecialModeOption(sb, PathRuleSpecial.MOD);
        appendSpecialModeOption(sb, PathRuleSpecial.TAB);
        appendSpecialModeOption(sb, PathRuleSpecial.INITIAL);
        sb.append("</div><div class=\"pr-card-help\">")
          .append(escape(t(specialModeHelp(model.initMode())))).append("</div></div>");
        sb.append("<div class=\"pr-card\"><div class=\"pr-card-title\">")
          .append(escape(t("informationera.rules.special.base_title"))).append("</div>")
          .append("<div class=\"pr-special-auto-row\"><span class=\"switch pr-special-auto-switch")
          .append(model.specialUseAutoCategorizationFolder() ? " on" : "")
          .append("\" id=\"pr-special-auto-folder\" role=\"switch\" aria-checked=\"")
          .append(model.specialUseAutoCategorizationFolder() ? "true" : "false").append("\" tabindex=\"0\">")
          .append(escape(t("informationera.rules.special.auto_folder_label"))).append("</span></div>")
          .append("<div class=\"pr-special-default\">")
          .append(escape(specialBaseDetail(model.specialUseAutoCategorizationFolder())))
          .append("</div><div class=\"pr-card-help\">")
          .append(escape(t("informationera.rules.special.auto_folder_help"))).append("</div></div>");
        sb.append("<div class=\"pr-card\"><div class=\"pr-card-title\">")
          .append(escape(t("informationera.rules.special.fallback_title"))).append("</div>")
          .append("<div class=\"pr-special-default\">")
          .append(escape(t("informationera.rules.special.default_destination",
                  model.specialUseAutoCategorizationFolder()
                          ? t("informationera.rules.special.auto_folder")
                          : PathRulePath.canonical(List.of()))))
          .append("</div><div class=\"pr-card-help\">")
          .append(escape(t("informationera.rules.special.no_preview"))).append("</div></div>");
        sb.append("<div class=\"pr-card\"><div class=\"pr-card-title\">")
          .append(escape(t("informationera.rules.preview_title"))).append("</div>")
          .append("<div id=\"pr-preview\"></div></div>");
        sb.append("<div class=\"pr-issues\" id=\"pr-issues\"></div>");
        sb.append("</div>");
        return sb.toString();
    }

    private void appendSpecialModeOption(StringBuilder sb, String mode) {
        boolean selected = mode.equals(model.initMode());
        sb.append("<button class=\"segmented-item pr-special-mode-option")
          .append(selected ? " active" : "").append("\" type=\"button\" data-special-mode=\"")
          .append(escape(mode)).append("\" role=\"radio\" aria-checked=\"")
          .append(selected ? "true" : "false").append("\" aria-selected=\"")
          .append(selected ? "true" : "false").append("\" aria-pressed=\"")
          .append(selected ? "true" : "false").append("\">")
          .append(escape(t(PathRuleSpecial.decode(mode).labelKey()))).append("</button>");
    }

    private void appendDiskOptions(StringBuilder sb, String selectedDisk) {
        VirtualFileSystem fs = fs();
        if (fs == null) {
            sb.append("<span class=\"pr-disk-empty\">")
              .append(escape(t("informationera.rules.disk_none"))).append("</span>");
            return;
        }
        List<String> drives = new ArrayList<>();
        for (String root : fs.driveRoots()) {
            String drive = fs.driveIdOf(root);
            if (drive != null) {
                drives.add(drive);
            }
        }
        drives.sort((left, right) -> {
            boolean leftCard = DiskId.CARD.wire().equals(left);
            boolean rightCard = DiskId.CARD.wire().equals(right);
            if (leftCard != rightCard) {
                return leftCard ? -1 : 1;
            }
            return diskLabel(left).compareToIgnoreCase(diskLabel(right));
        });
        for (String drive : drives) {
            boolean active = drive.equals(selectedDisk);
            sb.append("<button class=\"segmented-item pr-disk-option")
              .append(active ? " active" : "").append("\" type=\"button\" data-special-disk=\"")
              .append(escape(drive)).append("\" role=\"radio\" aria-checked=\"")
              .append(active ? "true" : "false").append("\" aria-selected=\"")
              .append(active ? "true" : "false").append("\">")
              .append(escape(diskLabel(drive))).append("</button>");
        }
    }

    private void bindSpecialEditor() {
        Element enabled = document.getElementById("pr-special-enabled");
        if (enabled != null) {
            Runnable toggleEnabled = () -> {
                if (model.toggleSpecialEnabled()) {
                    closeArmed = false;
                    renderAll();
                }
            };
            enabled.addEventListener("click", e -> {
                e.stopPropagation();
                toggleEnabled.run();
            });
            enabled.addEventListener("keydown", e -> {
                if (e instanceof KeyEvent ke && ("Enter".equals(ke.key) || " ".equals(ke.key))) {
                    e.stopPropagation();
                    toggleEnabled.run();
                }
            });
        }
        for (Element option : document.querySelectorAll(".pr-special-mode-option")) {
            option.addEventListener("click", e -> {
                e.stopPropagation();
                if (model.setSpecialMode(option.getAttribute("data-special-mode"))) {
                    closeArmed = false;
                    pendingTextUndo = true;
                    renderAll();
                }
            });
        }
        for (Element option : document.querySelectorAll(".pr-disk-option")) {
            option.addEventListener("click", e -> {
                e.stopPropagation();
                if (model.setSpecialDisk(option.getAttribute("data-special-disk"))) {
                    closeArmed = false;
                    pendingTextUndo = true;
                    renderAll();
                }
            });
        }
        Element autoFolder = document.getElementById("pr-special-auto-folder");
        if (autoFolder != null) {
            Runnable toggleAutoFolder = () -> {
                if (model.setSpecialUseAutoCategorizationFolder(
                        !model.specialUseAutoCategorizationFolder())) {
                    closeArmed = false;
                    pendingTextUndo = true;
                    renderAll();
                }
            };
            autoFolder.addEventListener("click", e -> {
                e.stopPropagation();
                toggleAutoFolder.run();
            });
            autoFolder.addEventListener("keydown", e -> {
                if (e instanceof KeyEvent ke && ("Enter".equals(ke.key) || " ".equals(ke.key))) {
                    e.stopPropagation();
                    toggleAutoFolder.run();
                }
            });
        }
    }

    private void bindUserEditor() {
        Element name = document.getElementById("pr-name");
        if (name != null) {
            name.addEventListener("input", e -> {
                // 手工改名后不再算“完整应用模板”，否则下一次 chip 变化会把名字改回模板名。
                filterPanel.clearAppliedTemplate();
                applyEditorToRule();
            });
        }
        Element search = document.getElementById("pr-search");
        if (search != null) {
            search.addEventListener("input", e -> {
                filterPanel.clearAppliedTemplate();
                editorSearch = search.getValue() == null ? "" : search.getValue();
                applyEditorToRule();
                renderPreview();
            });
            search.addEventListener("keydown", e -> e.stopPropagation());
        }
        Element pick = document.getElementById("pr-template-pick");
        if (pick != null) {
            pick.addEventListener("click", e -> {
                e.stopPropagation();
                filterPanel.showTemplateDialog();
            });
        }
        Element destination = document.getElementById("pr-destination-path");
        if (destination != null) {
            destination.addEventListener("input", e -> applyTypedDestination(destination.getValue()));
            destination.addEventListener("keydown", e -> e.stopPropagation());
        }
        Element browse = document.getElementById("pr-browse");
        if (browse != null) {
            browse.addEventListener("click", e -> {
                e.stopPropagation();
                openFolderPicker();
            });
        }
        Element priority = document.getElementById("pr-priority");
        if (priority != null) {
            pendingPriorityUndo = true;
            priority.addEventListener("focus", e -> pendingPriorityUndo = true);
            Runnable commitPriority = () -> {
                int value = parseInt(priority.getValue(), Integer.MIN_VALUE);
                if (value == Integer.MIN_VALUE || !model.setPriority(selected, value, pendingPriorityUndo)) {
                    if (value == Integer.MIN_VALUE) {
                        PathRuleDraftModel.Rule current = model.rule(selected);
                        priority.setValue(String.valueOf(current == null ? 0 : current.priority));
                    } else {
                        setStatus(t("informationera.rules.priority_invalid"), Status.ERROR);
                    }
                    return;
                }
                pendingPriorityUndo = false;
                closeArmed = false;
                refreshEditorMeta();
                renderList();
                renderFooter();
            };
            priority.addEventListener("input", e -> {
                int value = parseInt(priority.getValue(), Integer.MIN_VALUE);
                if (value == Integer.MIN_VALUE) {
                    return;
                }
                if (model.setPriority(selected, value, pendingPriorityUndo)) {
                    pendingPriorityUndo = false;
                    closeArmed = false;
                    refreshEditorMeta();
                    renderList();
                    renderFooter();
                }
            });
            priority.addEventListener("change", e -> commitPriority.run());
            priority.addEventListener("keydown", e -> {
                if (e instanceof KeyEvent ke && "Enter".equals(ke.key)) {
                    e.stopPropagation();
                    priority.blur();
                }
            });
        }
        Element up = document.getElementById("pr-up");
        if (up != null) {
            up.addEventListener("click", e -> {
                e.stopPropagation();
                if (model.move(selected, -1)) {
                    selected--;
                    closeArmed = false;
                    renderAll();
                }
            });
        }
        Element down = document.getElementById("pr-down");
        if (down != null) {
            down.addEventListener("click", e -> {
                e.stopPropagation();
                if (model.move(selected, 1)) {
                    selected++;
                    closeArmed = false;
                    renderAll();
                }
            });
        }
        Element enabled = document.getElementById("pr-editor-enabled");
        if (enabled != null) {
            enabled.addEventListener("click", e -> {
                e.stopPropagation();
                if (model.toggleEnabled(selected)) {
                    closeArmed = false;
                    renderAll();
                }
            });
        }
    }

    private void bindRootEditor() {
        Element destination = document.getElementById("pr-destination-path");
        if (destination != null) {
            destination.addEventListener("input", e -> applyTypedDestination(destination.getValue()));
            destination.addEventListener("keydown", e -> e.stopPropagation());
        }
        Element browse = document.getElementById("pr-browse");
        if (browse != null) {
            browse.addEventListener("click", e -> {
                e.stopPropagation();
                openFolderPicker();
            });
        }
    }

    /** 筛选视图/名称变化：把编辑器状态写回当前规则，再刷新列表与预览（不重建编辑器）。 */
    private void onFilterChanged() {
        if (syncing || selected < 0) {
            return;
        }
        String applied = filterPanel.appliedTemplate();
        if (applied != null && !applied.isBlank()) {
            editorName = applied;
            Element name = document.getElementById("pr-name");
            if (name != null) {
                name.setValue(applied);
            }
        }
        applyEditorToRule();
    }

    private void applyEditorToRule() {
        PathRuleDraftModel.Rule rule = model.rule(selected);
        if (rule == null) {
            return;
        }
        Element nameInput = document.getElementById("pr-name");
        String name = nameInput == null ? editorName : nameInput.getValue();
        editorName = name == null ? "" : name.trim();
        ExplorerFilterSelection selection = filterPanel.selection();
        ExplorerFilterTemplate template = new ExplorerFilterTemplate(editorName, editorSearch,
                selection.values(ExplorerFilterSelection.Kind.TAG),
                selection.values(ExplorerFilterSelection.Kind.MOD),
                selection.values(ExplorerFilterSelection.Kind.TAB),
                selection.values(ExplorerFilterSelection.Kind.KEYWORD),
                selection.includeSubfolders, selection.dedupe);
        String before = PathRuleDraftModel.serverTemplate(rule.template).encode();
        String after = PathRuleDraftModel.serverTemplate(template).encode();
        if (before.equals(after)) {
            return;
        }
        if (pendingTextUndo) {
            model.pushUndo();
            pendingTextUndo = false;
        }
        model.updateTemplate(selected, template);
        closeArmed = false;
        refreshEditorMeta();
        renderList();
        renderTitle();
        renderFooter();
        renderPreview();
    }

    private void refreshEditorMeta() {
        PathRuleDraftModel.Rule rule = selected >= 0 ? model.rule(selected) : null;
        Element summary = document.getElementById("pr-summary");
        if (summary != null) {
            summary.setInnerHTML(conditionsSummaryHtml(rule == null ? null : rule.template));
        }
        Element dest = document.getElementById("pr-destination-path");
        if (dest != null) {
            String pathText = selected == ROOT
                    ? PathRulePath.canonical(model.rootDestinationPath())
                    : rule == null ? "/" : PathRulePath.canonical(rule.destinationPath);
            if ("input".equalsIgnoreCase(dest.tagName)) {
                dest.setValue(pathText);
            } else {
                dest.setTextContent(pathText);
            }
        }
        Element issues = document.getElementById("pr-issues");
        if (issues != null) {
            issues.setInnerHTML(issuesHtml());
        }
        Element state = document.getElementById("pr-rule-status");
        if (state != null) {
            state.setInnerHTML(ruleStatusHtml());
        }
    }

    private void applyTypedDestination(String raw) {
        List<String> path = PathRulePath.parseCanonical(raw);
        if (path == null) {
            setStatus(t("informationera.rules.issue_path_invalid"), Status.ERROR);
            return;
        }
        String canonical = PathRulePath.canonical(path);
        if (selected == ROOT) {
            model.setRootTarget(browseDisk(model.rootDiskId()), canonical, path);
        } else if (selected >= 0) {
            PathRuleDraftModel.Rule rule = model.rule(selected);
            if (rule == null) {
                return;
            }
            model.setDestination(selected, browseDisk(rule.diskId), canonical, path);
        }
        closeArmed = false;
        renderList();
        renderTitle();
        renderFooter();
    }

    private void openFolderPicker() {
        String diskId;
        String folderId;
        if (selected == ROOT) {
            diskId = browseDisk(model.rootDiskId());
            folderId = folderIdForPath(diskId, model.rootDestinationPath());
        } else {
            PathRuleDraftModel.Rule rule = model.rule(selected);
            if (rule == null) {
                return;
            }
            diskId = browseDisk(rule.diskId);
            folderId = folderIdForPath(diskId, rule.destinationPath);
        }
        filterPanel.closeDialogs();
        folderPicker.open(fs(), diskId, folderId, (pickedDisk, pickedFolder) -> {
            List<String> path = folderPath(fs(), pickedDisk, pickedFolder);
            if (selected == ROOT) {
                model.setRootTarget(pickedDisk, PathRulePath.canonical(path), path);
            } else if (selected >= 0) {
                model.setDestination(selected, pickedDisk, PathRulePath.canonical(path), path);
            }
            closeArmed = false;
            refreshEditorMeta();
            renderList();
            renderTitle();
            renderFooter();
        });
    }

    private String browseDisk(String preferred) {
        if (preferred != null && !preferred.isBlank() && diskAvailable(preferred)) {
            return preferred;
        }
        RuleContainerKey.Parsed parsed = RuleContainerKey.parse(currentSourceKey);
        if (parsed != null) {
            if (parsed.kind() == RuleContainerKey.Kind.CARD) {
                return DiskId.CARD.wire();
            }
            if (parsed.kind() == RuleContainerKey.Kind.DISK) {
                return parsed.diskId().wire();
            }
        }
        VirtualFileSystem fs = fs();
        if (fs != null) {
            for (String root : fs.driveRoots()) {
                String drive = fs.driveIdOf(root);
                if (drive != null) {
                    return drive;
                }
            }
        }
        return DiskId.CARD.wire();
    }

    private String folderIdForPath(String diskId, List<String> path) {
        if (diskId == null || path == null || path.isEmpty() || fs() == null) {
            return DiskFolder.ROOT_ID;
        }
        String current = DiskFolder.ROOT_ID;
        for (String segment : path) {
            String child = PathRuleRouter.findChildFolder(DiskClient.diskFor(diskId), current, segment);
            if (child == null) {
                return DiskFolder.ROOT_ID;
            }
            current = child;
        }
        return current;
    }

    private static boolean portablePathValid(List<String> path) {
        return PathRulePath.sanitize(path) != null;
    }

    /** 选中文件夹的显示名链（从该磁盘根开始，不含根）；根目录返回空列表。 */
    private static List<String> folderPath(VirtualFileSystem fs, String diskId, String folderId) {
        if (fs == null || diskId == null || folderId == null || folderId.isBlank()
                || DiskFolder.ROOT_ID.equals(folderId) || "/".equals(folderId)) {
            return List.of();
        }
        String normalized = DriveKey.key(diskId, folderId);
        List<String> names = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        String cursor = normalized;
        while (cursor != null && visited.add(cursor)) {
            VirtualFileSystem.Folder folder = fs.folder(cursor);
            if (folder == null || !diskId.equals(fs.driveIdOf(cursor))) {
                return List.of();
            }
            if (DriveKey.isRootKey(cursor)) {
                break;
            }
            names.add(0, folder.name);
            cursor = folder.parentKey;
        }
        return List.copyOf(names);
    }

    // ------------------------------------------------------------ 预览与摘要

    private void renderPreview() {
        Element preview = document.getElementById("pr-preview");
        if (preview == null || document == null) {
            return;
        }
        if (selected == SPECIAL) {
            previewEntries = List.of();
            preview.setInnerHTML("<div class=\"pr-preview-count pr-preview-empty\">"
                    + escape(t("informationera.rules.special.no_preview")) + "</div>");
            return;
        }
        ExplorerFilterTemplate template;
        boolean fallback = selected == ROOT;
        PathRuleDraftModel.Rule rule = selected >= 0 ? model.rule(selected) : null;
        template = fallback ? null : rule == null ? null : rule.template;
        if (!fallback && template == null) {
            preview.setInnerHTML("");
            return;
        }
        if (!fallback && !PathRuleDraftModel.hasCondition(template)) {
            previewEntries = List.of();
            preview.setInnerHTML("<div class=\"pr-preview-count pr-preview-empty\">"
                    + escape(t("informationera.rules.preview_no_condition")) + "</div>"
                    + "<div class=\"pr-preview-note\">"
                    + escape(t("informationera.rules.issue_condition")) + "</div>");
            return;
        }
        List<VirtualFileSystem.Entry> all = allItemsForDisk(
                fallback ? browseDisk(model.rootDiskId())
                        : rule == null ? browseDisk("") : browseDisk(rule.diskId));
        List<VirtualFileSystem.Entry> matches = new ArrayList<>();
        // 同一种物品在多个文件夹里会有多个文件条目；规则按物品匹配，预览也按 ItemKey 去重。
        Set<cc.sighs.informationera.disk.ItemKey> seen = new HashSet<>();
        ExplorerFilterSelection selection = fallback ? null : selectionOf(template);
        String query = template == null || template.search == null ? "" : template.search.trim();
        for (VirtualFileSystem.Entry entry : all) {
            if (entry.itemKey == null || !seen.add(entry.itemKey)) {
                continue;
            }
            if (!fallback) {
                if (!ExplorerFilterMatcher.matches(selection, entry)) {
                    continue;
                }
                if (!query.isEmpty() && !matchesServerSearch(entry, query)) {
                    continue;
                }
            }
            matches.add(entry);
        }
        previewEntries = matches;
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"pr-preview-count\">")
          .append(escape(t("informationera.rules.match_count", matches.size())))
          .append(fallback ? " · " + escape(t("informationera.rules.preview_fallback")) : "")
          .append("</div>");
        sb.append("<div class=\"pr-preview-grid\">");
        int limit = Math.min(PREVIEW_LIMIT, matches.size());
        for (int i = 0; i < limit; i++) {
            VirtualFileSystem.Entry entry = matches.get(i);
            sb.append("<span class=\"pr-preview-item\" title=\"")
              .append(escape(entryName(entry))).append("\">");
            sb.append(previewIconHtml(entry));
            sb.append("</span>");
        }
        sb.append("</div>");
        if (matches.size() > limit) {
            sb.append("<div class=\"pr-preview-more\">")
              .append(escape(t("informationera.rules.preview_more", matches.size() - limit))).append("</div>");
        }
        sb.append("<div class=\"pr-preview-note\">")
          .append(escape(t("informationera.rules.preview_note"))).append("</div>");
        preview.setInnerHTML(sb.toString());
        drivePreviewIcons();
    }

    private void drivePreviewIcons() {
        VirtualFileSystem fs = fs();
        if (fs == null) {
            return;
        }
        net.minecraft.core.HolderLookup.Provider registries = DiskClient.registryProvider();
        for (Element icon : document.querySelectorAll(".pr-preview-icon")) {
            String id = icon.getAttribute("data-icon-for");
            if (id == null) {
                continue;
            }
            VirtualFileSystem.Entry entry = null;
            for (VirtualFileSystem.Entry candidate : previewEntries) {
                if (candidate.id.equals(id)) {
                    entry = candidate;
                    break;
                }
            }
            if (entry == null) {
                continue;
            }
            Element child = icon.querySelector("item");
            if (!(child instanceof Item item)) {
                continue;
            }
            item.setDrivenState(fs.iconStackOf(entry, registries),
                    ItemStacks.overlayText(entry.count), false, false, Item.Source.INGREDIENT);
        }
    }

    private String previewIconHtml(VirtualFileSystem.Entry entry) {
        String label = entry.count == 1L ? null : ItemStacks.overlayText(entry.count);
        StringBuilder sb = new StringBuilder();
        sb.append("<span class=\"pr-preview-icon\" data-icon-for=\"").append(escape(entry.id))
          .append("\" style=\"width:22px;height:22px\">");
        sb.append("<item interactive=\"0\" style=\"width:22px;height:22px;transform:scale(1.375);transform-origin:50% 50%\"></item>");
        if (label != null) {
            sb.append("<span class=\"pr-preview-count-badge\">").append(escape(label)).append("</span>");
        }
        sb.append("</span>");
        return sb.toString();
    }

    private String conditionsSummaryHtml(ExplorerFilterTemplate template) {
        if (template == null) {
            return "<span class=\"pr-chip pr-chip-empty\">" + escape(t("informationera.rules.conditions_none")) + "</span>";
        }
        StringBuilder sb = new StringBuilder();
        appendCountChip(sb, ExplorerFilterSelection.Kind.TAG, template.tags.size());
        appendCountChip(sb, ExplorerFilterSelection.Kind.MOD, template.mods.size());
        appendCountChip(sb, ExplorerFilterSelection.Kind.TAB, template.tabs.size());
        appendCountChip(sb, ExplorerFilterSelection.Kind.KEYWORD, template.keywords.size());
        if (template.search != null && !template.search.isBlank()) {
            sb.append("<span class=\"pr-chip pr-chip-search\" title=\"")
              .append(escape(template.search)).append("\">")
              .append(escape(t("informationera.rules.chip_search", template.search))).append("</span>");
        }
        if (template.includeSubfolders) {
            sb.append("<span class=\"pr-chip pr-chip-flag\">")
              .append(escape(t("informationera.rules.chip_subfolders"))).append("</span>");
        }
        if (template.dedupe) {
            sb.append("<span class=\"pr-chip pr-chip-flag\">")
              .append(escape(t("informationera.rules.chip_dedupe"))).append("</span>");
        }
        if (sb.length() == 0) {
            sb.append("<span class=\"pr-chip pr-chip-empty\">")
              .append(escape(t("informationera.rules.conditions_none"))).append("</span>");
        }
        return sb.toString();
    }

    private void appendCountChip(StringBuilder sb, ExplorerFilterSelection.Kind kind, int count) {
        if (count <= 0) {
            return;
        }
        sb.append("<span class=\"pr-chip\">")
          .append(escape(t(kind.labelKey()))).append(" · ").append(count).append("</span>");
    }

    private String issuesHtml() {
        List<String> issues = issuesFor(selected);
        if (issues.isEmpty()) {
            return selected == ROOT
                    ? "<div class=\"pr-issue pr-issue-ok\">" + escape(t("informationera.rules.root_ok")) + "</div>"
                    : "<div class=\"pr-issue pr-issue-ok\">" + escape(t("informationera.rules.valid")) + "</div>";
        }
        StringBuilder sb = new StringBuilder();
        for (String issue : issues) {
            sb.append("<div class=\"pr-issue pr-issue-warn\">").append(escape(issue)).append("</div>");
        }
        return sb.toString();
    }

    private String ruleStatusHtml() {
        if (selected == ROOT || selected == SPECIAL) {
            return "";
        }
        PathRuleDraftModel.Rule rule = model.rule(selected);
        if (rule == null) {
            return "";
        }
        if (!rule.enabled) {
            return "<span class=\"pr-status-chip\">" + escape(t("informationera.rules.status_disabled")) + "</span>";
        }
        if (model.hasShadowingRule(selected)) {
            return "<span class=\"pr-status-chip pr-status-warn\">"
                    + escape(t("informationera.rules.status_shadowed")) + "</span>";
        }
        return "<span class=\"pr-status-chip\">" + escape(t("informationera.rules.status_active")) + "</span>";
    }

    private List<String> issuesFor(int index) {
        List<String> issues = new ArrayList<>();
        if (index == SPECIAL) {
            return issues;
        }
        if (index == ROOT) {
            if (!portablePathValid(model.rootDestinationPath())) {
                issues.add(t("informationera.rules.issue_path_invalid"));
            }
            return issues;
        }
        PathRuleDraftModel.Rule rule = model.rule(index);
        if (rule == null) {
            return issues;
        }
        if (rule.template.name.isBlank()) {
            issues.add(t("informationera.rules.issue_name"));
        }
        if (!PathRuleDraftModel.hasCondition(rule.template)) {
            issues.add(t("informationera.rules.issue_condition"));
        }
        if (!portablePathValid(rule.destinationPath)) {
            issues.add(t("informationera.rules.issue_path_invalid"));
        }
        if (model.hasDuplicatePriority(index)) {
            issues.add(t("informationera.rules.issue_duplicate_priority"));
        }
        if (model.hasShadowingRule(index)) {
            issues.add(t("informationera.rules.issue_shadowed"));
        }
        if (!rule.enabled) {
            issues.add(t("informationera.rules.issue_disabled"));
        }
        return issues;
    }

    /** 保存前的阻断问题：警告类（同级优先、被遮蔽、已禁用、目标待重建）不阻止保存。 */
    private List<String> blockingProblems() {
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < model.size(); i++) {
            PathRuleDraftModel.Rule rule = model.rule(i);
            if (rule == null) {
                continue;
            }
            if (rule.template.name.isBlank()) {
                problems.add(t("informationera.rules.issue_name"));
            }
            if (!PathRuleDraftModel.hasCondition(rule.template)) {
                problems.add(t("informationera.rules.issue_condition"));
            }
            if (!portablePathValid(rule.destinationPath)) {
                problems.add(t("informationera.rules.issue_path_invalid"));
            }
        }
        if (!portablePathValid(model.rootDestinationPath())) {
            problems.add(t("informationera.rules.issue_path_invalid"));
        }
        if (model.size() > PathRuleDraftModel.MAX_RULES) {
            problems.add(t("informationera.rules.issue_too_many", PathRuleDraftModel.MAX_RULES));
        }
        return problems;
    }

    // ------------------------------------------------------------ 页脚与状态

    private void renderFooter() {
        Element text = document.getElementById("pr-status");
        if (text != null) {
            text.setTextContent(statusText);
            text.setClassName("pr-status" + switch (statusKind) {
                case OK -> " pr-status-ok";
                case ERROR -> " pr-status-error";
                default -> "";
            });
        }
        Element dot = document.getElementById("pr-status-dot");
        if (dot != null) {
            dot.setClassName("pr-status-dot" + switch (statusKind) {
                case OK -> " pr-status-dot-ok";
                case ERROR -> " pr-status-dot-error";
                default -> "";
            });
        }
        int blocking = model.hasDocument() ? blockingProblems().size() : 0;
        Element count = document.getElementById("pr-issue-count");
        if (count != null) {
            if (!model.hasDocument()) {
                count.setTextContent("");
                count.setClassName("pr-issue-count");
            } else if (!chipInitialized) {
                count.setTextContent(t("informationera.rules.init_required"));
                count.setClassName("pr-issue-count pr-issue-count-warn");
            } else {
                count.setTextContent(blocking == 0 ? t("informationera.rules.no_issues")
                        : t("informationera.rules.issue_count", blocking));
                count.setClassName("pr-issue-count" + (blocking == 0 ? "" : " pr-issue-count-warn"));
            }
        }
        Element cancel = document.getElementById("pr-cancel");
        if (cancel != null) {
            setDisabled("pr-cancel", !model.hasDocument() || !chipInitialized || initDialogOpen
                    || (!model.isDirty() && !conflict));
        }
        Element save = document.getElementById("pr-save-as");
        if (save != null) {
            setDisabled("pr-save-as", !model.hasDocument() || saving || conflict);
        }
    }

    private void setStatus(String text, Status kind) {
        statusText = text == null ? "" : text;
        statusKind = kind;
        renderFooter();
    }

    // ------------------------------------------------------------ 规则操作

    /** 根目录规则没有可编辑的筛选；清掉残留条件，避免“新建规则”误用上一条规则的状态。 */
    private void clearFilterEditor() {
        filterPanel.reset();
        editorSearch = "";
        editorName = "";
    }

    private void select(int index) {
        if (!model.hasDocument()) {
            return;
        }
        if (!chipInitialized) {
            // 初始化前不允许选择/编辑规则；迁移来的旧规则只读展示，避免产生无法保存的草稿。
            showInitDialog();
            return;
        }
        if (index == selected) {
            return;
        }
        selected = index;
        if (index == ROOT || index == SPECIAL) {
            clearFilterEditor();
        }
        pendingTextUndo = true;
        closeArmed = false;
        renderToolbar();
        renderList();
        renderDetail();
        renderFooter();
    }

    private void addRule() {
        if (currentSourceChip && !chipInitialized) {
            showInitDialog();
            return;
        }
        if (model.size() >= PathRuleDraftModel.MAX_RULES) {
            setStatus(t("informationera.rules.issue_too_many", PathRuleDraftModel.MAX_RULES), Status.ERROR);
            return;
        }
        ExplorerFilterTemplate source;
        if (selected >= 0 && model.rule(selected) != null) {
            PathRuleDraftModel.Rule current = model.rule(selected);
            source = current.template;
        } else {
            ExplorerFilterSelection selection = filterPanel.selection();
            source = new ExplorerFilterTemplate("", editorSearch,
                    selection.values(ExplorerFilterSelection.Kind.TAG),
                    selection.values(ExplorerFilterSelection.Kind.MOD),
                    selection.values(ExplorerFilterSelection.Kind.TAB),
                    selection.values(ExplorerFilterSelection.Kind.KEYWORD),
                    selection.includeSubfolders, selection.dedupe);
        }
        String name = t("informationera.rules.default_name", model.size() + 1);
        boolean hasConditions = PathRuleDraftModel.hasCondition(source);
        ExplorerFilterTemplate template = new ExplorerFilterTemplate(name,
                hasConditions ? source.search : "",
                hasConditions ? source.tags : List.of(),
                hasConditions ? source.mods : List.of(),
                hasConditions ? source.tabs : List.of(),
                hasConditions ? source.keywords : List.of(),
                source.includeSubfolders, source.dedupe);
        int priority = 0;
        for (PathRuleDraftModel.Rule rule : model.rules()) {
            priority = Math.max(priority, rule.priority + 1);
        }
        boolean added = hasConditions
                ? model.add(template, DiskFolder.ROOT_ID, priority)
                : model.addEmpty(name, DiskFolder.ROOT_ID, priority);
        if (!added) {
            setStatus(t("informationera.rules.add_failed"), Status.ERROR);
            return;
        }
        selected = model.size() - 1;
        pendingTextUndo = true;
        closeArmed = false;
        setStatus(hasConditions ? t("informationera.rules.added", name)
                : t("informationera.rules.added_empty", name), hasConditions ? Status.OK : Status.NORMAL);
        renderAll();
    }

    private void duplicateRule() {
        if (selected < 0 || model.rule(selected) == null) {
            return;
        }
        PathRuleDraftModel.Rule rule = model.rule(selected);
        String name = rule.template.name + t("informationera.rules.copy_suffix");
        if (!model.duplicate(selected, name)) {
            setStatus(t("informationera.rules.issue_too_many", PathRuleDraftModel.MAX_RULES), Status.ERROR);
            return;
        }
        selected++;
        pendingTextUndo = true;
        closeArmed = false;
        setStatus(t("informationera.rules.duplicated"), Status.OK);
        renderAll();
    }

    private void deleteRule() {
        if (selected < 0 || !model.remove(selected)) {
            return;
        }
        selected = model.size() == 0 ? ROOT : Math.min(selected, model.size() - 1);
        pendingTextUndo = true;
        closeArmed = false;
        setStatus(t("informationera.rules.deleted"), Status.OK);
        renderAll();
    }

    private void undo() {
        if (!model.undo()) {
            return;
        }
        clampSelection();
        pendingTextUndo = true;
        closeArmed = false;
        renderAll();
    }

    private void redo() {
        if (!model.redo()) {
            return;
        }
        clampSelection();
        pendingTextUndo = true;
        closeArmed = false;
        renderAll();
    }

    private void openContainerDialog() {
        containerDialogSaveMode = false;
        containerDialogKey = currentSourceKey;
        showContainerDialog();
    }

    private void openSaveToDialog() {
        if (!model.hasDocument()) {
            return;
        }
        containerDialogSaveMode = true;
        containerDialogKey = currentSourceKey;
        showContainerDialog();
    }

    private void showContainerDialog() {
        Element overlay = document.getElementById("pr-container-overlay");
        Element dialog = document.getElementById("pr-container-dialog");
        if (overlay == null || dialog == null) {
            return;
        }
        setText("pr-container-title", t(containerDialogSaveMode
                ? "informationera.rules.save_as_title" : "informationera.rules.open_title"));
        setText("pr-container-cancel", t("informationera.rules.cancel"));
        setText("pr-container-confirm", t(containerDialogSaveMode
                ? "informationera.rules.save" : "informationera.rules.open"));
        renderContainerDialog();
        overlay.setInlineStyleProperty("display", "flex");
        dialog.setInlineStyleProperty("display", "flex");
        Element confirm = document.getElementById("pr-container-confirm");
        if (confirm != null) {
            confirm.focus();
        }
    }

    private boolean isContainerDialogOpen() {
        Element dialog = document == null ? null : document.getElementById("pr-container-dialog");
        return dialog != null && !"none".equals(dialog.getInlineStylePropertyValue("display"));
    }

    private void hideContainerDialog() {
        Element overlay = document.getElementById("pr-container-overlay");
        Element dialog = document.getElementById("pr-container-dialog");
        if (overlay != null) overlay.setInlineStyleProperty("display", "none");
        if (dialog != null) dialog.setInlineStyleProperty("display", "none");
        containerDialogKey = "";
    }

    private void renderContainerDialog() {
        Element list = document.getElementById("pr-container-list");
        if (list == null) {
            return;
        }
        if (containers.isEmpty()) {
            list.setInnerHTML("<div class=\"pr-list-empty\">"
                    + escape(t("informationera.rules.container_none")) + "</div>");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (PathRulesController.Container container : containers) {
            sb.append("<div class=\"pr-container-row")
              .append(container.key().equals(containerDialogKey) ? " selected" : "")
              .append("\" role=\"option\" tabindex=\"0\" data-container=\"")
              .append(escape(container.key())).append("\"><span class=\"pr-container-kind\">")
              .append(escape(container.kind().isEmpty() ? "" : t("informationera.rules.container_kind."
                      + container.kind()))).append("</span><span class=\"pr-container-name\">")
              .append(escape(container.name().isBlank() ? container.key() : container.name()))
              .append("</span></div>");
        }
        list.setInnerHTML(sb.toString());
        for (Element row : list.querySelectorAll(".pr-container-row")) {
            row.addEventListener("click", e -> {
                e.stopPropagation();
                containerDialogKey = row.getAttribute("data-container");
                renderContainerDialog();
            });
        }
    }

    private void bindContainerDialog() {
        bindClick("pr-container-cancel", this::hideContainerDialog);
        Element overlay = document.getElementById("pr-container-overlay");
        if (overlay != null) overlay.addEventListener("mousedown", e -> hideContainerDialog());
        Element dialog = document.getElementById("pr-container-dialog");
        if (dialog != null) dialog.addEventListener("mousedown", e -> e.stopPropagation());
        bindClick("pr-container-confirm", this::confirmContainerDialog);
    }

    private void confirmContainerDialog() {
        String key = containerDialogKey;
        if (key == null || key.isEmpty()) {
            setStatus(t("informationera.rules.container_none"), Status.ERROR);
            return;
        }
        boolean saveMode = containerDialogSaveMode;
        hideContainerDialog();
        if (!saveMode) {
            if (model.hasDocument() && (model.isDirty() || conflict)) {
                showConfirm(t("informationera.rules.open_dirty_title"),
                        t("informationera.rules.open_dirty_message"),
                        () -> loadContainer(key));
            } else {
                loadContainer(key);
            }
            return;
        }
        if (key.equals(currentSourceKey)) {
            performSave(key);
            return;
        }
        if (targetRevision(key) > 0) {
            showConfirm(t("informationera.rules.overwrite_title"),
                    t("informationera.rules.overwrite_message"),
                    () -> performSave(key));
        } else {
            performSave(key);
        }
    }

    private void loadContainer(String key) {
        forceNextState = true;
        PathRulesController.requestContainer(key);
        setStatus(t("informationera.rules.container_loading"), Status.NORMAL);
    }

    private void performSave(String target) {
        if (saving) {
            return;
        }
        if (currentSourceChip && !chipInitialized) {
            showInitDialog();
            return;
        }
        if (conflict) {
            setStatus(t("informationera.rules.conflict"), Status.ERROR);
            return;
        }
        if (!PathRulesController.hasSnapshot() || currentSourceKey.isEmpty()) {
            setStatus(t("informationera.rules.waiting_state"), Status.ERROR);
            return;
        }
        if (containers.stream().noneMatch(c -> c.key().equals(target))) {
            setStatus(t("informationera.rules.container_target_missing"), Status.ERROR);
            return;
        }
        List<String> problems = blockingProblems();
        if (!problems.isEmpty()) {
            setStatus(problems.get(0), Status.ERROR);
            renderList();
            return;
        }
        List<PathRule> serverRules = model.toServerRules();
        List<PathRule> budgetRules = new ArrayList<>(serverRules);
        if (model.hasSpecial() && !model.initMode().isEmpty()) {
            budgetRules.add(PathRuleStore.portableSpecialRule(model.initMode(),
                    model.specialEnabled(), model.specialUseAutoCategorizationFolder()));
        }
        budgetRules.add(PathRuleStore.portableRootRule(model.rootDestinationPath()));
        if (!PathRuleStore.fitsBudget(budgetRules)) {
            setStatus(t("informationera.rules.issue_too_large_data", PathRuleStore.MAX_TOTAL_ENCODED_RULES),
                    Status.ERROR);
            return;
        }
        saving = true;
        savingSince = System.currentTimeMillis();
        conflict = false;
        closeArmed = false;
        setStatus(t("informationera.rules.saving"), Status.NORMAL);
        renderToolbar();
        PathRulesController.expectContainer(target);
        DiskClient.savePathRules(currentSourceKey, target, model.automatic(),
                model.autoCreateFolders(), targetRevision(target), model.revision(),
                model.rootDestinationPath(), model.specialEnabled(), model.initMode(),
                model.specialUseAutoCategorizationFolder(), serverRules);
    }

    private int targetRevision(String target) {
        if (target != null && !target.isEmpty() && target.equals(currentSourceKey)) {
            return model.revision();
        }
        for (PathRulesController.Container container : containers) {
            if (container.key().equals(target)) {
                return container.revision();
            }
        }
        return 0;
    }

    private void requestDiscard() {
        if (!model.hasDocument() || (!model.isDirty() && !conflict)) {
            return;
        }
        showConfirm(t("informationera.rules.discard_title"),
                t("informationera.rules.discard_message"),
                this::reloadCurrentContainer);
    }

    private void reloadCurrentContainer() {
        if (currentSourceKey.isEmpty()) {
            resetBlankDocument();
            return;
        }
        PathRulesController.requestContainer(currentSourceKey);
        setStatus(t("informationera.rules.container_loading"), Status.NORMAL);
    }

    private void showConfirm(String title, String message, Runnable action) {
        confirmAction = action;
        confirmDialogOpen = true;
        setText("pr-confirm-title", title);
        setText("pr-confirm-message", message);
        setText("pr-confirm-cancel", t("informationera.rules.cancel"));
        setText("pr-confirm-ok", t("informationera.rules.confirm"));
        Element overlay = document.getElementById("pr-confirm-overlay");
        Element dialog = document.getElementById("pr-confirm-dialog");
        if (overlay != null) overlay.setInlineStyleProperty("display", "flex");
        if (dialog != null) dialog.setInlineStyleProperty("display", "flex");
        Element ok = document.getElementById("pr-confirm-ok");
        if (ok != null) ok.focus();
    }

    private void hideConfirmDialog() {
        confirmDialogOpen = false;
        confirmAction = null;
        Element overlay = document.getElementById("pr-confirm-overlay");
        Element dialog = document.getElementById("pr-confirm-dialog");
        if (overlay != null) overlay.setInlineStyleProperty("display", "none");
        if (dialog != null) dialog.setInlineStyleProperty("display", "none");
    }

    private void bindConfirmDialog() {
        bindClick("pr-confirm-cancel", this::hideConfirmDialog);
        bindClick("pr-confirm-ok", () -> {
            Runnable action = confirmAction;
            hideConfirmDialog();
            if (action != null) action.run();
        });
        Element overlay = document.getElementById("pr-confirm-overlay");
        if (overlay != null) overlay.addEventListener("mousedown", e -> hideConfirmDialog());
        Element dialog = document.getElementById("pr-confirm-dialog");
        if (dialog != null) dialog.addEventListener("mousedown", e -> e.stopPropagation());
    }

    private void requestClose() {
        if (model.hasDocument() && (model.isDirty() || conflict)) {
            showConfirm(t("informationera.rules.close_confirm_title"),
                    t("informationera.rules.close_confirm_message"),
                    this::closeWindow);
            return;
        }
        closeWindow();
    }

    private void clampSelection() {
        if (selected == ROOT || selected == SPECIAL) {
            return;
        }
        if (model.size() == 0) {
            selected = ROOT;
        } else if (selected == NONE) {
            selected = 0;
        } else if (selected >= model.size()) {
            selected = model.size() - 1;
        }
    }

    // ------------------------------------------------------------ 窗口几何

    private ExplorerWindowGeometry.Frame visibleFrame() {
        return new ExplorerWindowGeometry.Frame(windowX, windowY, windowWidth, windowHeight);
    }

    private void applyFrame(ExplorerWindowGeometry.Frame frame) {
        windowX = frame.x();
        windowY = frame.y();
        windowWidth = frame.width();
        windowHeight = frame.height();
    }

    private void applyWindowGeometry() {
        if (window == null) {
            return;
        }
        window.setInlineStyleProperty("left", px(windowX));
        window.setInlineStyleProperty("top", px(windowY));
        window.setInlineStyleProperty("width", px(windowWidth));
        window.setInlineStyleProperty("height", px(windowHeight));
    }

    private void applyPaneWidths() {
        Element list = document.getElementById("pr-list-pane");
        if (list != null) {
            list.setInlineStyleProperty("width", px(listWidth));
        }
    }

    void adaptToViewport() {
        if (document == null || window == null) {
            return;
        }
        if (minimized) {
            return;
        }
        applyFrame(mode.adapt(visibleFrame(), document.getViewportSize()));
        applyWindowGeometry();
    }

    void minimize() {
        minimized = true;
        if (window != null) {
            window.setInlineStyleProperty("display", "none");
        }
        // 初始化弹窗是 top layer 的独立元素，不属于 pr-window；窗口最小化时也要一起收起。
        setInitDialogDisplay(false);
    }

    private void toggleMinimize() {
        minimize();
    }

    private void toggleMaximize() {
        Size viewport = document.getViewportSize();
        if (mode.isMaximized()) {
            applyFrame(mode.unmaximize(visibleFrame(), viewport));
        } else {
            applyFrame(mode.maximize(visibleFrame(), viewport));
        }
        applyWindowGeometry();
        updateMaximizeControl();
        ExplorerWindowState.remember(ExplorerWindowState.RULES,
                mode.normalFrame(visibleFrame()), mode.isMaximized());
    }

    private void updateMaximizeControl() {
        Element max = document.getElementById("pr-max");
        if (max == null) {
            return;
        }
        String label = mode.isMaximized() ? t("informationera.fe.restore") : t("informationera.fe.max");
        max.setAttribute("aria-label", label);
        max.setAttribute("title", label);
    }

    private void beginDrag(double mouseX, double mouseY) {
        interaction = "drag";
        interactionMoved = false;
        startMouseX = mouseX;
        startMouseY = mouseY;
        startWinX = windowX;
        startWinY = windowY;
    }

    private void beginResize(String handle, double mouseX, double mouseY) {
        interaction = "resize";
        interactionMoved = false;
        resizeHandle = handle == null ? "" : handle;
        startMouseX = mouseX;
        startMouseY = mouseY;
        startWinX = windowX;
        startWinY = windowY;
        startWinW = windowWidth;
        startWinH = windowHeight;
        listStartWidth = listWidth;
    }

    private void onInteractionMove(MouseEvent me) {
        switch (interaction) {
            case "drag" -> {
                if (mode.isMaximized()) {
                    double movedX = me.clientX - startMouseX;
                    double movedY = me.clientY - startMouseY;
                    if (movedX * movedX + movedY * movedY <= 9) {
                        return;
                    }
                    Size viewport = document.getViewportSize();
                    ExplorerWindowGeometry.Frame normal = mode.unmaximize(visibleFrame(), viewport);
                    double viewportWidth = Math.max(1, viewport.width());
                    double anchorX = me.clientX - (me.clientX / viewportWidth) * normal.width();
                    double anchorY = Math.max(0, me.clientY - TITLEBAR_HEIGHT / 2);
                    applyFrame(ExplorerWindowGeometry.fit(new ExplorerWindowGeometry.Frame(
                            anchorX, anchorY, normal.width(), normal.height()), viewport));
                    applyWindowGeometry();
                    updateMaximizeControl();
                    interactionMoved = true;
                    startMouseX = me.clientX;
                    startMouseY = me.clientY;
                    startWinX = windowX;
                    startWinY = windowY;
                    return;
                }
                applyFrame(ExplorerWindowGeometry.fit(new ExplorerWindowGeometry.Frame(
                        startWinX + (me.clientX - startMouseX), startWinY + (me.clientY - startMouseY),
                        windowWidth, windowHeight), document.getViewportSize()));
                applyWindowGeometry();
                interactionMoved = true;
            }
            case "resize" -> applyResize(me.clientX, me.clientY);
            default -> {
            }
        }
    }

    private void applyResize(double mouseX, double mouseY) {
        double dx = mouseX - startMouseX;
        double dy = mouseY - startMouseY;
        if ("list".equals(resizeHandle)) {
            listWidth = Math.max(260, Math.min(560, listStartWidth + dx));
            applyPaneWidths();
            return;
        }
        double x = startWinX;
        double y = startWinY;
        double w = startWinW;
        double h = startWinH;
        switch (resizeHandle) {
            case "e" -> w = startWinW + dx;
            case "s" -> h = startWinH + dy;
            case "w" -> w = startWinW - dx;
            case "n" -> h = startWinH - dy;
            case "ne" -> {
                h = startWinH - dy;
                w = startWinW + dx;
            }
            case "nw" -> {
                w = startWinW - dx;
                h = startWinH - dy;
            }
            case "se" -> {
                w = startWinW + dx;
                h = startWinH + dy;
            }
            case "sw" -> {
                w = startWinW - dx;
                h = startWinH + dy;
            }
            default -> {
            }
        }
        Size viewport = document.getViewportSize();
        boolean west = hasWest(resizeHandle);
        boolean north = hasNorth(resizeHandle);
        double rightEdge = startWinX + startWinW;
        double bottomEdge = startWinY + startWinH;
        double maxWidth = west ? rightEdge : viewport.width() - startWinX;
        double maxHeight = north ? bottomEdge : viewport.height() - startWinY;
        double minWidth = Math.min(ExplorerWindowGeometry.minWidth(viewport), Math.max(1, maxWidth));
        double minHeight = Math.min(ExplorerWindowGeometry.minHeight(viewport), Math.max(1, maxHeight));
        w = Math.max(minWidth, Math.min(w, Math.max(minWidth, maxWidth)));
        h = Math.max(minHeight, Math.min(h, Math.max(minHeight, maxHeight)));
        x = west ? rightEdge - w : startWinX;
        y = north ? bottomEdge - h : startWinY;
        applyFrame(ExplorerWindowGeometry.fit(new ExplorerWindowGeometry.Frame(x, y, w, h), viewport));
        applyWindowGeometry();
        interactionMoved = true;
    }

    private void endInteraction() {
        if (interactionMoved) {
            if ("drag".equals(interaction) || "resize".equals(interaction)) {
                ExplorerWindowState.remember(ExplorerWindowState.RULES,
                        mode.normalFrame(visibleFrame()), mode.isMaximized());
            }
        }
        interaction = "none";
        resizeHandle = "";
        interactionMoved = false;
    }

    private static boolean hasWest(String handle) {
        return handle != null && ("w".equals(handle) || "nw".equals(handle) || "sw".equals(handle));
    }

    private static boolean hasNorth(String handle) {
        return handle != null && ("n".equals(handle) || "ne".equals(handle) || "nw".equals(handle));
    }

    // ------------------------------------------------------------ 工具

    private VirtualFileSystem fs() {
        return FileExplorerWindow.getFs();
    }

    private List<VirtualFileSystem.Entry> allItems() {
        VirtualFileSystem fs = fs();
        if (fs == null) {
            return List.of();
        }
        // 规则可以指向任意已挂载磁盘；筛选候选项取全部磁盘，预览再按规则绑定的磁盘过滤。
        return fs.allFileEntries();
    }

    private List<VirtualFileSystem.Entry> allItemsForDisk(String diskId) {
        VirtualFileSystem fs = fs();
        if (fs == null || !diskAvailable(diskId)) {
            return List.of();
        }
        return fs.allFileEntriesForDrive(diskId);
    }

    private boolean diskAvailable(String diskId) {
        VirtualFileSystem fs = fs();
        return fs != null && diskId != null && !diskId.isBlank() && fs.driveRootKey(diskId) != null;
    }

    private String diskLabel(String diskId) {
        VirtualFileSystem fs = fs();
        if (diskId == null || diskId.isBlank()) {
            return t("informationera.rules.disk_none");
        }
        if (fs != null && fs.driveRootKey(diskId) != null) {
            String name = fs.driveName(diskId);
            if (name != null && !name.isBlank()) {
                return name;
            }
            VirtualFileSystem.Folder root = fs.folder(fs.driveRootKey(diskId));
            if (root != null && root.name != null && !root.name.isBlank()) {
                return root.name;
            }
            return DiskId.CARD.wire().equals(diskId) ? t("informationera.fe.disk_type") : diskId;
        }
        return t("informationera.rules.disk_missing_short", shortDisk(diskId));
    }

    private static String shortDisk(String diskId) {
        if (diskId == null || diskId.isBlank()) {
            return "?";
        }
        return diskId.length() <= 18 ? diskId : diskId.substring(0, 8) + "…" + diskId.substring(diskId.length() - 6);
    }

    private boolean usableFolder(String diskId, String folderId) {
        VirtualFileSystem fs = fs();
        if (fs == null || !diskAvailable(diskId) || folderId == null || folderId.isBlank()) {
            return false;
        }
        String normalized = "/".equals(folderId.trim()) ? DiskFolder.ROOT_ID : folderId.trim();
        String key = DriveKey.key(diskId, normalized);
        if (fs.folder(key) == null || !diskId.equals(fs.driveIdOf(key))) {
            return false;
        }
        if (DriveKey.isRootKey(key)) {
            return true;
        }
        String recycle = fs.recycleKeyOf(key);
        return recycle == null || !fs.isWithin(key, recycle);
    }

    /** 目标有效，或保存了安全的恢复名称链；自动建目录开关只影响执行时是否创建。 */
    private boolean ruleDestinationUsable(PathRuleDraftModel.Rule rule) {
        if (rule == null || !diskAvailable(rule.diskId)) {
            // 绑定磁盘当前不可用：本地直接阻断保存，服务端也不会把目标改绑到别的盘。
            return false;
        }
        if (usableFolder(rule.diskId, rule.destination)) {
            return true;
        }
        if (folderExists(rule.diskId, rule.destination)) {
            // 文件夹仍存在但位于回收站树/不是普通目标：名称链不能绕过服务端的拒绝。
            return false;
        }
        return !rule.destinationPath.isEmpty();
    }

    private boolean folderExists(String diskId, String folderId) {
        VirtualFileSystem fs = fs();
        if (fs == null || !diskAvailable(diskId) || folderId == null || folderId.isBlank()) {
            return false;
        }
        String normalized = "/".equals(folderId.trim()) ? DiskFolder.ROOT_ID : folderId.trim();
        return fs.folder(DriveKey.key(diskId, normalized)) != null;
    }

    private String destinationText(String diskId, String folderId) {
        VirtualFileSystem fs = fs();
        String prefix = diskLabel(diskId);
        if (folderId == null || folderId.isBlank() || "/".equals(folderId)) {
            return prefix + " › /";
        }
        String key = DriveKey.key(diskId, folderId.trim());
        VirtualFileSystem.Folder folder = fs == null ? null : fs.folder(key);
        if (folder == null) {
            return prefix + " › " + t("informationera.rules.folder_missing_short", folderId);
        }
        List<String> names = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        String cursor = key;
        while (cursor != null && visited.add(cursor)) {
            VirtualFileSystem.Folder current = fs.folder(cursor);
            if (current == null) {
                break;
            }
            if (DriveKey.isRootKey(cursor)) {
                break;
            }
            names.add(0, current.name);
            cursor = current.parentKey;
        }
        return prefix + " › " + String.join(" › ", names);
    }

    /** 目标存在时显示真实路径；已删除但保留恢复名称链时显示候选路径并标注缺失。 */
    private String destinationText(String diskId, String folderId, List<String> path) {
        if (usableFolder(diskId, folderId)) {
            return destinationText(diskId, folderId);
        }
        if (path != null && !path.isEmpty()) {
            return diskLabel(diskId) + " › " + String.join(" › ", path)
                    + " · " + t("informationera.rules.folder_missing_short", folderId);
        }
        return destinationText(diskId, folderId);
    }

    private String ruleName(PathRuleDraftModel.Rule rule) {
        return rule.template.name.isBlank() ? t("informationera.rules.unnamed") : rule.template.name;
    }

    private String entryName(VirtualFileSystem.Entry entry) {
        String localized = ExplorerKeywordIndex.localizedName(entry.itemId);
        return localized == null || localized.isBlank() ? entry.name : localized;
    }

    private boolean matchesServerSearch(VirtualFileSystem.Entry entry, String query) {
        String localized = ExplorerKeywordIndex.localizedName(entry.itemId);
        String haystack = (entry.itemId + " " + (localized == null ? entry.name : localized))
                .toLowerCase(Locale.ROOT);
        String needle = query.toLowerCase(Locale.ROOT);
        if (needle.indexOf('*') < 0 && needle.indexOf('?') < 0) {
            return haystack.contains(needle);
        }
        return ExplorerSearch.matchesPlain(haystack, needle);
    }

    private ExplorerFilterSelection selectionOf(ExplorerFilterTemplate template) {
        ExplorerFilterSelection selection = new ExplorerFilterSelection();
        for (String value : template.tags) {
            selection.add(ExplorerFilterSelection.Kind.TAG, value);
        }
        for (String value : template.mods) {
            selection.add(ExplorerFilterSelection.Kind.MOD, value);
        }
        for (String value : template.tabs) {
            selection.add(ExplorerFilterSelection.Kind.TAB, value);
        }
        for (String value : template.keywords) {
            selection.add(ExplorerFilterSelection.Kind.KEYWORD, value);
        }
        selection.includeSubfolders = template.includeSubfolders;
        selection.dedupe = template.dedupe;
        return selection;
    }

    private void setText(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setTextContent(text == null ? "" : text);
        }
    }

    private void setTitle(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setAttribute("title", text == null ? "" : text);
        }
    }

    private void setDisabled(String id, boolean disabled) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        element.setAttribute("aria-disabled", disabled ? "true" : "false");
        if (disabled) {
            element.getClassList().add("disabled");
        } else {
            element.getClassList().remove("disabled");
        }
    }

    private static String shortChipId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.length() <= 8 ? raw : raw.substring(0, 8);
    }

    private static String specialModeLabel(String mode) {
        PathRuleSpecial special = PathRuleSpecial.decode(mode);
        return special == null ? t("informationera.rules.special.unknown") : t(special.labelKey());
    }

    private static String specialModeHelp(String mode) {
        PathRuleSpecial special = PathRuleSpecial.decode(mode);
        return special == null
                ? "informationera.rules.special.unknown_help"
                : special.helpKey();
    }

    private static String specialBaseLabel(boolean useAutoFolder) {
        return t(useAutoFolder
                ? "informationera.rules.special.base_auto_short"
                : "informationera.rules.special.base_root_short");
    }

    private static String specialBaseDetail(boolean useAutoFolder) {
        return useAutoFolder
                ? t("informationera.rules.special.base_auto",
                        t("informationera.rules.special.auto_folder"))
                : t("informationera.rules.special.base_root");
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

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException malformed) {
            return fallback;
        }
    }

    private static String px(double value) {
        return FileExplorerController.px(value);
    }

    private static String escape(String value) {
        return FileExplorerController.escape(value);
    }
}
