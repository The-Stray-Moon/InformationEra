package cc.sighs.informationera.client;

import cc.sighs.informationera.net.ShareCodec;
import cc.sighs.informationera.server.share.SharedDiskService;
import cc.sighs.informationera.share.ShareAccess;
import cc.sighs.informationera.share.ShareRule;
import cc.sighs.informationera.share.ShareSubject;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 共享窗口：左侧按所有者/磁盘分组的「共享给我」，右侧当前文件夹的规则表。
 *
 * <p>规则先在本地草稿中编辑；应用/确定时整份提交，服务端用 revision 做乐观并发校验。
 * 继承规则只读展示；有效访问预览在本地按继承 + 草稿求值，与提交后的服务端语义一致。
 * 公开写入/管理（空主体 = 所有玩家）在保存前必须二次确认。
 */
public final class ShareWindowController {

    private static final String TEMPLATE = "screens/share.html";
    private static final double WIDTH = 900;
    private static final double HEIGHT = 620;
    private static final double MARGIN = 16;

    private static final class Draft {
        List<ShareSubject> subjects;
        ShareAccess access;

        Draft(ShareRule rule) {
            this.subjects = new ArrayList<>(rule.subjects());
            this.access = rule.access();
        }

        ShareRule toRule() {
            return new ShareRule(subjects, access);
        }

        boolean isPublic() {
            return subjects.isEmpty() || subjects.stream().anyMatch(ShareSubject::isAll);
        }
    }

    private static Document document;
    private static Element window;
    private static Element content;
    private static Element status;
    private static ShareCodec.State state;
    private static List<Draft> draft = new ArrayList<>();
    private static String targetEntry = "";
    private static String targetFolder = "";
    private static int revision;
    private static boolean dirty;
    private static boolean saving;
    private static boolean conflict;
    private static String statusText = "";
    private static String statusKind = "";
    private static String previewKey = "*";
    private static String pickerQuery = "";
    private static int pickerIndex = -1;
    private static final Set<String> pickerSelection = new LinkedHashSet<>();
    private static Runnable confirmAction;
    private static boolean confirmOpen;
    private static double x;
    private static double y;
    private static double width = WIDTH;
    private static double height = HEIGHT;
    private static boolean dragging;
    private static double dragX;
    private static double dragY;
    private static int languageVersion = -1;
    private static double startX;
    private static double startY;

    private ShareWindowController() {
    }

    // ------------------------------------------------------------ 生命周期

    public static void open() {
        if (document != null) {
            return;
        }
        document = ApricityUI.createDocument(TEMPLATE);
        if (document == null) {
            return;
        }
        document.setReloadPersistent(true);
        ExplorerTheme.apply(document);
        window = document.getElementById("sh-window");
        content = document.getElementById("sh-content");
        status = document.getElementById("sh-status");
        initGeometry();
        bindStatic();
        languageVersion = ExplorerKeywordIndex.languageVersion();
        localizeStatic();
        render();
    }

    public static void close() {
        if (document == null) {
            return;
        }
        document.remove();
        document = null;
        window = null;
        content = null;
        status = null;
        state = null;
        draft = new ArrayList<>();
        dirty = false;
        saving = false;
        conflict = false;
        targetEntry = "";
        targetFolder = "";
        confirmOpen = false;
        confirmAction = null;
        pickerIndex = -1;
        pickerSelection.clear();
        ShareClient.cancelPendingClose();
    }

    public static boolean isOpen() {
        return document != null;
    }

    static void applyTheme() {
        if (document != null) {
            ExplorerTheme.apply(document);
        }
    }

    static void tick() {
        if (document == null) {
            return;
        }
        int version = ExplorerKeywordIndex.languageVersion();
        if (version != languageVersion) {
            languageVersion = version;
            localizeStatic();
            render();
        }
        applyGeometry();
    }

    /** 如果当前有未保存草稿，先让用户确认，再执行切换/打开。 */
    static void guardedOpen(Runnable action) {
        if (dirty && state != null && state.editable) {
            askConfirm(t("informationera.share.discard_title"),
                    t("informationera.share.discard_message"), action);
            return;
        }
        action.run();
    }

