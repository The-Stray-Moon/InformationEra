package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.DriveKey;
import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiConsumer;

import static cc.sighs.informationera.client.FileExplorerText.t;

/**
 * Windows 风格的文件夹选择器：目录树 + 面包屑 + 搜索。
 *
 * <p>弹窗挂在规则窗口的 Document 里，和规则窗口共享同一棵 DOM；但它的遮罩与对话框都会
 * 被提升到 AUI 的 top layer（{@link Element#setTopLayer(boolean)}），不靠 translateZ 调深度。
 * 规则窗口本身已经是所有持久 Document 中最靠前的一层，因此选择器打开时覆盖资源管理器；
 * 关闭后资源管理器原样恢复。把 translateZ 写死会随 Document 基础深度变化而被推出裁剪范围，
 * 在「资源管理器先打开」时表现为只看见遮罩、对话框不可见。
 *
 * <p>只显示磁盘上可用的普通文件夹：虚拟的「玩家名」节点和回收站整棵子树都不出现，
 * 与 {@code PathRuleStore.isUsableFolder} 的服务端约束一致。选择结果仍是稳定文件夹 id，
 * 不是手输路径，重命名后规则不会失效。
 */
final class ExplorerFolderPicker {

    private final Document document;
    private VirtualFileSystem fs;
    private BiConsumer<String, String> onPick;
    private String diskId = DriveKey.CARD;
    private String selectedKey = DiskFolder.ROOT_ID;
    private String query = "";
    private final Set<String> expanded = new LinkedHashSet<>();
    /** 后退/前进历史，只记录玩家主动导航；搜索和树展开不写入。 */
    private final Deque<String> backStack = new ArrayDeque<>();
    private final Deque<String> forwardStack = new ArrayDeque<>();
    private boolean bound;

    ExplorerFolderPicker(Document document) {
        this.document = document;
    }

    boolean isOpen() {
        Element dialog = dialog();
        return dialog != null && "flex".equals(dialog.getInlineStylePropertyValue("display"));
    }

    /** 绑定一次弹窗自身的按钮；重复调用无副作用。 */
    void bind() {
        if (bound || document == null) {
            return;
        }
        bound = true;
        Element overlay = document.getElementById("pr-folder-overlay");
        if (overlay != null) {
            overlay.addEventListener("click", e -> close());
        }
        Element close = document.getElementById("pr-folder-close");
        if (close != null) {
            close.addEventListener("click", e -> close());
        }
        Element cancel = document.getElementById("pr-folder-cancel");
        if (cancel != null) {
            cancel.addEventListener("click", e -> close());
        }
        Element ok = document.getElementById("pr-folder-ok");
        if (ok != null) {
            ok.addEventListener("click", e -> {
                e.stopPropagation();
                confirm();
            });
        }
        bindNav("pr-folder-back", this::goBack);
        bindNav("pr-folder-forward", this::goForward);
        bindNav("pr-folder-up", this::goUp);
        Element search = document.getElementById("pr-folder-search");
        if (search != null) {
            search.addEventListener("input", e -> {
                query = search.getValue() == null ? "" : search.getValue().trim().toLowerCase(Locale.ROOT);
                render();
            });
            search.addEventListener("keydown", e -> {
                e.stopPropagation();
                if (e instanceof KeyEvent ke) {
                    if ("Enter".equals(ke.key)) {
                        confirm();
                    } else if ("Escape".equals(ke.key)) {
                        close();
                    }
                }
            });
        }
        document.addEventListener("keydown", e -> {
            if (!(e instanceof KeyEvent ke) || !isOpen()) {
                return;
            }
            if (!isTextInputFocused()) {
                // Windows 资源管理器风格：Alt+←/→/↑ 后退/前进/上一级，Backspace 后退。
                if (ke.altKey && "ArrowLeft".equals(ke.key)) {
                    e.stopPropagation();
                    goBack();
                    return;
                }
                if (ke.altKey && "ArrowRight".equals(ke.key)) {
                    e.stopPropagation();
                    goForward();
                    return;
                }
                if (ke.altKey && "ArrowUp".equals(ke.key)) {
                    e.stopPropagation();
                    goUp();
                    return;
                }
                if ("Backspace".equals(ke.key)) {
                    e.stopPropagation();
                    goBack();
                    return;
                }
                if ("Enter".equals(ke.key)) {
                    e.stopPropagation();
                    confirm();
                    return;
                }
            }
            if ("Escape".equalsIgnoreCase(ke.key)) {
                close();
            }
        });
        localize();
        if (overlay != null) {
            overlay.setTopLayer(true);
        }
        Element dialog = dialog();
        if (dialog != null) {
            dialog.setTopLayer(true);
        }
    }

