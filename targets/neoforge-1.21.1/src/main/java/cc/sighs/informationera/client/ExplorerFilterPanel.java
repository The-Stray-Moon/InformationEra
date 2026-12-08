package cc.sighs.informationera.client;

import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static cc.sighs.informationera.client.FileExplorerText.t;

/**
 * 可复用的资源管理器筛选视图：条件 chip、补全、候选弹窗、五区模板选择弹窗、模板保存与历史。
 *
 * <p>同一个组件同时服务文件资源管理器的右侧筛选窗格和路径规则编辑器。它只持有筛选条件本身，
 * 不关心宿主窗口是浏览磁盘还是编辑规则：候选范围、搜索文本、状态栏和“条件变化后重画什么”
 * 都由 {@link Host} 提供。这样两处用的是同一份渲染/交互/模板逻辑，而不是各自维护一份简化副本。
 *
 * <p>组件按 id 在<b>自己的 Document</b> 内查找 DOM。资源管理器与规则窗口各是独立 Document，
 * 因此两边的 {@code fe-filter-*} 元素不会互相干扰。
 */
final class ExplorerFilterPanel {

    /** 宿主窗口需要提供的上下文；所有方法都在客户端线程调用。 */
    interface Host {
        Document document();

        /** 当前搜索框文本；应用模板和重置筛选会通过 {@link #setSearchText} 回写。 */
        String searchText();

        void setSearchText(String text);

        /** 候选全集所覆盖的条目；{@code includeSubfolders} 来自筛选窗格的“展开子目录”开关。 */
        List<VirtualFileSystem.Entry> filterScopeEntries(boolean includeSubfolders);

        /** 条件、模板或开关变化后重画宿主结果区（资源管理器的内容列表 / 规则的命中预览）。 */
        void onFilterChanged();

        void setStatusMessage(String message);

        /** 收起宿主的临时浮层（物品提示、右键菜单等）。 */
        void dismissTransientUi();
    }

    private final Host host;
    private final ExplorerFilterSelection selection = new ExplorerFilterSelection();

    private boolean filterDialogOpen;
    private ExplorerFilterSelection.Kind filterDialogKind = ExplorerFilterSelection.Kind.TAG;
    /** 当前筛选弹窗是否切换到“模板”模式；五段结构复用同一套 DOM。 */
    private boolean filterDialogTemplates;
    /** 当前完整应用的模板名称；手工改动任一规则后清空。 */
    private String appliedTemplate;
    /** 保存模板的命名弹窗状态。 */
    private boolean templateSaveDialogOpen;
    private boolean templateSaveConfirmOverwrite;
    private String templateSaveConfirmName;

    /** 当前范围内每类条件的候选全集；范围/视图变化时整体失效。 */
    private final Map<ExplorerFilterSelection.Kind, List<String>> candidateCache =
            new EnumMap<>(ExplorerFilterSelection.Kind.class);
    /** 已按最新语言重绘筛选界面的版本。 */
    private int languageVersion = -1;
    /** 候选缓存对应的语言版本；单独记录，避免取候选时提前吞掉界面重绘。 */
    private int candidateLanguageVersion = -1;

    ExplorerFilterPanel(Host host) {
        this.host = host;
    }

    ExplorerFilterSelection selection() {
        return selection;
    }

    String appliedTemplate() {
        return appliedTemplate;
    }

    boolean isDialogOpen() {
        return filterDialogOpen;
    }

    boolean isSaveDialogOpen() {
        return templateSaveDialogOpen;
    }

    /** 挂载新窗口/重新打开面板时回到干净状态。 */
    void reset() {
        selection.clear();
        selection.includeSubfolders = false;
        selection.dedupe = false;
        appliedTemplate = null;
        filterDialogOpen = false;
        filterDialogTemplates = false;
        templateSaveDialogOpen = false;
        templateSaveConfirmOverwrite = false;
        templateSaveConfirmName = null;
        candidateCache.clear();
        languageVersion = -1;
        candidateLanguageVersion = -1;
    }

    void closeDialogs() {
        closeFilterDialog();
        closeTemplateSaveDialog();
    }

    /** 绑定两个弹窗的关闭按钮、遮罩、确定/取消与 Esc；每个 Document 只调用一次。 */
    void bindDialogs() {
        if (host.document() == null) {
            return;
        }
        Document document = host.document();
        Element filterClose = document.getElementById("fe-filter-dialog-close");
        if (filterClose != null) {
            filterClose.addEventListener("click", e -> closeFilterDialog());
        }
        Element filterOverlay = document.getElementById("fe-filter-dialog-overlay");
        if (filterOverlay != null) {
            filterOverlay.addEventListener("click", e -> closeFilterDialog());
        }
        document.addEventListener("keydown", e -> {
            if (e instanceof KeyEvent ke && "Escape".equalsIgnoreCase(ke.key) && filterDialogOpen) {
                closeFilterDialog();
            }
        });

        Element templateSaveClose = document.getElementById("fe-template-save-close");
        if (templateSaveClose != null) {
            templateSaveClose.addEventListener("click", e -> closeTemplateSaveDialog());
        }
        Element templateSaveCancel = document.getElementById("fe-template-save-cancel");
        if (templateSaveCancel != null) {
            templateSaveCancel.addEventListener("click", e -> closeTemplateSaveDialog());
        }
        Element templateSaveOverlay = document.getElementById("fe-template-save-overlay");
        if (templateSaveOverlay != null) {
            templateSaveOverlay.addEventListener("click", e -> closeTemplateSaveDialog());
        }
        Element templateSaveOk = document.getElementById("fe-template-save-ok");
        if (templateSaveOk != null) {
            templateSaveOk.addEventListener("click", e -> {
                // 双击的第二下不当作“再次确认覆盖”，避免手快双击直接吞掉同名模板。
                if (e instanceof MouseEvent me && me.clickCount >= 2) {
                    return;
                }
                saveTemplateFromDialog();
            });
        }
        Element templateSaveName = document.getElementById("fe-template-save-name");
        if (templateSaveName != null) {
            templateSaveName.addEventListener("input", e -> onTemplateSaveNameChanged());
            templateSaveName.addEventListener("keyup", e -> {
                if (e instanceof KeyEvent ke && "Escape".equals(ke.key)) {
                    return;
                }
                onTemplateSaveNameChanged();
            });
            templateSaveName.addEventListener("keydown", e -> {
                e.stopPropagation();
                if (!(e instanceof KeyEvent ke)) {
                    return;
                }
                if ("Enter".equals(ke.key)) {
                    saveTemplateFromDialog();
                } else if ("Escape".equals(ke.key)) {
                    closeTemplateSaveDialog();
                }
            });
        }
        document.addEventListener("keydown", e -> {
            if (e instanceof KeyEvent ke && "Escape".equalsIgnoreCase(ke.key) && templateSaveDialogOpen) {
                closeTemplateSaveDialog();
            }
        });
    }

    /**
     * 语种切换/资源重载后清空候选。
     *
     * @return 是否真的发生了语言变化；宿主收到 true 后重画窗格与内容
     */
    boolean tickLanguage() {
        int version = ExplorerKeywordIndex.languageVersion();
        if (version == languageVersion) {
            return false;
        }
        languageVersion = version;
        candidateLanguageVersion = version;
        candidateCache.clear();
        return true;
    }

    // ------------------------------------------------------------ 筛选窗格