    static void onState(ShareCodec.State incoming, int serverRevision) {
        if (document == null || incoming == null) {
            return;
        }
        String identity = incoming.entryId + "|" + incoming.folderId;
        String current = targetEntry + "|" + targetFolder;
        boolean sameTarget = !incoming.entryId.isEmpty() && identity.equals(current);
        state = incoming;
        revision = incoming.revision;
        if (incoming.entryId.isEmpty()) {
            draft = new ArrayList<>();
            targetEntry = "";
            targetFolder = "";
            dirty = false;
            saving = false;
            conflict = false;
            setStatus("", "");
            render();
            return;
        }
        if (saving && sameTarget) {
            draft = fromRules(incoming.rules);
            dirty = false;
            saving = false;
            conflict = false;
            setStatus(t("informationera.share.saved"), "is-ok");
        } else if (!sameTarget) {
            targetEntry = incoming.entryId;
            targetFolder = incoming.folderId;
            draft = fromRules(incoming.rules);
            dirty = false;
            saving = false;
            conflict = false;
            setStatus("", "");
        } else if (!dirty) {
            draft = fromRules(incoming.rules);
            saving = false;
            conflict = false;
            if ("is-error".equals(statusKind)) {
                setStatus("", "");
            }
        } else {
            saving = false;
        }
        render();
    }

    static void onError(String messageKey, String messageArg, int serverRevision) {
        if (document == null) {
            return;
        }
        saving = false;
        if ("informationera.msg.share_conflict".equals(messageKey)) {
            conflict = true;
            revision = serverRevision;
            if (state != null) {
                state.revision = serverRevision;
            }
            setStatus(t("informationera.share.conflict"), "is-error");
        } else {
            String message = messageArg == null || messageArg.isBlank()
                    ? t(messageKey) : t(messageKey, messageArg);
            setStatus(message, "is-error");
        }
        render();
    }

    private static List<Draft> fromRules(List<ShareRule> rules) {
        List<Draft> result = new ArrayList<>();
        if (rules != null) {
            for (ShareRule rule : rules) {
                if (result.size() >= 64) {
                    break;
                }
                result.add(new Draft(rule));
            }
        }
        return result;
    }

    // ------------------------------------------------------------ 静态绑定

    private static void initGeometry() {
        var viewport = document.getViewportSize();
        width = Math.max(640, Math.min(WIDTH, viewport.width() - MARGIN * 2));
        height = Math.max(420, Math.min(HEIGHT, viewport.height() - MARGIN * 2));
        x = Math.max(MARGIN, (viewport.width() - width) / 2);
        y = Math.max(MARGIN, (viewport.height() - height) / 2);
        applyGeometry();
        if (window != null) {
            window.setInlineStyleProperty("display", "flex");
        }
    }

    private static void applyGeometry() {
        if (window == null || document == null) {
            return;
        }
        var viewport = document.getViewportSize();
        width = Math.min(width, Math.max(320, viewport.width() - 8));
        height = Math.min(height, Math.max(240, viewport.height() - 8));
        x = Math.max(0, Math.min(x, viewport.width() - width));
        y = Math.max(0, Math.min(y, viewport.height() - height));
        window.setInlineStyleProperty("left", FileExplorerController.px(x));
        window.setInlineStyleProperty("top", FileExplorerController.px(y));
        window.setInlineStyleProperty("width", FileExplorerController.px(width));
        window.setInlineStyleProperty("height", FileExplorerController.px(height));
    }

    private static void localizeStatic() {
        setText("sh-title", t("informationera.share.title"));
        setText("sh-stop", t("informationera.share.stop"));
        setText("sh-apply", t("informationera.share.apply"));
        setText("sh-cancel", t("informationera.share.cancel"));
        setText("sh-ok", t("informationera.share.ok"));
        setText("sh-subject-title", t("informationera.share.select_subjects"));
        setText("sh-subject-players-label", t("informationera.share.players"));
        setText("sh-subject-teams-label", t("informationera.share.teams"));
        setText("sh-subject-all", t("informationera.share.all_players"));
        setText("sh-subject-cancel", t("informationera.share.cancel"));
        setText("sh-subject-ok", t("informationera.share.ok"));
        setText("sh-confirm-cancel", t("informationera.share.cancel"));
        setText("sh-confirm-ok", t("informationera.share.ok"));
        Element search = document.getElementById("sh-subject-search");
        if (search != null) {
            search.setAttribute("placeholder", t("informationera.share.search"));
        }
        Element close = document.getElementById("sh-close");
        if (close != null) {
            close.setAttribute("aria-label", t("informationera.fe.close"));
            close.setAttribute("title", t("informationera.fe.close"));
        }
        setTitle("sh-stop", t("informationera.share.stop_tooltip"));
    }