    /**
     * 打开选择器。
     *
     * @param diskId     当前规则绑定的磁盘身份；不可用时退回第一块可见磁盘，但不会自动改规则
     * @param currentKey 当前目标文件夹 id（磁盘内部 id）
     * @param onPick     回调参数为选中的 {@code (diskId, folderId)}
     */
    void open(VirtualFileSystem fs, String diskId, String currentKey, BiConsumer<String, String> onPick) {
        this.fs = fs == null ? VirtualFileSystem.create() : fs;
        this.onPick = onPick;
        this.query = "";
        this.expanded.clear();
        this.backStack.clear();
        this.forwardStack.clear();
        this.diskId = resolveDisk(diskId);
        this.selectedKey = normalize(currentKey);
        expandAncestors();
        bind();
        Element search = document.getElementById("pr-folder-search");
        if (search != null) {
            search.setValue("");
        }
        Element dialog = dialog();
        Element overlay = document.getElementById("pr-folder-overlay");
        if (dialog == null || overlay == null) {
            return;
        }
        Size viewport = document.getViewportSize();
        double width = Math.min(620, Math.max(360, viewport.width() - 80));
        double height = Math.min(620, Math.max(320, viewport.height() - 120));
        dialog.setInlineStyleProperty("left", FileExplorerController.px(Math.max(8, (viewport.width() - width) / 2)));
        dialog.setInlineStyleProperty("top", FileExplorerController.px(Math.max(8, (viewport.height() - height) / 2)));
        dialog.setInlineStyleProperty("width", FileExplorerController.px(width));
        dialog.setInlineStyleProperty("height", FileExplorerController.px(height));
        dialog.setInlineStyleProperty("display", "flex");
        overlay.setInlineStyleProperty("display", "block");
        render();
        if (search != null) {
            search.focus();
        }
    }

    void close() {
        Element dialog = dialog();
        Element overlay = document == null ? null : document.getElementById("pr-folder-overlay");
        if (dialog != null) {
            dialog.setInlineStyleProperty("display", "none");
        }
        if (overlay != null) {
            overlay.setInlineStyleProperty("display", "none");
        }
        onPick = null;
    }