    /** 筛选窗格：顶部两个开关 + 四组条件 + 模板选择 + 底部操作。 */
    void renderPane() {
        Element pane = host.document() == null ? null : host.document().getElementById("fe-filter-pane");
        if (pane == null) {
            return;
        }
        double scroll = pane.getScrollTop();
        Element oldScroll = pane.querySelector(".fe-filter-scroll");
        if (oldScroll != null) {
            scroll = oldScroll.getScrollTop();
        }
        Element active = host.document().getActiveElement();
        ExplorerFilterSelection.Kind focusedKind = active == null
                ? null : ExplorerFilterSelection.Kind.byKey(active.getAttribute("data-filter-input"));
        boolean templateFocused = active != null
                && active == host.document().getElementById("fe-filter-template-input");
        Map<ExplorerFilterSelection.Kind, String> typed = new EnumMap<>(ExplorerFilterSelection.Kind.class);
        for (Element input : pane.querySelectorAll(".fe-filter-input")) {
            ExplorerFilterSelection.Kind kind = ExplorerFilterSelection.Kind.byKey(input.getAttribute("data-filter-input"));
            if (kind != null) {
                typed.put(kind, input.getValue());
            }
        }
        Element oldTemplateInput = host.document().getElementById("fe-filter-template-input");
        String templateTyped = oldTemplateInput == null ? "" : oldTemplateInput.getValue();

        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"fe-filter-scroll\">");
        sb.append("<div class=\"fe-filter-head\">");
        sb.append("<span class=\"fe-filter-title\">").append(escape(t("informationera.fe.filter"))).append("</span>");
        sb.append("<button class=\"guide-help-link fe-filter-help\" id=\"fe-filter-help\" type=\"button\" data-guide-topic=\"")
          .append(GuideTopic.FILTERS.token()).append("\" data-guide-label-key=\"")
          .append(GuideTopic.FILTERS.labelKey()).append("\" data-guide-text=\"1\">")
          .append(escape(t(GuideTopic.FILTERS.labelKey()))).append("</button>");
        sb.append("<button class=\"fe-filter-clear button button-normal button-small\" id=\"fe-filter-clear\" type=\"button\">")
          .append(escape(t("informationera.fe.filter_clear"))).append("</button>");
        sb.append("</div>");

        appendFilterSwitch(sb, "fe-filter-dedupe", "informationera.fe.filter_dedupe", selection.dedupe);
        appendFilterSwitch(sb, "fe-filter-subfolders", "informationera.fe.filter_expand_subfolders",
                selection.includeSubfolders);

        for (ExplorerFilterSelection.Kind kind : ExplorerFilterSelection.Kind.values()) {
            appendFilterSection(sb, kind);
        }
        appendFilterTemplateSection(sb);
        sb.append("</div>");
        appendFilterFooter(sb);
        pane.setInnerHTML(sb.toString());