    private static void bindStatic() {
        Element titlebar = document.getElementById("sh-titlebar");
        if (titlebar != null) {
            titlebar.addEventListener("mousedown", e -> {
                if (e instanceof MouseEvent me && me.button == 0) {
                    Element target = me.target instanceof Element element ? element : null;
                    if (target != null && target.closest(".fe-window-btn") != null) {
                        return;
                    }
                    dragging = true;
                    startX = me.clientX;
                    startY = me.clientY;
                    dragX = x;
                    dragY = y;
                }
            });
        }
        document.addEventListener("mousemove", e -> {
            if (!(e instanceof MouseEvent me) || !dragging) {
                return;
            }
            x = dragX + me.clientX - startX;
            y = dragY + me.clientY - startY;
            applyGeometry();
        });
        document.addEventListener("mouseup", e -> {
            if (e instanceof MouseEvent) {
                dragging = false;
            }
        });
        bindClick("sh-close", ShareWindowController::requestClose);
        bindClick("sh-cancel", ShareWindowController::requestClose);
        bindClick("sh-stop", ShareWindowController::stopSharing);
        bindClick("sh-apply", () -> submit(false));
        bindClick("sh-ok", () -> submit(true));
        bindClick("sh-subject-cancel", ShareWindowController::closeSubjectPicker);
        bindClick("sh-subject-ok", ShareWindowController::confirmSubjectPicker);
        bindClick("sh-subject-all", () -> {
            pickerSelection.clear();
            renderSubjectDialog();
        });
        bindClick("sh-confirm-cancel", ShareWindowController::closeConfirm);
        bindClick("sh-confirm-ok", ShareWindowController::runConfirm);
        Element overlay = document.getElementById("sh-subject-overlay");
        if (overlay != null) {
            overlay.addEventListener("click", e -> closeSubjectPicker());
        }
        Element confirmOverlay = document.getElementById("sh-confirm-overlay");
        if (confirmOverlay != null) {
            confirmOverlay.addEventListener("click", e -> closeConfirm());
        }
        Element search = document.getElementById("sh-subject-search");
        if (search != null) {
            search.addEventListener("input", e -> {
                pickerQuery = search.getValue() == null ? "" : search.getValue();
                renderSubjectDialog();
            });
            search.addEventListener("keydown", e -> e.stopPropagation());
        }
        if (content != null) {
            content.addEventListener("click", ShareWindowController::onContentClick);
            content.addEventListener("change", ShareWindowController::onContentChange);
        }
        document.addEventListener("keydown", e -> {
            if (!(e instanceof KeyEvent ke) || !"Escape".equalsIgnoreCase(ke.key)) {
                return;
            }
            if (confirmOpen) {
                closeConfirm();
            } else if (pickerIndex >= 0) {
                closeSubjectPicker();
            } else {
                requestClose();
            }
        });
    }