    private void localize() {
        setText("pr-folder-title", t("informationera.rules.folder_title"));
        setTitle("pr-folder-back", t("informationera.fe.back"));
        setTitle("pr-folder-forward", t("informationera.fe.forward"));
        setTitle("pr-folder-up", t("informationera.fe.up"));
        setText("pr-folder-cancel", t("informationera.fe.cancel"));
        setText("pr-folder-ok", t("informationera.rules.folder_select"));
        Element search = document == null ? null : document.getElementById("pr-folder-search");
        if (search != null) {
            search.setPlaceholder(t("informationera.rules.folder_search"));
        }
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

    private void confirm() {
        if (onPick == null || selectedKey == null) {
            return;
        }
        String picked = DriveKey.strip(selectedKey);
        String pickedDisk = diskId;
        BiConsumer<String, String> callback = onPick;
        close();
        callback.accept(pickedDisk, picked);
    }

    private Element dialog() {
        return document == null ? null : document.getElementById("pr-folder-dialog");
    }

    private String normalize(String key) {
        if (key == null || key.isBlank()) {
            return rootKey(diskId);
        }
        String candidate = key.trim();
        if (fs != null && !diskId.equals(fs.driveIdOf(candidate))) {
            // 规则保存的是磁盘内部 id；界面/树使用带磁盘前缀的 key。
            candidate = DriveKey.key(diskId, DriveKey.strip(candidate));
        }
        if (!usable(candidate)) {
            return rootKey(diskId);
        }
        return candidate;
    }

    private String rootKey(String forDisk) {
        if (fs == null) {
            return DiskFolder.ROOT_ID;
        }
        String root = fs.driveRootKey(forDisk);
        return root == null ? DiskFolder.ROOT_ID : root;
    }

    /** 当前磁盘不可用时退回第一块可见磁盘；只影响本次选择，不改写规则。 */
    private String resolveDisk(String requested) {
        if (fs == null) {
            return DriveKey.CARD;
        }
        if (requested != null && !requested.isBlank() && fs.driveRootKey(requested) != null) {
            return requested;
        }
        for (String root : fs.driveRoots()) {
            String drive = fs.driveIdOf(root);
            if (drive != null) {
                return drive;
            }
        }
        return DriveKey.CARD;
    }

    private boolean usable(String key) {
        if (key == null || DiskFolder.HOST_ID.equals(key) || DriveKey.isRecycleKey(key)) {
            return false;
        }
        if (fs == null || fs.folder(key) == null || fs.isSharedOwnerKey(key)) {
            return false;
        }
        if (!diskId.equals(fs.driveIdOf(key))) {
            return false;
        }
        return !containsRecycle(key);
    }

    private boolean containsRecycle(String key) {
        String cursor = key;
        Set<String> visited = new HashSet<>();
        while (cursor != null && visited.add(cursor)) {
            if (DriveKey.isRecycleKey(cursor)) {
                return true;
            }
            VirtualFileSystem.Folder folder = fs.folder(cursor);
            if (folder == null || folder.parentKey == null) {
                return false;
            }
            cursor = folder.parentKey;
        }
        return false;
    }

    private void expandAncestors() {
        String cursor = selectedKey;
        Set<String> visited = new HashSet<>();
        while (cursor != null && visited.add(cursor) && !DiskFolder.HOST_ID.equals(cursor)
                && !fs.isSharedOwnerKey(cursor)) {
            expanded.add(cursor);
            VirtualFileSystem.Folder folder = fs.folder(cursor);
            cursor = folder == null ? null : folder.parentKey;
        }
        expanded.add(DiskFolder.ROOT_ID);
    }

    // ------------------------------------------------------------ 渲染

    private void render() {
        if (document == null) {
            return;
        }
        renderDisks();
        renderBreadcrumb();
        renderTree();
        Element path = document.getElementById("pr-folder-path");
        if (path != null) {
            path.setTextContent(pathText(selectedKey));
        }
        Element ok = document.getElementById("pr-folder-ok");
        if (ok != null) {
            setDisabled(ok, selectedKey == null);
        }
        setDisabled(document.getElementById("pr-folder-back"), backStack.isEmpty());
        setDisabled(document.getElementById("pr-folder-forward"), forwardStack.isEmpty());
        setDisabled(document.getElementById("pr-folder-up"), parentOf(selectedKey) == null);
    }

    private void bindNav(String id, Runnable action) {
        Element button = document.getElementById(id);
        if (button == null) {
            return;
        }
        button.addEventListener("click", e -> {
            e.stopPropagation();
            if ("true".equals(button.getAttribute("aria-disabled"))) {
                return;
            }
            action.run();
        });
    }

    private void navigateTo(String key, boolean recordHistory) {
        String target = normalize(key);
        if (target.equals(selectedKey)) {
            expanded.add(target);
            render();
            return;
        }
        if (recordHistory) {
            backStack.push(selectedKey);
            forwardStack.clear();
            if (backStack.size() > 64) {
                backStack.removeLast();
            }
        }
        selectedKey = target;
        expanded.add(target);
        expandAncestors();
        render();
    }

    private void goBack() {
        if (backStack.isEmpty()) {
            return;
        }
        forwardStack.push(selectedKey);
        selectedKey = backStack.pop();
        expanded.add(selectedKey);
        expandAncestors();
        render();
    }

    private void goForward() {
        if (forwardStack.isEmpty()) {
            return;
        }
        backStack.push(selectedKey);
        selectedKey = forwardStack.pop();
        expanded.add(selectedKey);
        expandAncestors();
        render();
    }

    private void goUp() {
        String parent = parentOf(selectedKey);
        if (parent != null) {
            navigateTo(parent, true);
        }
    }

    /** 上一级；根目录的父级是虚拟「玩家名」目录，不可选择，返回 null。 */
    private String parentOf(String key) {
        VirtualFileSystem.Folder folder = fs == null || key == null ? null : fs.folder(key);
        if (folder == null || folder.parentKey == null || DiskFolder.HOST_ID.equals(folder.parentKey)
                || fs.isSharedOwnerKey(folder.parentKey)) {
            return null;
        }
        String parent = normalize(folder.parentKey);
        return parent.equals(selectedKey) ? null : parent;
    }

    private static void setDisabled(Element element, boolean disabled) {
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

    private boolean isTextInputFocused() {
        Element active = document == null ? null : document.getActiveElement();
        if (active == null || active.tagName == null) {
            return false;
        }
        String tag = active.tagName.toLowerCase(java.util.Locale.ROOT);
        return tag.equals("input") || tag.equals("textarea") || tag.equals("select");
    }

    /** 磁盘选择行：先选磁盘，再显示该盘目录树；切换磁盘不会把已选路径带到别的盘。 */
    private void renderDisks() {
        Element row = document.getElementById("pr-folder-disks");
        if (row == null || fs == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        List<String> roots = new ArrayList<>(fs.driveRoots());
        roots.sort((left, right) -> {
            String leftDrive = fs.driveIdOf(left);
            String rightDrive = fs.driveIdOf(right);
            boolean leftCard = DriveKey.CARD.equals(leftDrive);
            boolean rightCard = DriveKey.CARD.equals(rightDrive);
            if (leftCard != rightCard) {
                return leftCard ? -1 : 1;
            }
            return driveLabel(leftDrive).compareToIgnoreCase(driveLabel(rightDrive));
        });
        for (String root : roots) {
            String drive = fs.driveIdOf(root);
            if (drive == null) {
                continue;
            }
            sb.append("<button class=\"pr-folder-disk button button-normal button-small")
              .append(drive.equals(diskId) ? " active" : "")
              .append("\" type=\"button\" data-disk=\"").append(FileExplorerController.escape(drive))
              .append("\" role=\"option\" aria-selected=\"")
              .append(drive.equals(diskId) ? "true" : "false").append("\">")
              .append(FileExplorerController.escape(driveLabel(drive)))
              .append("</button>");
        }
        row.setInnerHTML(sb.toString());
        for (Element button : row.querySelectorAll("[data-disk]")) {
            String drive = button.getAttribute("data-disk");
            button.addEventListener("click", e -> {
                e.stopPropagation();
                if (drive != null) {
                    selectDisk(drive);
                }
            });
        }
    }

    private void selectDisk(String nextDisk) {
        if (nextDisk == null || nextDisk.isBlank() || nextDisk.equals(diskId)) {
            return;
        }
        String root = rootKey(nextDisk);
        if (fs == null || fs.folder(root) == null) {
            return;
        }
        diskId = nextDisk;
        selectedKey = root;
        expanded.clear();
        expanded.add(root);
        backStack.clear();
        forwardStack.clear();
        render();
    }

    private String driveLabel(String drive) {
        if (fs == null || drive == null) {
            return "";
        }
        String name = fs.driveName(drive);
        if (name != null && !name.isBlank()) {
            return name;
        }
        VirtualFileSystem.Folder root = fs.folder(fs.driveRootKey(drive));
        if (root != null && root.name != null && !root.name.isBlank()) {
            return root.name;
        }
        return DriveKey.CARD.equals(drive) ? t("informationera.fe.disk_type") : drive;
    }

    private void renderBreadcrumb() {
        Element crumb = document.getElementById("pr-folder-crumb");
        if (crumb == null) {
            return;
        }
        List<String> chain = chain(selectedKey);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < chain.size(); i++) {
            String key = chain.get(i);
            String label = folderName(key);
            if (i > 0) {
                sb.append("<span class=\"pr-crumb-sep\">›</span>");
            }
            sb.append("<button class=\"pr-crumb button button-normal button-small\" type=\"button\" data-crumb=\"")
              .append(FileExplorerController.escape(key)).append("\" title=\"").append(FileExplorerController.escape(pathText(key)))
              .append("\">").append(FileExplorerController.escape(label)).append("</button>");
        }
        crumb.setInnerHTML(sb.toString());
        for (Element button : crumb.querySelectorAll("[data-crumb]")) {
            button.addEventListener("click", e -> {
                e.stopPropagation();
                String key = button.getAttribute("data-crumb");
                if (key != null) {
                    navigateTo(key, true);
                }
            });
        }
    }

    private void renderTree() {
        Element tree = document.getElementById("pr-folder-tree");
        if (tree == null || fs == null) {
            return;
        }
        double scroll = tree.getScrollTop();
        StringBuilder sb = new StringBuilder();
        appendNode(sb, rootKey(diskId), 0, query);
        if (sb.length() == 0) {
            sb.append("<div class=\"pr-folder-empty\">").append(FileExplorerController.escape(t("informationera.rules.folder_no_match")))
              .append("</div>");
        }
        tree.setInnerHTML(sb.toString());
        tree.setScrollTop(scroll);
        for (Element row : tree.querySelectorAll(".pr-folder-row")) {
            String key = row.getAttribute("data-folder");
            row.addEventListener("click", e -> {
                e.stopPropagation();
                if (key != null) {
                    navigateTo(key, true);
                }
            });
            row.addEventListener("dblclick", e -> {
                e.stopPropagation();
                if (key != null) {
                    navigateTo(key, true);
                    confirm();
                }
            });
        }
        for (Element toggle : tree.querySelectorAll(".pr-folder-toggle")) {
            String key = toggle.getAttribute("data-folder");
            toggle.addEventListener("click", e -> {
                e.stopPropagation();
                if (key == null) {
                    return;
                }
                if (!expanded.remove(key)) {
                    expanded.add(key);
                }
                render();
            });
        }
    }

    /**
     * 递归输出一行文件夹。
     *
     * @return 当前节点（含子树）是否有命中搜索的项；返回 false 时调用方会整行省略
     */
    private boolean appendNode(StringBuilder sb, String key, int depth, String filter) {
        VirtualFileSystem.Folder folder = fs.folder(key);
        if (folder == null) {
            return false;
        }
        boolean matches = filter == null || filter.isEmpty() || ExplorerSearch.matches(folder.name, filter);
        List<VirtualFileSystem.Entry> children = childFolders(key);
        List<String> surviving = new ArrayList<>();
        boolean childMatch = false;
        for (VirtualFileSystem.Entry child : children) {
            String childKey = child.childKey != null ? child.childKey : child.id;
            if (childMatches(childKey, filter)) {
                surviving.add(childKey);
                childMatch = true;
            }
        }
        if (!matches && !childMatch) {
            return false;
        }
        boolean open = expanded.contains(key) || (filter != null && !filter.isEmpty() && childMatch);
        sb.append("<div class=\"pr-folder-row").append(key.equals(selectedKey) ? " selected" : "")
          .append("\" data-folder=\"").append(FileExplorerController.escape(key))
          .append("\" style=\"padding-left:").append(8 + depth * 16).append("px\" role=\"treeitem\">");
        if (!surviving.isEmpty()) {
            sb.append("<span class=\"pr-folder-toggle\" data-folder=\"").append(FileExplorerController.escape(key))
              .append("\" role=\"button\">").append(open ? "▾" : "▸").append("</span>");
        } else {
            sb.append("<span class=\"pr-folder-toggle-spacer\"></span>");
        }
        sb.append("<span class=\"pr-folder-icon\">")
          .append(svgFolder())
          .append("</span>");
        sb.append("<span class=\"pr-folder-name\">").append(FileExplorerController.escape(folder.name)).append("</span>");
        sb.append("</div>");
        if (open) {
            for (String childKey : surviving) {
                appendNode(sb, childKey, depth + 1, filter);
            }
        }
        return true;
    }

    /** 搜索时整棵子树都要命中才显示父节点：先递归判断，避免“看起来有子目录但展开为空”。 */
    private boolean childMatches(String key, String filter) {
        VirtualFileSystem.Folder folder = fs.folder(key);
        if (folder == null) {
            return false;
        }
        if (filter == null || filter.isEmpty() || ExplorerSearch.matches(folder.name, filter)) {
            return true;
        }
        for (VirtualFileSystem.Entry child : childFolders(key)) {
            if (childMatches(child.childKey != null ? child.childKey : child.id, filter)) {
                return true;
            }
        }
        return false;
    }

    /** 只列普通子文件夹：虚拟节点与回收站子树不可作为目标。 */
    private List<VirtualFileSystem.Entry> childFolders(String key) {
        List<VirtualFileSystem.Entry> result = new ArrayList<>();
        VirtualFileSystem.Folder folder = fs.folder(key);
        if (folder == null) {
            return result;
        }
        for (VirtualFileSystem.Entry entry : folder.entries) {
            if (!entry.folder) {
                continue;
            }
            String childKey = entry.childKey != null ? entry.childKey : entry.id;
            if (DriveKey.isRecycleKey(childKey) || containsRecycle(childKey)) {
                continue;
            }
            result.add(entry);
        }
        result.sort((a, b) -> VirtualFileSystem.naturalCompare(a.name, b.name));
        return result;
    }

    private List<String> chain(String key) {
        List<String> chain = new ArrayList<>();
        String stop = rootKey(diskId);
        String cursor = key;
        Set<String> visited = new HashSet<>();
        while (cursor != null && visited.add(cursor) && fs.folder(cursor) != null) {
            chain.add(0, cursor);
            if (cursor.equals(stop)) {
                break;
            }
            VirtualFileSystem.Folder folder = fs.folder(cursor);
            cursor = folder == null ? null : folder.parentKey;
        }
        if (chain.isEmpty()) {
            chain.add(stop);
        }
        return chain;
    }

    private String pathText(String key) {
        List<String> names = new ArrayList<>();
        for (String part : chain(key)) {
            names.add(folderName(part));
        }
        return String.join(" › ", names);
    }

    private String folderName(String key) {
        VirtualFileSystem.Folder folder = fs == null ? null : fs.folder(key);
        if (folder == null) {
            return key;
        }
        return folder.name;
    }

    private static String svgFolder() {
        return "<svg viewBox=\"0 0 24 24\" fill=\"currentColor\"><path d=\"M3 7h6l2 2h10v11H3z\"/></svg>";
    }
}