        for (Element input : pane.querySelectorAll(".fe-filter-input")) {
            ExplorerFilterSelection.Kind kind = ExplorerFilterSelection.Kind.byKey(input.getAttribute("data-filter-input"));
            if (kind != null) {
                input.setValue(typed.getOrDefault(kind, ""));
            }
        }
        Element templateInput = host.document().getElementById("fe-filter-template-input");
        if (templateInput != null) {
            templateInput.setValue(templateTyped);
        }
        Element scrollPane = pane.querySelector(".fe-filter-scroll");
        if (scrollPane != null) {
            scrollPane.setScrollTop(scroll);
        }
        bindFilterPane();
        GuideHelp.localize(host.document());
        updateClearButton();
        if (!filterDialogOpen && focusedKind != null) {
            for (Element input : pane.querySelectorAll(".fe-filter-input")) {
                if (focusedKind.key().equals(input.getAttribute("data-filter-input"))) {
                    input.focus();
                    String text = typed.getOrDefault(focusedKind, "");
                    if (!text.isEmpty()) {
                        updateFilterSuggestions(focusedKind, text);
                    }
                    break;
                }
            }
        } else if (!filterDialogOpen && templateFocused && templateInput != null) {
            templateInput.focus();
            if (!templateTyped.isEmpty()) {
                updateFilterTemplateSuggestions(templateTyped);
            }
        }
    }

    private void appendFilterSwitch(StringBuilder sb, String id, String labelKey, boolean checked) {
        sb.append("<div class=\"fe-filter-switch-row\" id=\"").append(id).append("\" role=\"switch\" aria-checked=\"")
          .append(checked ? "true" : "false").append("\">");
        sb.append("<span class=\"fe-filter-switch switch").append(checked ? " on" : "")
          .append("\" aria-checked=\"").append(checked ? "true" : "false").append("\"></span>");
        sb.append("<span class=\"fe-filter-switch-label\">").append(escape(t(labelKey))).append("</span>");
        sb.append("</div>");
    }

    private void appendFilterTemplateSection(StringBuilder sb) {
        sb.append("<div class=\"fe-filter-section fe-filter-template-section\">");
        sb.append("<div class=\"fe-filter-section-head\">");
        sb.append("<span class=\"fe-filter-section-title\">")
          .append(escape(t("informationera.fe.filter_templates"))).append("</span>");
        sb.append("<button class=\"fe-filter-more button button-normal button-small\" type=\"button\" id=\"fe-filter-template-more\" aria-label=\"")
          .append(escape(t("informationera.fe.filter_choose"))).append("\">")
          .append(escape(t("informationera.fe.filter_choose"))).append(" ▾</button>");
        sb.append("</div>");
        sb.append("<div class=\"fe-filter-chips\" id=\"fe-filter-template-chips\">");
        appendFilterTemplateChipContent(sb);
        sb.append("</div>");
        sb.append("<div class=\"fe-filter-input-wrap\">");
        sb.append("<input class=\"form-input-2 fe-filter-input fe-filter-template-input\" id=\"fe-filter-template-input\"")
          .append(" type=\"text\" placeholder=\"")
          .append(escape(t("informationera.fe.filter_template_input_placeholder"))).append("\">");
        sb.append("<div class=\"fe-filter-suggest menu\" id=\"fe-filter-template-suggest\" style=\"display:none;\"></div>");
        sb.append("</div></div>");
    }

    private void appendFilterFooter(StringBuilder sb) {
        sb.append("<div class=\"fe-filter-footer\">");
        sb.append("<button class=\"fe-filter-action button button-normal button-small button-wide\" id=\"fe-filter-save-template\" type=\"button\">")
          .append(escape(t("informationera.fe.filter_save_template"))).append("</button>");
        sb.append("</div>");
    }

    /** 清除按钮现在负责搜索、条件、两个开关和模板标记，因此状态判断要覆盖全部规则。 */
    private boolean canClear() {
        return !host.searchText().isBlank()
                || !selection.isEmpty()
                || selection.includeSubfolders
                || selection.dedupe
                || appliedTemplate != null;
    }

    void updateClearButton() {
        Element button = host.document() == null ? null : host.document().getElementById("fe-filter-clear");
        if (button == null) {
            return;
        }
        boolean enabled = canClear();
        button.setAttribute("aria-disabled", enabled ? "false" : "true");
        if (enabled) {
            button.getClassList().remove("disabled");
        } else {
            button.getClassList().add("disabled");
        }
    }

    private void appendFilterTemplateChipContent(StringBuilder sb) {
        if (appliedTemplate == null) {
            sb.append("<span class=\"fe-filter-none\">")
              .append(escape(t("informationera.fe.filter_template_none"))).append("</span>");
        } else {
            sb.append(filterTemplateChipHtml(appliedTemplate));
        }
    }

    private String filterTemplateChipHtml(String name) {
        StringBuilder sb = new StringBuilder();
        sb.append("<span class=\"fe-filter-chip fe-filter-template-chip\" data-template-chip=\"")
          .append(escape(name)).append("\" title=\"").append(escape(name)).append("\">");
        sb.append("<span class=\"fe-filter-chip-text\">").append(escape(name)).append("</span>");
        sb.append("<span class=\"fe-filter-chip-x tag-close\" role=\"button\" aria-label=\"")
          .append(escape(t("informationera.fe.filter_template_remove"))).append("\">×</span>");
        sb.append("</span>");
        return sb.toString();
    }

    private void updateFilterTemplateChip() {
        Element chips = host.document() == null ? null : host.document().getElementById("fe-filter-template-chips");
        if (chips == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        appendFilterTemplateChipContent(sb);
        chips.setInnerHTML(sb.toString());
        bindFilterTemplateChips(chips);
    }

    private void bindFilterTemplateChips(Element scope) {
        for (Element chip : scope.querySelectorAll(".fe-filter-template-chip")) {
            chip.addEventListener("click", e -> {
                e.stopPropagation();
                if (appliedTemplate == null) {
                    return;
                }
                clearAppliedTemplate();
                if (filterDialogOpen && filterDialogTemplates) {
                    renderFilterDialog();
                }
            });
        }
    }

    /** 手工改动任一规则后清空“当前应用模板”，避免继续显示为完全匹配。 */
    void clearAppliedTemplate() {
        if (appliedTemplate == null) {
            return;
        }
        appliedTemplate = null;
        updateFilterTemplateChip();
        updateClearButton();
    }

    private void appendFilterSection(StringBuilder sb, ExplorerFilterSelection.Kind kind) {
        String key = escape(kind.key());
        sb.append("<div class=\"fe-filter-section\" data-filter-section=\"").append(key).append("\">");
        sb.append("<div class=\"fe-filter-section-head\">");
        sb.append("<span class=\"fe-filter-section-title\">").append(escape(t(kind.labelKey()))).append("</span>");
        sb.append("<button class=\"fe-filter-more button button-normal button-small\" type=\"button\" data-filter-more=\"").append(key)
          .append("\" aria-label=\"").append(escape(t("informationera.fe.filter_choose")))
          .append("\">").append(escape(t("informationera.fe.filter_choose"))).append(" ▾</button>");
        sb.append("</div>");
        sb.append("<div class=\"fe-filter-chips\" data-filter-chips=\"").append(key).append("\">");
        Set<String> selected = selection.values(kind);
        if (selected.isEmpty()) {
            sb.append("<span class=\"fe-filter-none\">").append(escape(t("informationera.fe.filter_none")))
              .append("</span>");
        } else {
            for (String value : selected) {
                sb.append(filterChipHtml(kind, value, true));
            }
        }
        sb.append("</div>");
        sb.append("<div class=\"fe-filter-input-wrap\">");
        sb.append("<input class=\"form-input-2 fe-filter-input\" type=\"text\" data-filter-input=\"").append(key)
          .append("\" placeholder=\"").append(escape(t("informationera.fe.filter_add_placeholder", t(kind.labelKey()))))
          .append("\">");
        sb.append("<div class=\"fe-filter-suggest menu\" data-filter-suggest=\"").append(key)
          .append("\" style=\"display:none;\"></div>");
        sb.append("</div></div>");
    }

    private String filterChipHtml(ExplorerFilterSelection.Kind kind, String value, boolean removable) {
        String label = ExplorerFilterCatalog.label(kind, value);
        StringBuilder sb = new StringBuilder();
        sb.append("<span class=\"fe-filter-chip tag tag-outlined\" data-chip-kind=\"").append(escape(kind.key()))
          .append("\" data-chip-value=\"").append(escape(value))
          .append("\" title=\"").append(escape(value)).append("\">");
        sb.append("<span class=\"fe-filter-chip-text\">").append(escape(label)).append("</span>");
        if (removable) {
            sb.append("<span class=\"fe-filter-chip-x tag-close\" role=\"button\" aria-label=\"")
              .append(escape(t("informationera.fe.filter_remove"))).append("\">×</span>");
        }
        sb.append("</span>");
        return sb.toString();
    }

    private void bindFilterPane() {
        Element pane = host.document() == null ? null : host.document().getElementById("fe-filter-pane");
        if (pane == null) {
            return;
        }
        Element clear = pane.querySelector("#fe-filter-clear");
        if (clear != null) {
            clear.addEventListener("click", e -> {
                e.stopPropagation();
                if ("true".equals(clear.getAttribute("aria-disabled"))) {
                    return;
                }
                resetFilter();
            });
        }
        Element switchRow = pane.querySelector("#fe-filter-subfolders");
        if (switchRow != null) {
            switchRow.addEventListener("click", e -> {
                e.stopPropagation();
                clearAppliedTemplate();
                selection.includeSubfolders = !selection.includeSubfolders;
                invalidateCandidates();
                refreshFilterViews();
            });
        }
        Element dedupeRow = pane.querySelector("#fe-filter-dedupe");
        if (dedupeRow != null) {
            dedupeRow.addEventListener("click", e -> {
                e.stopPropagation();
                clearAppliedTemplate();
                selection.dedupe = !selection.dedupe;
                refreshFilterViews();
            });
        }
        Element templateMore = pane.querySelector("#fe-filter-template-more");
        if (templateMore != null) {
            templateMore.addEventListener("click", e -> {
                e.stopPropagation();
                showTemplateDialog();
            });
        }
        Element templateInput = pane.querySelector("#fe-filter-template-input");
        if (templateInput != null) {
            templateInput.addEventListener("input", e -> updateFilterTemplateSuggestions(templateInput.getValue()));
            templateInput.addEventListener("keyup", e -> {
                if (e instanceof KeyEvent ke && "Escape".equals(ke.key)) {
                    return;
                }
                updateFilterTemplateSuggestions(templateInput.getValue());
            });
            templateInput.addEventListener("focus", e -> updateFilterTemplateSuggestions(templateInput.getValue()));
            templateInput.addEventListener("keydown", e -> {
                e.stopPropagation();
                if (!(e instanceof KeyEvent ke)) {
                    return;
                }
                if ("Enter".equals(ke.key)) {
                    submitFilterTemplateInput(templateInput);
                } else if ("Escape".equals(ke.key)) {
                    showFilterTemplateSuggestions(List.of());
                }
            });
        }
        Element saveTemplate = pane.querySelector("#fe-filter-save-template");
        if (saveTemplate != null) {
            saveTemplate.addEventListener("click", e -> {
                e.stopPropagation();
                showTemplateSaveDialog();
            });
        }
        bindFilterTemplateChips(pane);
        for (Element more : pane.querySelectorAll(".fe-filter-more")) {
            ExplorerFilterSelection.Kind kind = ExplorerFilterSelection.Kind.byKey(more.getAttribute("data-filter-more"));
            if (kind != null) {
                more.addEventListener("click", e -> {
                    e.stopPropagation();
                    showFilterDialog(kind);
                });
            }
        }
        for (Element input : pane.querySelectorAll(".fe-filter-input")) {
            ExplorerFilterSelection.Kind kind = ExplorerFilterSelection.Kind.byKey(input.getAttribute("data-filter-input"));
            if (kind == null) {
                continue;
            }
            input.addEventListener("input", e -> updateFilterSuggestions(kind, input.getValue()));
            input.addEventListener("keyup", e -> {
                if (e instanceof KeyEvent ke && "Escape".equals(ke.key)) {
                    return;
                }
                updateFilterSuggestions(kind, input.getValue());
            });
            input.addEventListener("focus", e -> updateFilterSuggestions(kind, input.getValue()));
            input.addEventListener("keydown", e -> {
                e.stopPropagation();
                if (!(e instanceof KeyEvent ke)) {
                    return;
                }
                if ("Enter".equals(ke.key)) {
                    submitFilterInput(kind, input);
                } else if ("Escape".equals(ke.key)) {
                    showFilterSuggestions(kind, List.of());
                }
            });
        }
        for (Element chip : pane.querySelectorAll(".fe-filter-chip")) {
            chip.addEventListener("click", e -> {
                e.stopPropagation();
                ExplorerFilterSelection.Kind kind = ExplorerFilterSelection.Kind.byKey(chip.getAttribute("data-chip-kind"));
                String value = chip.getAttribute("data-chip-value");
                if (kind != null && value != null) {
                    removeFilterValue(kind, value);
                }
            });
        }
    }

    private void addFilterValue(ExplorerFilterSelection.Kind kind, String rawValue) {
        if (rawValue != null) {
            addFilterValues(kind, List.of(rawValue));
        }
    }

    /** 一次加入多个值；去重后只在真的新增了条件时刷新界面。 */
    private void addFilterValues(ExplorerFilterSelection.Kind kind, List<String> rawValues) {
        if (kind == null || rawValues == null || rawValues.isEmpty()) {
            return;
        }
        boolean changed = false;
        for (String rawValue : rawValues) {
            String value = ExplorerFilterSelection.normalize(rawValue);
            if (value == null) {
                continue;
            }
            if (selection.add(kind, value)) {
                ExplorerPreferences.recordFilterUse(kind.key(), value);
                changed = true;
            }
        }
        if (changed) {
            clearAppliedTemplate();
            invalidateCandidates();
            refreshFilterViews();
        }
    }

    private void removeFilterValue(ExplorerFilterSelection.Kind kind, String rawValue) {
        if (kind == null || !selection.remove(kind, rawValue)) {
            return;
        }
        clearAppliedTemplate();
        invalidateCandidates();
        refreshFilterViews();
    }

    /** 重置整套筛选规则：条件、搜索、两个开关和当前应用模板都清空；模板本身与历史保留。 */
    void resetFilter() {
        selection.reset();
        appliedTemplate = null;
        host.setSearchText("");
        Element pane = host.document() == null ? null : host.document().getElementById("fe-filter-pane");
        if (pane != null) {
            for (Element input : pane.querySelectorAll("input")) {
                input.setValue("");
            }
        }
        invalidateCandidates();
        refreshFilterViews();
    }

    // ------------------------------------------------------------ 模板

    /** 应用模板：整套替换当前规则（搜索、四类条件、展开、去重），不做递归引用。 */
    void applyTemplate(ExplorerFilterTemplate template) {
        if (template == null) {
            return;
        }
        selection.reset();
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
        host.setSearchText(template.search);
        Element pane = host.document() == null ? null : host.document().getElementById("fe-filter-pane");
        if (pane != null) {
            for (Element input : pane.querySelectorAll("input")) {
                input.setValue("");
            }
        }
        Element dialogSearch = host.document() == null
                ? null : host.document().getElementById("fe-filter-dialog-search");
        if (dialogSearch != null) {
            dialogSearch.setValue("");
        }
        appliedTemplate = template.name;
        ExplorerPreferences.recordFilterUse(ExplorerFilterTemplate.HISTORY_KIND, template.name);
        invalidateCandidates();
        refreshFilterViews();
    }

    void applyTemplateByName(String name) {
        ExplorerFilterTemplate template = ExplorerPreferences.filterTemplate(name);
        if (template == null) {
            host.setStatusMessage(t("informationera.fe.filter_template_missing"));
            return;
        }
        applyTemplate(template);
    }

    /**
     * 编辑器切换到一条规则时载入它的筛选快照：不记模板使用历史、不改“高频/最近”，
     * 只把条件和搜索填进窗格，并重画宿主预览。
     */
    void loadTemplate(ExplorerFilterTemplate template) {
        if (template == null) {
            return;
        }
        selection.reset();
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
        appliedTemplate = template.name == null || template.name.isBlank() ? null : template.name;
        host.setSearchText(template.search);
        invalidateCandidates();
        renderPane();
        host.onFilterChanged();
    }

    /** 把当前搜索与条件拍成模板快照；名称由调用方提供。 */
    ExplorerFilterTemplate capture(String name) {
        return ExplorerFilterTemplate.capture(name, host.searchText(), selection);
    }

    // ---------- 保存筛选模板 ----------

    private void showTemplateSaveDialog() {
        Element dialog = host.document() == null ? null : host.document().getElementById("fe-template-save-dialog");
        Element overlay = host.document() == null ? null : host.document().getElementById("fe-template-save-overlay");
        if (dialog == null || overlay == null) {
            return;
        }
        host.dismissTransientUi();
        templateSaveDialogOpen = true;
        templateSaveConfirmOverwrite = false;
        templateSaveConfirmName = null;
        Element title = host.document().getElementById("fe-template-save-title");
        if (title != null) {
            title.setTextContent(t("informationera.fe.filter_template_save_title"));
        }
        Element message = host.document().getElementById("fe-template-save-message");
        if (message != null) {
            message.setTextContent("");
        }
        Element input = host.document().getElementById("fe-template-save-name");
        if (input != null) {
            input.setValue("");
            input.setPlaceholder(t("informationera.fe.filter_template_name_placeholder"));
        }
        Element ok = host.document().getElementById("fe-template-save-ok");
        if (ok != null) {
            ok.setTextContent(t("informationera.fe.filter_template_save"));
        }
        Element cancel = host.document().getElementById("fe-template-save-cancel");
        if (cancel != null) {
            cancel.setTextContent(t("informationera.fe.cancel"));
        }
        Size viewport = host.document().getViewportSize();
        double width = 420;
        double height = 210;
        dialog.setInlineStyleProperty("left", FileExplorerController.px(Math.max(8, (viewport.width() - width) / 2)));
        dialog.setInlineStyleProperty("top", FileExplorerController.px(Math.max(8, (viewport.height() - height) / 2)));
        dialog.setInlineStyleProperty("height", FileExplorerController.px(height));
        dialog.setInlineStyleProperty("display", "flex");
        overlay.setInlineStyleProperty("display", "block");
        if (input != null) {
            input.focus();
        }
    }

    void closeTemplateSaveDialog() {
        templateSaveDialogOpen = false;
        templateSaveConfirmOverwrite = false;
        templateSaveConfirmName = null;
        if (host.document() == null) {
            return;
        }
        Element dialog = host.document().getElementById("fe-template-save-dialog");
        Element overlay = host.document().getElementById("fe-template-save-overlay");
        if (dialog != null) {
            dialog.setInlineStyleProperty("display", "none");
        }
        if (overlay != null) {
            overlay.setInlineStyleProperty("display", "none");
        }
        Element input = host.document().getElementById("fe-template-save-name");
        if (input != null) {
            input.setValue("");
        }
    }

    /** 改名后必须重新确认是否覆盖同名模板，避免第一次警告后改个名仍沿用覆盖状态。 */
    void onTemplateSaveNameChanged() {
        Element input = host.document() == null ? null : host.document().getElementById("fe-template-save-name");
        String current = input == null || input.getValue() == null ? "" : input.getValue().trim();
        if (templateSaveConfirmOverwrite && current.equals(templateSaveConfirmName)) {
            return;
        }
        templateSaveConfirmOverwrite = false;
        templateSaveConfirmName = null;
        Element message = host.document() == null ? null : host.document().getElementById("fe-template-save-message");
        if (message != null) {
            message.setTextContent("");
        }
        Element ok = host.document() == null ? null : host.document().getElementById("fe-template-save-ok");
        if (ok != null) {
            ok.setTextContent(t("informationera.fe.filter_template_save"));
        }
    }

    void saveTemplateFromDialog() {
        if (!templateSaveDialogOpen) {
            return;
        }
        Element input = host.document() == null ? null : host.document().getElementById("fe-template-save-name");
        String name = input == null || input.getValue() == null ? "" : input.getValue().trim();
        Element message = host.document() == null ? null : host.document().getElementById("fe-template-save-message");
        if (name.isEmpty()) {
            templateSaveConfirmOverwrite = false;
            templateSaveConfirmName = null;
            if (message != null) {
                message.setTextContent(t("informationera.fe.filter_template_name_required"));
            }
            Element ok = host.document() == null ? null : host.document().getElementById("fe-template-save-ok");
            if (ok != null) {
                ok.setTextContent(t("informationera.fe.filter_template_save"));
            }
            return;
        }
        boolean exists = ExplorerPreferences.filterTemplateExists(name);
        if (exists && !templateSaveConfirmOverwrite) {
            PromptPolicy.Decision policy = ExplorerPreferences.prompts().templateOverwrite();
            if (policy == PromptPolicy.Decision.CANCEL) {
                closeTemplateSaveDialog();
                host.setStatusMessage(t("informationera.fe.filter_template_overwrite_cancelled"));
                return;
            }
            if (policy != PromptPolicy.Decision.CONFIRM) {
                // 第一次只警告，第二次才真正覆盖：防止同名保存直接吞掉旧模板。
                templateSaveConfirmOverwrite = true;
                templateSaveConfirmName = name;
                if (message != null) {
                    message.setTextContent(t("informationera.fe.filter_template_exists_confirm"));
                }
                Element ok = host.document() == null ? null : host.document().getElementById("fe-template-save-ok");
                if (ok != null) {
                    ok.setTextContent(t("informationera.fe.filter_template_overwrite"));
                }
                return;
            }
            // 自动确认沿用同一条正常保存路径，不额外弹窗、不重复写。
            templateSaveConfirmOverwrite = true;
            templateSaveConfirmName = name;
        }
        ExplorerFilterTemplate template = capture(name);
        ExplorerPreferences.saveFilterTemplate(template);
        appliedTemplate = template.name;
        closeTemplateSaveDialog();
        renderPane();
        if (filterDialogOpen && filterDialogTemplates) {
            renderFilterDialog();
        }
        host.setStatusMessage(t("informationera.fe.filter_template_saved"));
        host.onFilterChanged();
    }

    private ExplorerFilterTemplate resolveFilterTemplate(String rawText) {
        String text = ExplorerFilterSelection.normalize(rawText);
        if (text == null) {
            return null;
        }
        ExplorerFilterTemplate exact = ExplorerPreferences.filterTemplate(text);
        if (exact != null) {
            return exact;
        }
        List<String> suggestions = filterTemplateSuggestions(text, 1);
        return suggestions.isEmpty() ? null : ExplorerPreferences.filterTemplate(suggestions.get(0));
    }

    private List<String> filterTemplateSuggestions(String rawQuery, int limit) {
        String query = rawQuery == null ? "" : rawQuery.trim();
        List<String> result = new ArrayList<>();
        if (query.isEmpty() || limit <= 0) {
            return result;
        }
        for (String name : ExplorerPreferences.filterTemplateNames()) {
            if (ExplorerSearch.matches(name, query)) {
                result.add(name);
                if (result.size() >= limit) {
                    break;
                }
            }
        }
        return result;
    }

    private void updateFilterTemplateSuggestions(String rawQuery) {
        hideOtherFilterSuggestions(null);
        showFilterTemplateSuggestions(filterTemplateSuggestions(rawQuery, 8));
    }

    private void showFilterTemplateSuggestions(List<String> names) {
        Element box = host.document() == null ? null : host.document().getElementById("fe-filter-template-suggest");
        if (box == null) {
            return;
        }
        if (names.isEmpty()) {
            box.setInnerHTML("");
            box.setInlineStyleProperty("display", "none");
            return;
        }
        box.setInlineStyleProperty("display", "flex");
        StringBuilder sb = new StringBuilder();
        for (String name : names) {
            sb.append("<button class=\"fe-filter-suggestion menu-item\" type=\"button\" data-template-suggest=\"")
              .append(escape(name)).append("\" title=\"").append(escape(name)).append("\">")
              .append(escape(name)).append("</button>");
        }
        box.setInnerHTML(sb.toString());
        for (Element button : box.querySelectorAll(".fe-filter-suggestion")) {
            button.addEventListener("mousedown", e -> e.preventDefault());
            button.addEventListener("click", e -> {
                e.stopPropagation();
                String name = button.getAttribute("data-template-suggest");
                if (name != null) {
                    Element input = host.document().getElementById("fe-filter-template-input");
                    if (input != null) {
                        input.setValue("");
                    }
                    applyTemplateByName(name);
                }
            });
        }
    }

    private void submitFilterTemplateInput(Element input) {
        String text = input == null ? "" : input.getValue();
        ExplorerFilterTemplate template = resolveFilterTemplate(text);
        if (template == null) {
            host.setStatusMessage(t("informationera.fe.filter_template_missing"));
            return;
        }
        input.setValue("");
        applyTemplate(template);
    }

    /** 高频/最近里只展示仍然存在的模板，单行最多 8 个。 */
    private List<String> existingTemplateHistory(boolean frequent, int limit) {
        List<String> raw = frequent
                ? ExplorerPreferences.frequentFilterValues(ExplorerFilterTemplate.HISTORY_KIND, 80)
                : ExplorerPreferences.recentFilterValues(ExplorerFilterTemplate.HISTORY_KIND, 80);
        List<String> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String name : raw) {
            ExplorerFilterTemplate template = ExplorerPreferences.filterTemplate(name);
            if (template == null) {
                continue;
            }
            String key = name.toLowerCase(Locale.ROOT);
            if (!seen.add(key)) {
                continue;
            }
            result.add(template.name);
            if (result.size() >= limit) {
                break;
            }
        }
        return result;
    }

    private String filterTemplateHistoryRow(String title, List<String> names) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"fe-filter-dialog-section\">");
        sb.append("<div class=\"fe-filter-dialog-head\">").append(escape(title)).append("</div>");
        sb.append("<div class=\"fe-filter-history-row\">");
        if (names.isEmpty()) {
            sb.append("<span class=\"fe-filter-none\">").append(escape(t("informationera.fe.filter_none")))
              .append("</span>");
        } else {
            for (String name : names) {
                sb.append("<button class=\"fe-filter-history-value fe-filter-chip tag tag-outlined\" type=\"button\" data-filter-template-history=\"")
                  .append(escape(name)).append("\" title=\"").append(escape(name)).append("\">")
                  .append(escape(name)).append("</button>");
            }
        }
        sb.append("</div></div>");
        return sb.toString();
    }

    /** 条件变化后同时刷新窗格、弹窗和宿主结果区。 */
    private void refreshFilterViews() {
        renderPane();
        if (filterDialogOpen) {
            renderFilterDialog();
        }
        host.onFilterChanged();
    }

    /** 标签/创造标签页数据同步后，筛选窗格和候选重新读取。 */
    void onFilterDataChanged() {
        if (host.document() == null) {
            return;
        }
        invalidateCandidates();
        renderPane();
        if (filterDialogOpen) {
            renderFilterDialog();
        }
        host.onFilterChanged();
    }

    private void updateFilterSuggestions(ExplorerFilterSelection.Kind kind, String rawQuery) {
        hideOtherFilterSuggestions(kind);
        List<String> suggestions = filterSuggestions(kind, rawQuery, 8);
        showFilterSuggestions(kind, suggestions);
    }

    /** 只保留当前输入框的补全列表，避免多个输入的浮层同时挂着、点击时命中错误的候选。 */
    private void hideOtherFilterSuggestions(ExplorerFilterSelection.Kind keep) {
        Element pane = host.document() == null ? null : host.document().getElementById("fe-filter-pane");
        if (pane == null) {
            return;
        }
        for (Element box : pane.querySelectorAll(".fe-filter-suggest")) {
            String kindKey = box.getAttribute("data-filter-suggest");
            if (kindKey != null && !kindKey.equals(keep == null ? null : keep.key())) {
                box.setInnerHTML("");
                box.setInlineStyleProperty("display", "none");
            }
        }
        Element template = host.document().getElementById("fe-filter-template-suggest");
        if (template != null) {
            template.setInnerHTML("");
            template.setInlineStyleProperty("display", "none");
        }
    }

    private void showFilterSuggestions(ExplorerFilterSelection.Kind kind, List<String> suggestions) {
        Element pane = host.document() == null ? null : host.document().getElementById("fe-filter-pane");
        if (pane == null) {
            return;
        }
        Element box = null;
        for (Element candidate : pane.querySelectorAll(".fe-filter-suggest")) {
            if (kind.key().equals(candidate.getAttribute("data-filter-suggest"))) {
                box = candidate;
                break;
            }
        }
        if (box == null) {
            return;
        }
        if (suggestions.isEmpty()) {
            box.setInnerHTML("");
            box.setInlineStyleProperty("display", "none");
            return;
        }
        box.setInlineStyleProperty("display", "flex");
        StringBuilder sb = new StringBuilder();
        for (String value : suggestions) {
            sb.append("<button class=\"fe-filter-suggestion menu-item\" type=\"button\" data-suggest-kind=\"")
              .append(escape(kind.key())).append("\" data-suggest-value=\"").append(escape(value))
              .append("\" title=\"").append(escape(value)).append("\">")
              .append(escape(ExplorerFilterCatalog.label(kind, value))).append("</button>");
        }
        box.setInnerHTML(sb.toString());
        Element input = paneFilterInput(kind);
        for (Element button : box.querySelectorAll(".fe-filter-suggestion")) {
            button.addEventListener("mousedown", e -> e.preventDefault());
            button.addEventListener("click", e -> {
                e.stopPropagation();
                String value = button.getAttribute("data-suggest-value");
                if (value != null) {
                    if (input != null) {
                        input.setValue("");
                    }
                    addFilterValue(kind, value);
                }
            });
        }
    }

    private Element paneFilterInput(ExplorerFilterSelection.Kind kind) {
        Element pane = host.document() == null ? null : host.document().getElementById("fe-filter-pane");
        if (pane == null || kind == null) {
            return null;
        }
        for (Element input : pane.querySelectorAll(".fe-filter-input")) {
            if (kind.key().equals(input.getAttribute("data-filter-input"))) {
                return input;
            }
        }
        return null;
    }

    private void submitFilterInput(ExplorerFilterSelection.Kind kind, Element input) {
        String text = input == null ? "" : input.getValue();
        List<String> values = resolveFilterValues(kind, text);
        if (values.isEmpty()) {
            return;
        }
        input.setValue("");
        addFilterValues(kind, values);
    }

    /**
     * 把输入文本解析成一组条件值。整段文本能精确匹配显示文本或稳定 id 时只加一个；
     * 否则按逗号拆开逐项解析。标签/模组允许手工 id，创造标签页只接受能解析到稳定 id 的值。
     */
    private List<String> resolveFilterValues(ExplorerFilterSelection.Kind kind, String rawText) {
        if (kind == null) {
            return List.of();
        }
        boolean localizedSearch = kind == ExplorerFilterSelection.Kind.TAB
                || kind == ExplorerFilterSelection.Kind.KEYWORD;
        return ExplorerFilterMatching.resolve(rawText, kind != ExplorerFilterSelection.Kind.TAB,
                filterCandidates(kind), value -> ExplorerFilterCatalog.label(kind, value),
                localizedSearch);
    }

    private List<String> filterSuggestions(ExplorerFilterSelection.Kind kind, String rawQuery, int limit) {
        if (kind == null) {
            return List.of();
        }
        // 显示文本是补全的唯一匹配面：标签/模组显示英文 id，标签页/关键词显示当前本地化文本；
        // 拼音/首字母只用于标签页和关键词，标签/模组仍保持 id 的原文匹配语义。
        boolean localizedSearch = kind == ExplorerFilterSelection.Kind.TAB
                || kind == ExplorerFilterSelection.Kind.KEYWORD;
        return ExplorerFilterMatching.suggestions(rawQuery, limit, filterCandidates(kind),
                value -> ExplorerFilterCatalog.label(kind, value),
                localizedSearch);
    }

    private List<String> filterCandidates(ExplorerFilterSelection.Kind kind) {
        if (kind == null) {
            return List.of();
        }
        int languageVersion = ExplorerKeywordIndex.languageVersion();
        if (languageVersion != candidateLanguageVersion) {
            candidateLanguageVersion = languageVersion;
            candidateCache.clear();
        }
        List<String> cached = candidateCache.get(kind);
        if (cached != null) {
            return cached;
        }
        List<String> computed = ExplorerFilterCatalog.candidates(
                host.filterScopeEntries(selection.includeSubfolders), kind);
        candidateCache.put(kind, computed);
        return computed;
    }

    void invalidateCandidates() {
        candidateCache.clear();
    }

    // ------------------------------------------------------------ 筛选条件弹窗

    void showFilterDialog(ExplorerFilterSelection.Kind kind) {
        Element dialog = host.document() == null ? null : host.document().getElementById("fe-filter-dialog");
        Element overlay = host.document() == null ? null : host.document().getElementById("fe-filter-dialog-overlay");
        if (dialog == null || overlay == null || kind == null) {
            return;
        }
        host.dismissTransientUi();
        filterDialogKind = kind;
        filterDialogTemplates = false;
        filterDialogOpen = true;
        Element title = host.document().getElementById("fe-filter-dialog-title");
        if (title != null) {
            title.setTextContent(t("informationera.fe.filter_dialog_title", t(kind.labelKey())));
        }
        renderFilterDialog();
        Element dialogBody = host.document().getElementById("fe-filter-dialog-body");
        if (dialogBody != null) {
            dialogBody.setScrollTop(0);
        }
        showFilterDialogFrame(dialog, overlay);
    }

    /** 模板选择弹窗：复用五段结构（搜索、当前应用、高频、最近、全部模板）。 */
    void showTemplateDialog() {
        Element dialog = host.document() == null ? null : host.document().getElementById("fe-filter-dialog");
        Element overlay = host.document() == null ? null : host.document().getElementById("fe-filter-dialog-overlay");
        if (dialog == null || overlay == null) {
            return;
        }
        host.dismissTransientUi();
        filterDialogTemplates = true;
        filterDialogOpen = true;
        Element title = host.document().getElementById("fe-filter-dialog-title");
        if (title != null) {
            title.setTextContent(t("informationera.fe.filter_template_dialog_title"));
        }
        renderFilterDialog();
        Element dialogBody = host.document().getElementById("fe-filter-dialog-body");
        if (dialogBody != null) {
            dialogBody.setScrollTop(0);
        }
        showFilterDialogFrame(dialog, overlay);
    }

    private void showFilterDialogFrame(Element dialog, Element overlay) {
        Size viewport = host.document().getViewportSize();
        double width = 560;
        double height = Math.min(620, Math.max(280, viewport.height() - 120));
        double left = Math.max(8, (viewport.width() - width) / 2);
        double top = Math.max(8, (viewport.height() - height) / 2);
        dialog.setInlineStyleProperty("left", FileExplorerController.px(left));
        dialog.setInlineStyleProperty("top", FileExplorerController.px(top));
        dialog.setInlineStyleProperty("height", FileExplorerController.px(height));
        dialog.setInlineStyleProperty("display", "flex");
        overlay.setInlineStyleProperty("display", "block");
        Element search = host.document().getElementById("fe-filter-dialog-search");
        if (search != null) {
            search.focus();
        }
    }

    /** 模板弹窗：复用五段结构，但“候选全集”是已保存模板，点击即整套应用。 */
    private void renderFilterTemplateDialog(Element body, String typed, double scroll) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"fe-filter-dialog-search-wrap\">");
        sb.append("<input class=\"form-input-2 fe-filter-input\" id=\"fe-filter-dialog-search\" type=\"text\" placeholder=\"")
          .append(escape(t("informationera.fe.filter_template_search_placeholder"))).append("\">");
        sb.append("<div class=\"fe-filter-suggest menu fe-filter-dialog-suggest\" id=\"fe-filter-dialog-suggest\" style=\"display:none;\"></div>");
        sb.append("</div>");

        sb.append("<div class=\"fe-filter-dialog-section\">");
        sb.append("<div class=\"fe-filter-dialog-head\">")
          .append(escape(t("informationera.fe.filter_template_selected"))).append("</div>");
        sb.append("<div class=\"fe-filter-chips\">");
        appendFilterTemplateChipContent(sb);
        sb.append("</div></div>");

        sb.append(filterTemplateHistoryRow(t("informationera.fe.filter_frequent"),
                existingTemplateHistory(true, 8)));
        sb.append(filterTemplateHistoryRow(t("informationera.fe.filter_recent"),
                existingTemplateHistory(false, 8)));

        List<String> names = ExplorerPreferences.filterTemplateNames();
        sb.append("<div class=\"fe-filter-dialog-section fe-filter-dialog-candidates\">");
        sb.append("<div class=\"fe-filter-dialog-head\">")
          .append(escape(t("informationera.fe.filter_template_candidates")))
          .append("<span class=\"fe-filter-count\">").append(names.size()).append("</span></div>");
        sb.append("<div class=\"fe-filter-value-list\">");
        if (names.isEmpty()) {
            sb.append("<span class=\"fe-filter-none\">")
              .append(escape(t("informationera.fe.filter_template_no_candidates"))).append("</span>");
        } else {
            for (String name : names) {
                boolean applied = appliedTemplate != null && name.equalsIgnoreCase(appliedTemplate);
                sb.append("<button class=\"fe-filter-value fe-filter-chip tag tag-outlined\" type=\"button\" data-filter-template-value=\"")
                  .append(escape(name)).append("\" title=\"").append(escape(name)).append("\">")
                  .append(escape(name))
                  .append(applied ? "<span class=\"fe-filter-check\">✓</span>" : "")
                  .append("</button>");
            }
        }
        sb.append("</div></div>");
        body.setInnerHTML(sb.toString());
        body.setScrollTop(scroll);

        Element search = host.document().getElementById("fe-filter-dialog-search");
        if (search != null) {
            search.setValue(typed);
            search.addEventListener("input", e -> renderFilterTemplateDialogSuggestions(search.getValue()));
            search.addEventListener("keyup", e -> {
                if (e instanceof KeyEvent ke && "Escape".equals(ke.key)) {
                    return;
                }
                renderFilterTemplateDialogSuggestions(search.getValue());
            });
            search.addEventListener("keydown", e -> {
                e.stopPropagation();
                if (!(e instanceof KeyEvent ke)) {
                    return;
                }
                if ("Enter".equals(ke.key)) {
                    ExplorerFilterTemplate template = resolveFilterTemplate(search.getValue());
                    if (template != null) {
                        search.setValue("");
                        applyTemplate(template);
                    } else {
                        host.setStatusMessage(t("informationera.fe.filter_template_missing"));
                    }
                } else if ("Escape".equals(ke.key)) {
                    Element suggest = host.document().getElementById("fe-filter-dialog-suggest");
                    boolean showing = suggest != null && suggest.querySelector(".fe-filter-suggestion") != null;
                    if (showing) {
                        renderFilterTemplateDialogSuggestions("");
                    } else {
                        closeFilterDialog();
                    }
                }
            });
            if (!typed.isEmpty() && filterDialogOpen) {
                renderFilterTemplateDialogSuggestions(typed);
            }
            if (filterDialogOpen) {
                search.focus();
            }
        }
        for (Element chip : body.querySelectorAll(".fe-filter-template-chip")) {
            chip.addEventListener("click", e -> {
                e.stopPropagation();
                clearAppliedTemplate();
                renderFilterDialog();
            });
        }
        for (Element button : body.querySelectorAll(".fe-filter-history-value[data-filter-template-history]")) {
            button.addEventListener("click", e -> {
                e.stopPropagation();
                String name = button.getAttribute("data-filter-template-history");
                if (name != null) {
                    applyTemplateByName(name);
                }
            });
        }
        for (Element button : body.querySelectorAll(".fe-filter-value[data-filter-template-value]")) {
            button.addEventListener("click", e -> {
                e.stopPropagation();
                String name = button.getAttribute("data-filter-template-value");
                if (name != null) {
                    applyTemplateByName(name);
                }
            });
        }
    }

    private void renderFilterTemplateDialogSuggestions(String rawQuery) {
        Element box = host.document() == null ? null : host.document().getElementById("fe-filter-dialog-suggest");
        if (box == null) {
            return;
        }
        List<String> names = filterTemplateSuggestions(rawQuery, 10);
        if (names.isEmpty()) {
            box.setInnerHTML("");
            box.setInlineStyleProperty("display", "none");
            return;
        }
        box.setInlineStyleProperty("display", "flex");
        StringBuilder sb = new StringBuilder();
        for (String name : names) {
            sb.append("<button class=\"fe-filter-suggestion menu-item\" type=\"button\" data-template-suggest=\"")
              .append(escape(name)).append("\" title=\"").append(escape(name)).append("\">")
              .append(escape(name)).append("</button>");
        }
        box.setInnerHTML(sb.toString());
        for (Element button : box.querySelectorAll(".fe-filter-suggestion")) {
            button.addEventListener("mousedown", e -> e.preventDefault());
            button.addEventListener("click", e -> {
                e.stopPropagation();
                String name = button.getAttribute("data-template-suggest");
                if (name != null) {
                    Element search = host.document().getElementById("fe-filter-dialog-search");
                    if (search != null) {
                        search.setValue("");
                    }
                    applyTemplateByName(name);
                }
            });
        }
    }

    private void renderFilterDialog() {
        if (host.document() == null) {
            return;
        }
        Element body = host.document().getElementById("fe-filter-dialog-body");
        if (body == null || !filterDialogOpen) {
            return;
        }
        Element dialogTitle = host.document().getElementById("fe-filter-dialog-title");
        if (dialogTitle != null) {
            dialogTitle.setTextContent(filterDialogTemplates
                    ? t("informationera.fe.filter_template_dialog_title")
                    : t("informationera.fe.filter_dialog_title", t(filterDialogKind.labelKey())));
        }
        ExplorerFilterSelection.Kind kind = filterDialogKind;
        String typed = "";
        Element oldSearch = host.document().getElementById("fe-filter-dialog-search");
        if (oldSearch != null) {
            typed = oldSearch.getValue();
        }
        double scroll = body.getScrollTop();
        if (filterDialogTemplates) {
            renderFilterTemplateDialog(body, typed, scroll);
            return;
        }
        StringBuilder sb = new StringBuilder();

        sb.append("<div class=\"fe-filter-dialog-search-wrap\">");
        sb.append("<input class=\"form-input-2 fe-filter-input\" id=\"fe-filter-dialog-search\" type=\"text\" placeholder=\"")
          .append(escape(t("informationera.fe.filter_search_placeholder", t(kind.labelKey())))).append("\">");
        sb.append("<div class=\"fe-filter-suggest menu fe-filter-dialog-suggest\" id=\"fe-filter-dialog-suggest\" style=\"display:none;\"></div>");
        sb.append("</div>");

        sb.append("<div class=\"fe-filter-dialog-section\">");
        sb.append("<div class=\"fe-filter-dialog-head\">").append(escape(t("informationera.fe.filter_selected")))
          .append("</div>");
        Set<String> selected = selection.values(kind);
        sb.append("<div class=\"fe-filter-chips\">");
        if (selected.isEmpty()) {
            sb.append("<span class=\"fe-filter-none\">").append(escape(t("informationera.fe.filter_none")))
              .append("</span>");
        } else {
            for (String value : selected) {
                sb.append(filterChipHtml(kind, value, true));
            }
        }
        sb.append("</div></div>");

        sb.append(filterHistoryRow(t("informationera.fe.filter_frequent"),
                ExplorerPreferences.frequentFilterValues(kind.key(), 8)));
        sb.append(filterHistoryRow(t("informationera.fe.filter_recent"),
                ExplorerPreferences.recentFilterValues(kind.key(), 8)));

        List<String> candidates = filterCandidates(kind);
        sb.append("<div class=\"fe-filter-dialog-section fe-filter-dialog-candidates\">");
        sb.append("<div class=\"fe-filter-dialog-head\">").append(escape(t("informationera.fe.filter_candidates")))
          .append("<span class=\"fe-filter-count\">").append(candidates.size()).append("</span></div>");
        sb.append("<div class=\"fe-filter-value-list\">");
        if (candidates.isEmpty()) {
            sb.append("<span class=\"fe-filter-none\">").append(escape(t("informationera.fe.filter_no_candidates")))
              .append("</span>");
        } else {
            for (String value : candidates) {
                sb.append("<button class=\"fe-filter-value fe-filter-chip tag tag-outlined\" type=\"button\" data-filter-value=\"")
                  .append(escape(value)).append("\" title=\"").append(escape(value)).append("\">")
                  .append(escape(ExplorerFilterCatalog.label(kind, value)))
                  .append(selected.contains(value) ? "<span class=\"fe-filter-check\">✓</span>" : "")
                  .append("</button>");
            }
        }
        sb.append("</div></div>");
        body.setInnerHTML(sb.toString());
        body.setScrollTop(scroll);

        Element search = host.document().getElementById("fe-filter-dialog-search");
        if (search != null) {
            search.setValue(typed);
            search.addEventListener("input", e -> renderFilterDialogSuggestions(search.getValue()));
            search.addEventListener("keyup", e -> {
                if (e instanceof KeyEvent ke && "Escape".equals(ke.key)) {
                    return;
                }
                renderFilterDialogSuggestions(search.getValue());
            });
            search.addEventListener("keydown", e -> {
                e.stopPropagation();
                if (!(e instanceof KeyEvent ke)) {
                    return;
                }
                if ("Enter".equals(ke.key)) {
                    List<String> values = resolveFilterValues(kind, search.getValue());
                    if (!values.isEmpty()) {
                        // 先清空再重绘，添加后可以继续输入下一个条件。
                        search.setValue("");
                        addFilterValues(kind, values);
                    }
                } else if ("Escape".equals(ke.key)) {
                    Element suggest = host.document().getElementById("fe-filter-dialog-suggest");
                    boolean showing = suggest != null && suggest.querySelector(".fe-filter-suggestion") != null;
                    if (showing) {
                        renderFilterDialogSuggestions("");
                    } else {
                        closeFilterDialog();
                    }
                }
            });
            if (!typed.isEmpty() && filterDialogOpen) {
                renderFilterDialogSuggestions(typed);
            }
            if (filterDialogOpen) {
                // 添加/移除条件会整体重绘弹窗，焦点必须回到搜索框，才能连续输入多个条件。
                search.focus();
            }
        }
        for (Element chip : body.querySelectorAll(".fe-filter-chip")) {
            chip.addEventListener("click", e -> {
                e.stopPropagation();
                String value = chip.getAttribute("data-chip-value");
                if (value != null) {
                    removeFilterValue(kind, value);
                }
            });
        }
        for (Element valueButton : body.querySelectorAll(".fe-filter-value")) {
            valueButton.addEventListener("click", e -> {
                e.stopPropagation();
                String value = valueButton.getAttribute("data-filter-value");
                if (value != null) {
                    addFilterValue(kind, value);
                }
            });
        }
        for (Element historyButton : body.querySelectorAll(".fe-filter-history-value")) {
            historyButton.addEventListener("click", e -> {
                e.stopPropagation();
                String value = historyButton.getAttribute("data-filter-history-value");
                if (value != null) {
                    addFilterValue(kind, value);
                }
            });
        }
    }

    private String filterHistoryRow(String title, List<String> values) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"fe-filter-dialog-section\">");
        sb.append("<div class=\"fe-filter-dialog-head\">").append(escape(title)).append("</div>");
        sb.append("<div class=\"fe-filter-history-row\">");
        if (values.isEmpty()) {
            sb.append("<span class=\"fe-filter-none\">").append(escape(t("informationera.fe.filter_none")))
              .append("</span>");
        } else {
            ExplorerFilterSelection.Kind kind = filterDialogKind;
            for (String value : values) {
                String label = ExplorerFilterCatalog.label(kind, value);
                sb.append("<button class=\"fe-filter-history-value fe-filter-chip tag tag-outlined\" type=\"button\" data-filter-history-value=\"")
                  .append(escape(value)).append("\" title=\"").append(escape(value)).append("\">")
                  .append(escape(label)).append("</button>");
            }
        }
        sb.append("</div></div>");
        return sb.toString();
    }

    private void renderFilterDialogSuggestions(String rawQuery) {
        Element box = host.document() == null ? null : host.document().getElementById("fe-filter-dialog-suggest");
        if (box == null) {
            return;
        }
        List<String> suggestions = filterSuggestions(filterDialogKind, rawQuery, 10);
        if (suggestions.isEmpty()) {
            box.setInnerHTML("");
            box.setInlineStyleProperty("display", "none");
            return;
        }
        box.setInlineStyleProperty("display", "flex");
        StringBuilder sb = new StringBuilder();
        for (String value : suggestions) {
            sb.append("<button class=\"fe-filter-suggestion menu-item\" type=\"button\" data-suggest-value=\"")
              .append(escape(value)).append("\" title=\"").append(escape(value)).append("\">")
              .append(escape(ExplorerFilterCatalog.label(filterDialogKind, value))).append("</button>");
        }
        box.setInnerHTML(sb.toString());
        for (Element button : box.querySelectorAll(".fe-filter-suggestion")) {
            button.addEventListener("mousedown", e -> e.preventDefault());
            button.addEventListener("click", e -> {
                e.stopPropagation();
                String value = button.getAttribute("data-suggest-value");
                if (value != null) {
                    Element search = host.document().getElementById("fe-filter-dialog-search");
                    if (search != null) {
                        search.setValue("");
                    }
                    addFilterValue(filterDialogKind, value);
                }
            });
        }
    }

    void closeFilterDialog() {
        filterDialogOpen = false;
        filterDialogTemplates = false;
        if (host.document() == null) {
            return;
        }
        Element dialog = host.document().getElementById("fe-filter-dialog");
        Element overlay = host.document().getElementById("fe-filter-dialog-overlay");
        if (dialog != null) {
            dialog.setInlineStyleProperty("display", "none");
        }
        if (overlay != null) {
            overlay.setInlineStyleProperty("display", "none");
        }
        Element search = host.document().getElementById("fe-filter-dialog-search");
        if (search != null) {
            search.setValue("");
        }
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("'", "&#39;")
                .replace("<", "&lt;").replace(">", "&gt;");
    }
}