    private static void bindClick(String id, Runnable action) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.addEventListener("click", e -> {
                e.stopPropagation();
                action.run();
            });
        }
    }

    // ------------------------------------------------------------ 渲染

    private static void render() {
        if (content == null) {
            return;
        }
        if (window != null) {
            window.setInlineStyleProperty("display", "flex");
        }
        setText("sh-title", t("informationera.share.title"));
        setText("sh-subtitle", state == null || state.entryId.isEmpty()
                ? t("informationera.share.subtitle")
                : (state.diskName + (state.ownerName.isBlank() ? "" : " · " + state.ownerName)));
        renderFooter();
        content.setInnerHTML(leftHtml() + rightHtml());
        bindContent();
    }

    private static void renderFooter() {
        boolean editable = state != null && state.editable && state.available && !saving;
        setDisabled("sh-stop", !editable);
        setDisabled("sh-apply", !editable);
        setDisabled("sh-ok", !editable);
        setDisabled("sh-cancel", false);
        Element statusElement = status;
        if (statusElement != null) {
            statusElement.setTextContent(statusText);
            statusElement.getClassList().remove("is-error", "is-ok");
            if (!statusKind.isEmpty()) {
                statusElement.getClassList().add(statusKind);
            }
        }
    }

    private static String leftHtml() {
        StringBuilder sb = new StringBuilder("<div class=\"sh-left\">");
        sb.append("<div class=\"sh-section-title\">")
          .append(escape(t("informationera.share.shared_with_me"))).append("</div>");
        List<ShareCodec.EntryView> shared = state == null ? List.of() : state.shared;
        if (shared.isEmpty()) {
            sb.append("<div class=\"sh-empty\">")
              .append(escape(t("informationera.share.empty_shared"))).append("</div>");
        } else {
            Map<String, List<ShareCodec.EntryView>> byOwner = new LinkedHashMap<>();
            for (ShareCodec.EntryView entry : shared) {
                byOwner.computeIfAbsent(entry.ownerName().isBlank()
                        ? t("informationera.share.unknown_owner") : entry.ownerName(),
                        key -> new ArrayList<>()).add(entry);
            }
            for (Map.Entry<String, List<ShareCodec.EntryView>> group : byOwner.entrySet()) {
                sb.append("<div class=\"sh-group\"><div class=\"sh-group-head\"><span>")
                  .append(escape(group.getKey())).append("</span><span>")
                  .append(group.getValue().size()).append("</span></div>");
                for (ShareCodec.EntryView entry : group.getValue()) {
                    sb.append("<div class=\"sh-share-item")
                      .append(entry.available() ? "" : " sh-offline")
                      .append("\" data-open-drive=\"").append(escape(entry.driveId()))
                      .append("\" title=\"").append(escape(entry.driveId())).append("\">")
                      .append("<span class=\"sh-share-name\">").append(escape(entry.diskName()))
                      .append("</span><span class=\"sh-access\">")
                      .append(escape(accessLabel(entry.access()))).append("</span></div>");
                }
                sb.append("</div>");
            }
        }
        sb.append("</div>");
        return sb.toString();
    }

    private static String rightHtml() {
        StringBuilder sb = new StringBuilder("<div class=\"sh-right\">");
        if (state == null || state.entryId.isEmpty()) {
            sb.append("<div class=\"sh-empty\">")
              .append(escape(t("informationera.share.no_target"))).append("<br>")
              .append(escape(t("informationera.share.no_target_hint"))).append("</div></div>");
            return sb.toString();
        }
        sb.append("<div class=\"sh-editor-head\"><span class=\"sh-editor-title\">")
          .append(escape(state.diskName)).append("</span><span class=\"sh-badge")
          .append(state.owner ? " owner" : "").append("\">")
          .append(escape(state.owner ? t("informationera.share.owner")
                  : t("informationera.share.manager"))).append("</span>")
          .append("<span class=\"sh-badge\">")
          .append(escape(accessLabel(state.access))).append("</span></div>");
        sb.append("<div class=\"sh-path\">")
          .append(escape(pathText())).append("</div>");
        if (!state.available) {
            sb.append("<div class=\"sh-note\">")
              .append(escape(t("informationera.share.unavailable_hint"))).append("</div>");
        } else if (!state.editable) {
            sb.append("<div class=\"sh-note\">")
              .append(escape(t("informationera.share.read_only"))).append("</div>");
        }
        if (!state.inherited.isEmpty()) {
            sb.append("<div class=\"sh-inherited-title\">")
              .append(escape(t("informationera.share.inherited"))).append("</div>");
            for (ShareRule rule : state.inherited) {
                sb.append("<div class=\"sh-inherited-row\"><span class=\"sh-chip inherited\">")
                  .append(escape(subjectText(rule))).append("</span><span class=\"sh-access\">")
                  .append(escape(accessLabel(rule.access()))).append("</span></div>");
            }
        }
        sb.append("<div class=\"sh-table-head\"><span class=\"sh-col-subject\">")
          .append(escape(t("informationera.share.subjects"))).append("</span>")
          .append("<span class=\"sh-col-level\">").append(escape(t("informationera.share.level")))
          .append("</span><span class=\"sh-col-actions\"></span></div>");
        for (int i = 0; i < draft.size(); i++) {
            appendRuleRow(sb, i);
        }
        if (draft.isEmpty()) {
            sb.append("<div class=\"sh-empty\" style=\"padding:14px;\">")
              .append(escape(t("informationera.share.no_rules"))).append("</div>");
        }
        if (state.editable) {
            sb.append("<button class=\"button button-normal button-small sh-add\" type=\"button\"")
              .append(" data-add-rule=\"1\">+ ")
              .append(escape(t("informationera.share.add_rule"))).append("</button>");
        }
        appendPreview(sb);
        sb.append("</div>");
        return sb.toString();
    }

    private static void appendRuleRow(StringBuilder sb, int index) {
        Draft rule = draft.get(index);
        sb.append("<div class=\"sh-rule-row\">");
        sb.append("<div class=\"sh-subject-cell\" data-edit-subjects=\"").append(index)
          .append("\" title=\"").append(escape(t("informationera.share.edit_subjects"))).append("\">");
        if (rule.isPublic()) {
            sb.append("<span class=\"sh-chip all\">")
              .append(escape(t("informationera.share.all_players"))).append("</span>");
        } else {
            int limit = Math.min(3, rule.subjects.size());
            for (int i = 0; i < limit; i++) {
                sb.append("<span class=\"sh-chip\">")
                  .append(escape(subjectLabel(rule.subjects.get(i)))).append("</span>");
            }
            if (rule.subjects.size() > limit) {
                sb.append("<span class=\"sh-chip\">+")
                  .append(rule.subjects.size() - limit).append("</span>");
            }
        }
        sb.append("</div><select class=\"form-select-2 sh-level\" data-level=\"")
          .append(index).append("\">");
        for (ShareAccess access : new ShareAccess[]{ShareAccess.NONE, ShareAccess.READ,
                ShareAccess.WRITE, ShareAccess.MANAGE}) {
            sb.append("<option value=\"").append(access.wire()).append("\"")
              .append(access == rule.access ? " selected" : "").append(">")
              .append(escape(accessLabel(access))).append("</option>");
        }
        sb.append("</select><div class=\"sh-actions\">");
        sb.append("<button class=\"sh-mini-btn\" type=\"button\" data-move=\"")
          .append(index).append(":-1\" title=\"").append(escape(t("informationera.share.move_up")))
          .append("\">↑</button>");
        sb.append("<button class=\"sh-mini-btn\" type=\"button\" data-move=\"")
          .append(index).append(":1\" title=\"").append(escape(t("informationera.share.move_down")))
          .append("\">↓</button>");
        sb.append("<button class=\"sh-mini-btn\" type=\"button\" data-remove=\"")
          .append(index).append("\" title=\"").append(escape(t("informationera.share.remove")))
          .append("\">×</button></div></div>");
    }

    private static void appendPreview(StringBuilder sb) {
        sb.append("<div class=\"sh-preview\"><div class=\"sh-preview-head\">")
          .append(escape(t("informationera.share.preview"))).append("<select class=\"form-select-2\"")
          .append(" id=\"sh-preview-subject\" style=\"max-width:220px;\">")
          .append("<option value=\"*\"").append("*".equals(previewKey) ? " selected" : "")
          .append(">").append(escape(t("informationera.share.all_players"))).append("</option>");
        if (state != null) {
            for (SharedDiskService.SubjectOption player : state.players) {
                String key = "p:" + player.value();
                sb.append("<option value=\"").append(escape(key)).append("\"")
                  .append(key.equals(previewKey) ? " selected" : "").append(">")
                  .append(escape(player.displayName())).append("</option>");
            }
            for (SharedDiskService.SubjectOption team : state.teams) {
                String key = "t:" + team.value();
                sb.append("<option value=\"").append(escape(key)).append("\"")
                  .append(key.equals(previewKey) ? " selected" : "").append(">#")
                  .append(escape(team.displayName())).append("</option>");
            }
        }
        sb.append("</select></div><div class=\"sh-preview-result\">")
          .append(escape(t("informationera.share.effective", accessLabel(previewAccess()))))
          .append("</div></div>");
    }

    private static String pathText() {
        if (state == null) {
            return "";
        }
        if (state.folderPath.isEmpty()) {
            return state.diskName;
        }
        return state.diskName + " / " + String.join(" / ", state.folderPath);
    }

    private static ShareAccess previewAccess() {
        if (state == null) {
            return ShareAccess.NONE;
        }
        if (state.owner && "*".equals(previewKey)) {
            return ShareAccess.MANAGE;
        }
        UUID viewer = null;
        Set<String> teams = Set.of();
        if (previewKey.startsWith("p:")) {
            try {
                viewer = UUID.fromString(previewKey.substring(2));
            } catch (IllegalArgumentException ignored) {
                viewer = null;
            }
        } else if (previewKey.startsWith("t:")) {
            teams = Set.of(previewKey.substring(2));
        }
        if (state.ownerId != null && !state.ownerId.isBlank() && state.ownerId.equals(
                viewer == null ? "" : viewer.toString())) {
            return ShareAccess.MANAGE;
        }
        ShareAccess level = ShareAccess.NONE;
        for (ShareRule rule : state.inherited) {
            if (rule.matches(viewer, teams)) {
                level = rule.access();
            }
        }
        for (Draft rule : draft) {
            if (rule.toRule().matches(viewer, teams)) {
                level = rule.access;
            }
        }
        return level;
    }

    // ------------------------------------------------------------ 交互

    private static void bindContent() {
        // 事件委托已绑定在 content 上；这里只更新选择状态。
    }

    private static void onContentClick(Object event) {
        if (!(event instanceof MouseEvent me)) {
            return;
        }
        Element target = me.target instanceof Element element ? element : null;
        if (target == null) {
            return;
        }
        Element open = target.closest("[data-open-drive]");
        if (open != null) {
            String drive = open.getAttribute("data-open-drive");
            if (drive != null && !drive.isBlank()) {
                FileExplorerWindow.openAt(
                        cc.sighs.informationera.disk.DriveKey.key(drive,
                                cc.sighs.informationera.disk.DiskFolder.ROOT_ID));
            }
            return;
        }
        Element edit = target.closest("[data-edit-subjects]");
        if (edit != null && state != null && state.editable) {
            int index = parseInt(edit.getAttribute("data-edit-subjects"), -1);
            openSubjectPicker(index);
            return;
        }
        Element remove = target.closest("[data-remove]");
        if (remove != null && state != null && state.editable) {
            int index = parseInt(remove.getAttribute("data-remove"), -1);
            if (index >= 0 && index < draft.size()) {
                draft.remove(index);
                markDirty();
            }
            return;
        }
        Element move = target.closest("[data-move]");
        if (move != null && state != null && state.editable) {
            String raw = move.getAttribute("data-move");
            if (raw != null) {
                String[] parts = raw.split(":");
                int index = parseInt(parts[0], -1);
                int delta = parts.length > 1 ? parseInt(parts[1], 0) : 0;
                int next = index + delta;
                if (index >= 0 && index < draft.size() && next >= 0 && next < draft.size()) {
                    Draft moved = draft.remove(index);
                    draft.add(next, moved);
                    markDirty();
                }
            }
            return;
        }
        Element add = target.closest("[data-add-rule]");
        if (add != null && state != null && state.editable) {
            if (draft.size() >= 64) {
                setStatus(t("informationera.share.too_many"), "is-error");
                renderFooter();
                return;
            }
            draft.add(new Draft(ShareRule.all(ShareAccess.READ)));
            markDirty();
        }
    }

    private static void onContentChange(Object event) {
        if (!(event instanceof com.sighs.apricityui.event.Event e)
                || !(e.target instanceof Element target)) {
            return;
        }
        if ("sh-preview-subject".equals(target.getAttribute("id"))) {
            previewKey = target.getValue() == null ? "*" : target.getValue();
            render();
            return;
        }
        Element level = target.closest("[data-level]");
        if (level != null && state != null && state.editable) {
            int index = parseInt(level.getAttribute("data-level"), -1);
            if (index >= 0 && index < draft.size()) {
                draft.get(index).access = ShareAccess.parse(target.getValue());
                markDirty();
            }
        }
    }

    private static void markDirty() {
        dirty = true;
        conflict = false;
        setStatus(t("informationera.share.unsaved"), "");
        render();
    }

    private static void submit(boolean closeAfter) {
        if (state == null || !state.editable || saving) {
            return;
        }
        if (conflict) {
            setStatus(t("informationera.share.conflict"), "is-error");
            renderFooter();
            return;
        }
        boolean publicPower = draft.stream().anyMatch(rule -> rule.isPublic()
                && (rule.access == ShareAccess.WRITE || rule.access == ShareAccess.MANAGE));
        if (publicPower) {
            askConfirm(t("informationera.share.public_title"),
                    t("informationera.share.public_message"),
                    () -> sendSave(closeAfter));
            return;
        }
        sendSave(closeAfter);
    }

    private static void sendSave(boolean closeAfter) {
        saving = true;
        setStatus(t("informationera.share.saving"), "");
        renderFooter();
        List<ShareRule> rules = new ArrayList<>();
        for (Draft rule : draft) {
            rules.add(rule.toRule());
        }
        if (closeAfter) {
            // 服务端成功回包后由 ShareClient 关闭窗口。
            ShareClient.save(rules, true);
        } else {
            ShareClient.save(rules, false);
        }
    }

    private static void stopSharing() {
        if (state == null || !state.editable) {
            return;
        }
        askConfirm(t("informationera.share.stop_title"), t("informationera.share.stop_message"),
                () -> {
                    saving = true;
                    setStatus(t("informationera.share.saving"), "");
                    renderFooter();
                    ShareClient.clear();
                });
    }

    private static void requestClose() {
        if (dirty && state != null && state.editable) {
            askConfirm(t("informationera.share.discard_title"),
                    t("informationera.share.discard_message"), ShareWindowController::close);
            return;
        }
        close();
    }

    // ------------------------------------------------------------ 对象选择器

    private static void openSubjectPicker(int index) {
        if (index < 0 || index >= draft.size()) {
            return;
        }
        pickerIndex = index;
        pickerSelection.clear();
        pickerSelection.addAll(draft.get(index).subjects.stream()
                .map(ShareSubject::wire).toList());
        pickerQuery = "";
        Element search = document.getElementById("sh-subject-search");
        if (search != null) {
            search.setValue("");
        }
        setDialogVisible("sh-subject", true);
        renderSubjectDialog();
    }

    private static void closeSubjectPicker() {
        pickerIndex = -1;
        pickerSelection.clear();
        setDialogVisible("sh-subject", false);
    }

    private static void confirmSubjectPicker() {
        if (pickerIndex >= 0 && pickerIndex < draft.size()) {
            List<ShareSubject> subjects = new ArrayList<>();
            for (String raw : pickerSelection) {
                ShareSubject subject = ShareSubject.parse(raw);
                if (subject != null && !subject.isAll()) {
                    subjects.add(subject);
                }
            }
            draft.get(pickerIndex).subjects = subjects;
            markDirty();
        }
        closeSubjectPicker();
    }

    private static void renderSubjectDialog() {
        Element players = document.getElementById("sh-subject-players");
        Element teams = document.getElementById("sh-subject-teams");
        if (players == null || teams == null || state == null) {
            return;
        }
        players.setInnerHTML(optionHtml(state.players, "p:"));
        teams.setInnerHTML(optionHtml(state.teams, "t:"));
        for (Element option : document.querySelectorAll("#sh-subject-dialog .sh-option")) {
            option.addEventListener("click", e -> {
                e.stopPropagation();
                String raw = option.getAttribute("data-subject");
                if (raw == null) {
                    return;
                }
                if (!pickerSelection.remove(raw)) {
                    pickerSelection.add(raw);
                }
                renderSubjectDialog();
            });
        }
    }

    private static String optionHtml(List<SharedDiskService.SubjectOption> options, String prefix) {
        StringBuilder sb = new StringBuilder();
        String query = pickerQuery == null ? "" : pickerQuery.trim().toLowerCase(Locale.ROOT);
        int shown = 0;
        for (SharedDiskService.SubjectOption option : options) {
            if (option == null || shown >= 128) {
                break;
            }
            String raw = prefix + option.value();
            if (!query.isEmpty() && !option.displayName().toLowerCase(Locale.ROOT).contains(query)
                    && !option.value().toLowerCase(Locale.ROOT).contains(query)) {
                continue;
            }
            shown++;
            sb.append("<span class=\"sh-option")
              .append(pickerSelection.contains(raw) ? " selected" : "")
              .append("\" data-subject=\"").append(escape(raw)).append("\" title=\"")
              .append(escape(option.value())).append("\">")
              .append(escape(option.displayName()));
            if (!option.online() && SharedDiskService.SubjectOption.PLAYER.equals(option.kind())) {
                sb.append(" <small>")
                  .append(escape(t("informationera.share.offline_short"))).append("</small>");
            }
            sb.append("</span>");
        }
        if (shown == 0) {
            return "<span class=\"sh-empty\" style=\"padding:6px;\">"
                    + escape(t("informationera.share.no_subject_match")) + "</span>";
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ 确认框

    private static void askConfirm(String title, String message, Runnable action) {
        confirmAction = action;
        confirmOpen = true;
        setText("sh-confirm-title", title);
        setText("sh-confirm-message", message);
        setDialogVisible("sh-confirm", true);
    }

    private static void closeConfirm() {
        confirmOpen = false;
        confirmAction = null;
        setDialogVisible("sh-confirm", false);
    }

    private static void runConfirm() {
        Runnable action = confirmAction;
        closeConfirm();
        if (action != null) {
            action.run();
        }
    }

    private static void setDialogVisible(String prefix, boolean visible) {
        Element overlay = document.getElementById(prefix + "-overlay");
        Element dialog = document.getElementById(prefix + "-dialog");
        if (overlay != null) {
            overlay.setInlineStyleProperty("display", visible ? "block" : "none");
        }
        if (dialog != null) {
            dialog.setInlineStyleProperty("display", visible ? "flex" : "none");
        }
    }

    // ------------------------------------------------------------ 工具

    private static String subjectText(ShareRule rule) {
        if (rule.appliesToAll()) {
            return t("informationera.share.all_players");
        }
        List<String> labels = new ArrayList<>();
        for (ShareSubject subject : rule.subjects()) {
            labels.add(subjectLabel(subject));
        }
        return String.join(", ", labels);
    }

    private static String subjectLabel(ShareSubject subject) {
        if (subject == null) {
            return "";
        }
        if (subject.isAll()) {
            return t("informationera.share.all_players");
        }
        if (subject.kind() == ShareSubject.Kind.TEAM) {
            return "#" + subject.teamName();
        }
        String id = subject.playerId() == null ? "" : subject.playerId().toString();
        if (state != null) {
            for (SharedDiskService.SubjectOption option : state.players) {
                if (option.value().equals(id)) {
                    return option.displayName();
                }
            }
        }
        return id.length() > 8 ? id.substring(0, 8) : id;
    }

    static String accessLabel(ShareAccess access) {
        return t("informationera.share.access." + (access == null ? "none" : access.wire()));
    }

    private static void setText(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setTextContent(text == null ? "" : text);
        }
    }

    private static void setTitle(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setAttribute("title", text == null ? "" : text);
        }
    }

    private static void setDisabled(String id, boolean disabled) {
        Element element = document == null ? null : document.getElementById(id);
        if (element != null) {
            element.setAttribute("aria-disabled", disabled ? "true" : "false");
            if (disabled) {
                element.getClassList().add("disabled");
            } else {
                element.getClassList().remove("disabled");
            }
        }
    }

    private static void setStatus(String text, String kind) {
        statusText = text == null ? "" : text;
        statusKind = kind == null ? "" : kind;
        if (status != null) {
            status.setTextContent(statusText);
            status.getClassList().remove("is-error", "is-ok");
            if (!statusKind.isEmpty()) {
                status.getClassList().add(statusKind);
            }
        }
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    private static String t(String key) {
        return FileExplorerText.t(key);
    }

    private static String t(String key, String arg) {
        return FileExplorerText.t(key, arg);
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
