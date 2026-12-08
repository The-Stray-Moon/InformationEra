package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.net.DiskStateHandler;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Position;
import com.sighs.apricityui.render.DocumentLayerOrder;
import com.sighs.apricityui.render.Operation;
import net.minecraft.world.inventory.Slot;

import static cc.sighs.informationera.client.FileExplorerText.t;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 多窗口文件资源管理器。
 * AUI 的 Overlay 架构下每个窗口对应一个 Document（均来自同一个 HTML 模板），
 * 运行时共享同一个虚拟文件系统，以支持跨窗口操作。
 *
 * 文件拖拽（左键移动/复制、右键放置菜单）由这里统一协调：源窗口只在按下时上报一次，
 * 后续的移动、释放、目标解析都在全局 tick 里完成，因此鼠标跨窗口后仍然能正常落下。
 */
public final class FileExplorerWindow {

    private static final String TEMPLATE = "screens/file-explorer.html";

    private static final List<FileExplorerController> windows = new ArrayList<>();
    private static final Set<String> cutIds = new HashSet<>();
    private static VirtualFileSystem fs;
    private static FileExplorerController focusedController;

    /**
     * 最近一次被玩家主动调整几何（拖动/缩放/最大化/从最大化拖出）的窗口。
     *
     * <p>窗口持久化只认这一个所有者：关闭其它没动过的旧窗口时不能改写记录，
     * 否则玩家最后调好的位置会被旧窗口的默认几何覆盖。
     */
    private static final ExplorerWindowGeometryOwner geometryOwner = new ExplorerWindowGeometryOwner();

    /** 跨窗口拖拽的全局状态（坐标均使用 AUI 屏幕坐标）。 */
    private static FileExplorerController dragSource;
    private static List<VirtualFileSystem.Entry> dragEntries;
    private static String dragSourceKey;
    private static boolean dragRight;
    private static double dragStartX;
    private static double dragStartY;
    private static boolean dragActive;
    private static boolean suppressNextContextMenu;
    private static String dragCursorKind;
    private static long hoverFolderSince = 0L;
    private static String hoverFolderKey;

    /** 跨窗口标签页拖拽的全局状态（坐标均使用 AUI 屏幕坐标）。 */
    private static FileExplorerController tabDragSource;
    private static int tabDragSourceIndex = -1;
    private static FileExplorerController.Tab tabDragTab;
    private static double tabDragStartX;
    private static double tabDragStartY;
    private static boolean tabDragActive;

    private FileExplorerWindow() {
    }

    /** 每次调用创建一个新窗口；只有容器界面占用桌面时才允许打开。 */
    public static void open() {
        if (!DesktopScreenGate.isVisible()) {
            return;
        }
        // 储存卡或精妙背包任意一种磁盘存在就能打开；空设备没有盘可看。
        if (!DiskStateHandler.hasAnyDrive()) {
            DiskClient.showMessage("informationera.msg.no_drive", null);
            return;
        }
        if (fs == null) {
            fs = VirtualFileSystem.create();
        }
        Document document = ApricityUI.createDocument(TEMPLATE);
        if (document == null) {
            return;
        }
        // 常驻窗口：即使底层有原版 Screen 也保持显示。
        document.setReloadPersistent(true);
        FileExplorerController controller = new FileExplorerController(fs);
        ExplorerTheme.apply(document);
        controller.mount(document);
        windows.add(controller);
        FileExplorerController.setActive(controller);
        DiskClient.setAnyWindowOpen(true);
        DiskClient.setFocusedFolder(controller.currentKey());
        focus(controller);
        // 只有玩家主动打开资源管理器时才允许自动评估一次空白芯片初始化提示。
        PathRuleChipInitPrompt.onExplorerOpened();
        // 向服务端要一次权威状态，界面先用空盘渲染、状态到达后自动刷新。
        DiskClient.open();
    }

    /** 打开新窗口并定位到指定路径。 */
    public static void openAt(String pathKey) {
        if (!DesktopScreenGate.isVisible()) {
            return;
        }
        open();
        if (!windows.isEmpty()) {
            FileExplorerController controller = windows.get(windows.size() - 1);
            controller.navigateToExternal(pathKey);
        }
    }

    /**
     * 显示资源管理器并搜索指定物品。
     *
     * <p>已有窗口时聚焦并恢复（最小化的窗口先从任务栏恢复），没有窗口时才新建；
     * 没有插卡时 {@link #open()} 自己会提示并返回，这里保持 no-op。
     */
    public static void searchItem(ItemKey key, String query) {
        if (key == null || !DesktopScreenGate.isVisible()) {
            return;
        }
        FileExplorerController controller = focused();
        if (controller == null) {
            open();
            controller = focused();
            if (controller == null) {
                return;
            }
        }
        if (controller.isMinimized()) {
            controller.toggleMinimizeForTaskbar();
        }
        focus(controller);
        controller.searchForItem(key, query);
    }

    /**
     * 配方浏览器成功打开界面后隐藏资源管理器。
     *
     * <p>只最小化当前可见的窗口，不关闭：关闭会丢失标签页和目录状态，玩家也无法从
     * 任务栏恢复。已经最小化的窗口保持原样，避免在多个窗口之间来回切换状态。
     */
    public static void hideForRecipeViewer() {
        for (FileExplorerController controller : new ArrayList<>(windows)) {
            if (controller.isOpen() && !controller.isMinimized()) {
                controller.minimizeForRecipeViewer();
            }
        }
    }

    /** 聚焦窗口：交给统一窗口服务处理 z 顺序与焦点回调。 */
    public static void focus(FileExplorerController controller) {
        if (controller == null || !windows.contains(controller)) {
            return;
        }
        DesktopWindowManager.focus(controller.windowSession());
        focusedController = controller;
        FileExplorerController.setActive(controller);
        DiskClient.setFocusedFolder(controller.currentKey());
    }

    static void setFocusedController(FileExplorerController controller) {
        focusedController = controller;
    }

    static void setActiveController(FileExplorerController controller) {
        FileExplorerController.setActive(controller);
    }

    /** 当前聚焦的资源管理器窗口；焦点在其它窗口时退回最近一个可见窗口。 */
    public static FileExplorerController focused() {
        DesktopWindow focusedWindow = DesktopWindowManager.focused(DesktopWindowKind.EXPLORER);
        if (focusedWindow != null) {
            for (FileExplorerController controller : windows) {
                if (controller.windowSession() == focusedWindow) {
                    return controller;
                }
            }
        }
        if (focusedController != null && windows.contains(focusedController)) {
            return focusedController;
        }
        for (int i = windows.size() - 1; i >= 0; i--) {
            if (!windows.get(i).isMinimized()) {
                return windows.get(i);
            }
        }
        return windows.isEmpty() ? null : windows.get(windows.size() - 1);
    }

    /**
     * 任务栏右键的 Jump List：打开新窗口 / 快速访问里的路径。
     *
     * <p>和 Windows 一样，固定项与常用项放在同一份跳转列表里，固定项排在前面。
     */
    public static void showJumpList(Document triggerDoc, double x, double y) {
        Element menu = triggerDoc.getElementById("fe-jump-list");
        if (menu == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<div class=\"fe-jump-item menu-item\" data-action=\"new\">").append(t("informationera.fe.open_new_window")).append("</div>");
        sb.append("<div class=\"fe-jump-sep menu-separator\"></div>");
        List<String> entries = ExplorerPreferences.quickAccess();
        if (entries.isEmpty()) {
            sb.append("<div class=\"fe-jump-item fe-jump-disabled menu-item disabled\">").append(t("informationera.fe.no_recent")).append("</div>");
        } else {
            for (String key : entries) {
                VirtualFileSystem.Folder folder = fs != null ? fs.folder(key) : null;
                String label = folder != null ? folder.name : key;
                sb.append("<div class=\"fe-jump-item menu-item\" data-path=\"").append(FileExplorerController.escape(key))
                  .append("\">").append(FileExplorerController.escape(label)).append("</div>");
            }
        }
        menu.setInnerHTML(sb.toString());
        // 菜单向上浮（固定显示在按钮上方），不跟随鼠标向下展开。
        menu.setInlineStyleProperty("left", "8px");
        menu.setInlineStyleProperty("bottom", "40px");
        menu.removeInlineStyleProperty("top");
        menu.setInlineStyleProperty("display", "block");
        // 打开菜单期间让 body 接收全屏点击，用于点空白关闭。
        if (triggerDoc.body != null) {
            triggerDoc.body.setInlineStyleProperty("pointer-events", "auto");
        }
        // 菜单与 body 的 pointer-events 都改变了任务栏文档的命中区域。
        FileExplorerTrigger.markHitTestDirty();

        for (Element item : menu.querySelectorAll(".fe-jump-item")) {
            String path = item.getAttribute("data-path");
            String action = item.getAttribute("data-action");
            item.addEventListener("click", e -> {
                e.stopPropagation();
                // 完整关闭：隐藏菜单、隐藏拦截层、恢复 body 穿透。
                FileExplorerWindow.hideJumpList(triggerDoc);
                FileExplorerTrigger.hidePreview();
                if ("new".equals(action)) {
                    open();
                } else if (path != null) {
                    openAt(path);
                }
            });
        }
    }

    /** 关闭任务栏 Jump List。 */
    public static void hideJumpList(Document triggerDoc) {
        Element menu = triggerDoc.getElementById("fe-jump-list");
        boolean wasOpen = menu != null && "block".equals(menu.getInlineStylePropertyValue("display"));
        if (menu != null) {
            menu.setInlineStyleProperty("display", "none");
        }
        // 恢复 body 的穿透，避免影响其它点击。
        if (triggerDoc.body != null) {
            triggerDoc.body.removeInlineStyleProperty("pointer-events");
        }
        if (wasOpen) {
            FileExplorerTrigger.markHitTestDirty();
        }
    }

    /** 登记“最后被玩家调整几何”的窗口；之后只有它能改写窗口持久化。 */
    static void markGeometryOwner(FileExplorerController controller) {
        geometryOwner.mark(controller);
    }

    /** 该窗口是否是当前几何所有者（关闭时据此决定要不要覆盖持久化记录）。 */
    static boolean isGeometryOwner(FileExplorerController controller) {
        return geometryOwner.isOwner(controller);
    }

    public static void unregister(FileExplorerController controller) {
        windows.remove(controller);
        geometryOwner.forget(controller);
        if (dragSource == controller) {
            cancelDrag();
        }
        DiskClient.setAnyWindowOpen(!windows.isEmpty());
    }

    /**
     * 关闭全部窗口。离开世界时调用：窗口是挂在世界里的常驻 Overlay，
     * 不主动收掉的话回到主菜单还会悬在标题界面上。
     */
    public static void closeAll() {
        cancelDrag();
        for (FileExplorerController controller : new ArrayList<>(windows)) {
            controller.closeWindow();
        }
        windows.clear();
        DiskClient.setAnyWindowOpen(false);
    }

    /** 刷新所有窗口的显示（供跨窗口撤销/重做等全局变更后调用）。 */
    public static void refreshAll() {
        for (FileExplorerController controller : new ArrayList<>(windows)) {
            controller.refreshAfterExternal();
        }
    }

    /** 收起所有窗口里的「取出并移出库存」确认框，保证同一时刻只显示一个。 */
    static void discardWithdrawAliasPrompts() {
        for (FileExplorerController controller : new ArrayList<>(windows)) {
            controller.discardWithdrawAliasPrompt();
        }
    }

    /** 收起所有窗口里的跨盘确认框，保证同一时刻只显示一个。 */
    static void discardCrossDrivePrompts() {
        for (FileExplorerController controller : new ArrayList<>(windows)) {
            controller.discardCrossDrivePrompt();
        }
    }

    public static int windowCount() {
        return windows.size();
    }

    /**
     * 是否有资源管理器窗口正在**显示**（已打开且没被最小化）。
     *
     * <p>供「Alt+左键存入」的提示文案判断：只有窗口真的看得见时，那个提示才对玩家有意义。
     * 最小化的窗口只剩任务栏任务标，不该再往物品提示里塞操作说明。
     */
    public static boolean isAnyWindowShowing() {
        for (FileExplorerController controller : windows) {
            if (controller.isOpen() && !controller.isMinimized()) {
                return true;
            }
        }
        return false;
    }

    public static List<FileExplorerController> getWindows() {
        return windows;
    }

    public static VirtualFileSystem getFs() {
        return fs;
    }

    /** 当前被剪切的节点 id 集合，供视图重建时保留虚化状态。 */
    public static Set<String> cutIds() {
        return cutIds;
    }

    /**
     * 用服务端推回的权威视图替换客户端视图，并刷新所有已打开窗口。
     *
     * <p>客户端不做增量修改：每次状态到达都整体换掉视图再重绘，保证界面与服务端一致。
     */
    public static void applyView(VirtualFileSystem view) {
        if (view == null) {
            return;
        }
        fs = view;
        // 磁盘被重置过时，配置里可能残留已不存在的路径。
        // 只在磁盘确实有内容时清理——空盘（状态未到 / 全新玩家）不能当作「路径都失效」，
        // 否则会把玩家的固定项和最近记录一次清空。
        if (view.folder(cc.sighs.informationera.disk.DiskFolder.ROOT_ID) != null
                && !view.folder(cc.sighs.informationera.disk.DiskFolder.ROOT_ID).entries.isEmpty()) {
            ExplorerPreferences.pruneUnknown(key -> view.folder(key) != null);
        }
        for (FileExplorerController controller : new ArrayList<>(windows)) {
            controller.onViewReplaced(view);
        }
        FileExplorerTrigger.refreshTaskbar();
    }

    /** 重新请求一次服务端状态（打开窗口、刷新等场景）。 */
    public static void requestState() {
        DiskClient.open();
    }

    /**
     * 每客户端 tick 校验所有窗口的悬停提示是否还该显示。
     *
     * <p>提示框的隐藏原来只依赖条目的 mouseout，条目被重渲染或鼠标移出窗口时都不会触发，
     * 于是提示会卡在屏幕上。这里统一兜底。
     */
    public static void tooltipTick() {
        for (FileExplorerController controller : new ArrayList<>(windows)) {
            controller.tickTooltip();
        }
    }

    /**
     * 离开容器/桌面隐藏时收起所有不属于窗口文档的浮层和交互状态。
     *
     * <p>窗口文档本身由 {@link DesktopScreenGate} 停绘/停收输入；这里只处理原版提示框、
     * 任务栏预览、拖拽虚影和窗口内悬停状态，窗口、草稿、最小化状态都不动。
     */
    static void hideTransientUi() {
        cancelDrag();
        cancelTabDrag();
        hideGlobalGhost();
        for (FileExplorerController controller : new ArrayList<>(windows)) {
            controller.onDesktopHidden();
        }
        ExplorerItemTooltip.hide(null);
    }

    /** 右键拖拽是否正在进行（用于抑制拖拽期间的右键菜单）。 */
    public static boolean isRightDragActive() {
        return dragSource != null && dragRight && dragActive;
    }

    /** 文件拖拽是否已经真正开始（越过起拖阈值）。拖拽期间不显示物品提示框。 */
    public static boolean isFileDragActive() {
        return dragSource != null && dragActive;
    }

    /** 右键拖拽释放后短暂抑制一次 contextmenu，避免普通右键菜单覆盖 drop 菜单。 */
    public static boolean consumeContextMenuSuppression() {
        boolean value = suppressNextContextMenu;
        suppressNextContextMenu = false;
        return value;
    }

    /** 源窗口在文件项按下左/右键时调用一次，登记一次潜在拖拽。 */
    public static void beginFileDrag(FileExplorerController source, List<VirtualFileSystem.Entry> entries,
                                     String sourceKey, boolean right) {
        Position mouse = Operation.getMousePositionDirectly();
        if (mouse == null) {
            return;
        }
        beginFileDrag(source, entries, sourceKey, right, mouse.x, mouse.y);
    }

    /**
     * 用 AUI 事件里的真实屏幕坐标登记拖拽起点。
     *
     * <p>不要在事件回调里回读系统光标：AUI 文档可能被缩放/平移，后台调试时系统光标也
     * 可能不在窗口上；用事件坐标才能保证起拖阈值和后续松手落在同一个坐标系。
     */
    public static void beginFileDrag(FileExplorerController source, List<VirtualFileSystem.Entry> entries,
                                     String sourceKey, boolean right, double screenX, double screenY) {
        if (entries.isEmpty()) {
            return;
        }
        dragSource = source;
        dragEntries = new ArrayList<>(entries);
        dragSourceKey = sourceKey;
        dragRight = right;
        dragStartX = screenX;
        dragStartY = screenY;
        dragActive = false;
    }

    /** 每客户端 tick 调用一次，推进跨窗口拖拽；AUI 事件缺失时仍由这里兜底。 */
    public static void dragTick() {
        if (dragSource == null) {
            return;
        }
        Position mouse = Operation.getMousePositionDirectly();
        if (mouse == null) {
            return;
        }
        dragTickAt(mouse.x, mouse.y, (Operation.getMouseButtons() & 1) != 0);
    }

    /**
     * AUI 文档 mousemove 的正常回调：用事件坐标立即推进拖拽。
     *
     * <p>跨窗口拖拽离开窗口后 AUI 不再向源文档派发 mousemove，这时仍由 tick 兜底；
     * 窗口内的移动和后台/缩放场景则直接用事件坐标，不依赖系统光标。
     */
    public static void dragPointerMoved(double screenX, double screenY) {
        if (dragSource == null) {
            return;
        }
        dragTickAt(screenX, screenY, true);
    }

    private static void dragTickAt(double mouseX, double mouseY, boolean leftDown) {
        if (dragSource == null) {
            return;
        }
        if (!dragActive) {
            // 左键未激活且已释放：只是普通点击，取消潜在拖拽。
            if (!dragRight && !leftDown) {
                cancelDrag();
                return;
            }
            double dx = mouseX - dragStartX;
            double dy = mouseY - dragStartY;
            if (dx * dx + dy * dy <= 25) {
                return;
            }
            dragActive = true;
            if (dragRight) {
                dragSource.closeContextMenu();
            }
            String html = dragSource.ghostHtmlFor(dragEntries);
            showGlobalGhost(html);
            // 虚影挂在任务栏 Overlay 上（另一个 Document），内容区那套喂栈管不到它。
            dragSource.driveGhostIcons();
        }

        Position mouse = new Position(mouseX, mouseY);
        moveGlobalGhost();
        updateDragCursorAndHover(mouse);

        // 右键拖拽的释放由 document mouseup 同步处理，避免 contextmenu 与 tick 竞争；
        // 左键在没有 mouseup 送达源文档时（例如窗口外释放）仍由这里兜底。
        if (!dragRight && !leftDown) {
            finishDrag(mouseX, mouseY);
        }
    }

    // ---------- 跨窗口标签页拖拽 ----------

    /** 源窗口标签页按下时上报一次（多窗口场景）。 */
    public static void beginTabDrag(FileExplorerController source, int tabIndex, double screenX, double screenY) {
        tabDragSource = source;
        tabDragSourceIndex = tabIndex;
        tabDragTab = null;
        tabDragStartX = screenX;
        tabDragStartY = screenY;
        tabDragActive = false;
    }

    public static boolean isTabDragActive() {
        return tabDragSource != null;
    }

    /** 每 tick 推进标签页拖拽（与文件拖拽共用 tick 入口）。 */
    public static void tabDragTick() {
        if (tabDragSource == null) {
            return;
        }
        Position mouse = Operation.getMousePositionDirectly();
        if (mouse == null) {
            return;
        }
        if (!tabDragActive) {
            double dx = mouse.x - tabDragStartX;
            double dy = mouse.y - tabDragStartY;
            if (dx * dx + dy * dy <= 25) {
                return;
            }
            tabDragActive = true;
            // 快照标签状态（在拖拽开始时保存一次）。
            tabDragSource.saveActiveTabState();
            FileExplorerController.Tab tab = tabDragSource.tabs.get(tabDragSourceIndex);
            tabDragTab = cloneTab(tab);
            showGlobalGhost("<div class=\"fe-ghost-row\">" + folderIcon(16)
                    + "<span>" + FileExplorerController.escape(tab.title) + "</span></div>");
        }
        moveGlobalGhost();
        boolean released = (Operation.getMouseButtons() & 1) == 0;
        if (released) {
            finishTabDrag(mouse.x, mouse.y);
        }
    }

    private static FileExplorerController.Tab cloneTab(FileExplorerController.Tab src) {
        FileExplorerController.Tab dst = new FileExplorerController.Tab();
        dst.title = src.title;
        dst.currentKey = src.currentKey;
        dst.backStack.addAll(src.backStack);
        dst.forwardStack.addAll(src.forwardStack);
        dst.selected.addAll(src.selected);
        dst.expandedSidebar.addAll(src.expandedSidebar);
        dst.viewMode = src.viewMode;
        dst.iconSize = src.iconSize;
        dst.sortField = src.sortField;
        dst.sortAsc = src.sortAsc;
        dst.foldersFirst = src.foldersFirst;
        dst.searchQuery = src.searchQuery;
        dst.searchItemKey = src.searchItemKey;
        dst.lastClickedIndex = src.lastClickedIndex;
        return dst;
    }

    private static void finishTabDrag(double screenX, double screenY) {
        Position screenPos = new Position(screenX, screenY);
        FileExplorerController target = hitTabStripController(screenPos);
        if (target == tabDragSource) {
            // 同窗口释放：保持原标签页重排逻辑。
            tabDragSource.reorderTabToScreen(screenPos, tabDragSourceIndex);
        } else if (target != null && target != tabDragSource) {
            // 合并到目标窗口标签栏。
            FileExplorerController.Tab tab = tabDragSource.detachTab(tabDragSourceIndex);
            if (tab == null && tabDragTab != null) {
                tab = cloneTab(tabDragTab);
                tabDragSource.tabs.remove(tabDragSourceIndex);
                if (tabDragSource.tabs.isEmpty()) {
                    tabDragSource.closeWindow();
                }
            }
            if (tab != null) {
                target.adoptTab(tab);
            }
        } else {
            // 拖到窗口外空白：形成新窗口。
            FileExplorerController.Tab tab = tabDragSource.detachTab(tabDragSourceIndex);
            if (tab == null && tabDragTab != null) {
                tab = cloneTab(tabDragTab);
                tabDragSource.tabs.remove(tabDragSourceIndex);
                if (tabDragSource.tabs.isEmpty()) {
                    tabDragSource.closeWindow();
                }
            }
            if (tab != null) {
                openWithTab(tab);
            }
        }
        cancelTabDrag();
    }

    private static FileExplorerController hitTabStripController(Position screenPos) {
        List<Document> layered = DocumentLayerOrder.frontToBack(Document.getAll());
        if (layered == null) {
            return null;
        }
        for (Document document : layered) {
            FileExplorerController controller = controllerFor(document);
            if (controller != null && controller.hitTabStrip(screenPos)) {
                return controller;
            }
        }
        return null;
    }

    private static void openWithTab(FileExplorerController.Tab tab) {
        if (fs == null) {
            fs = VirtualFileSystem.create();
        }
        Document document = ApricityUI.createDocument(TEMPLATE);
        if (document == null) {
            return;
        }
        document.setReloadPersistent(true);
        FileExplorerController controller = new FileExplorerController(fs);
        ExplorerTheme.apply(document);
        controller.mount(document);
        windows.add(controller);
        FileExplorerController.setActive(controller);
        focus(controller);
        controller.adoptTab(tab);
    }

    private static void cancelTabDrag() {
        hideGlobalGhost();
        tabDragSource = null;
        tabDragSourceIndex = -1;
        tabDragTab = null;
        tabDragActive = false;
    }

    private static String folderIcon(int size) {
        return "<svg viewBox=\"0 0 24 24\" style=\"width:" + size + "px;height:" + size
                + "px;color:var(--gold)\"><path d=\"M3 7h6l2 2h10v11H3z\" fill=\"currentColor\"/></svg>";
    }

    /** 拖拽激活期间：实时解析落点，结合修饰键计算光标类型，并在文件夹上停留超时自动展开。 */
    private static void updateDragCursorAndHover(Position mouse) {
        DropTarget target = resolveDropTarget(mouse.x, mouse.y);
        boolean alt = Operation.isKeyPressed("key.keyboard.left.alt")
                || Operation.isKeyPressed("key.keyboard.right.alt");
        boolean ctrl = Operation.isKeyPressed("key.keyboard.left.control")
                || Operation.isKeyPressed("key.keyboard.right.control");

        if (target == null) {
            dragCursorKind = "notallowed";
            hoverFolderSince = 0L;
            hoverFolderKey = null;
            setGhostBadge("⊘");
            return;
        }
        // 多磁盘：跨盘拖动会走真实转移票据；Alt 快捷方式跨盘没有意义，显示禁止。
        boolean crossDrive = fs != null
                && !fs.driveIdOf(dragSourceKey).equals(fs.driveIdOf(target.key));
        if (alt && crossDrive) {
            dragCursorKind = "notallowed";
            hoverFolderSince = 0L;
            hoverFolderKey = null;
            setGhostBadge("⊘");
            return;
        }

        String folderKey = target.key;
        boolean hitFolderRow = !folderKey.equals(target.controller.currentKey());
        // 计算光标：Alt=快捷方式，跨盘=真实转移，Ctrl=复制，同盘默认移动。
        if (alt) {
            dragCursorKind = "link";
            setGhostBadge("→");
        } else if (crossDrive) {
            dragCursorKind = "arrow";
            setGhostBadge("↔");
        } else if (ctrl) {
            dragCursorKind = "copy";
            setGhostBadge("+");
        } else {
            dragCursorKind = "arrow";
            setGhostBadge("");
        }

        // 悬停文件夹自动展开。
        if (hitFolderRow && !folderKey.equals(hoverFolderKey)) {
            hoverFolderKey = folderKey;
            hoverFolderSince = System.currentTimeMillis();
        }
        if (hitFolderRow && hoverFolderKey != null && hoverFolderKey.equals(folderKey)
                && System.currentTimeMillis() - hoverFolderSince > 600L) {
            if (!folderKey.equals(target.controller.currentKey())) {
                target.controller.navigateToExternal(folderKey);
            }
            hoverFolderSince = System.currentTimeMillis();
        }
        if (!hitFolderRow) {
            hoverFolderKey = null;
            hoverFolderSince = 0L;
        }
    }

    public static void dragMouseUp(double screenX, double screenY) {
        dragMouseUp(screenX, screenY, -1);
    }

    /**
     * 由源窗口的 document mouseup 同步调用，{@code button} 为 AUI 的 GLFW 按钮号。
     *
     * <p>左右键都在这里收尾：右键避免 contextmenu 与 tick 竞争；左键在窗口外/槽位上方
     * 释放时不再等待下一 tick，确保松手命中的就是当前可见的落点。没有送达任何文档的
     * 释放仍由 {@link #dragTick()} 兜底。按钮必须与起拖键一致，另一个键的释放不能
     * 提前结束当前拖拽。
     */
    public static void dragMouseUp(double screenX, double screenY, int button) {
        if (dragSource == null) {
            return;
        }
        if (button >= 0 && button != (dragRight ? 1 : 0)) {
            return;
        }
        if (!dragActive) {
            // 未越过拖拽阈值，只是普通点击，交给 click/contextmenu。
            cancelDrag();
            return;
        }
        finishDrag(screenX, screenY);
    }

    /**
     * 松开鼠标时决定这次拖拽的归属。
     *
     * <p>**顺序是关键**：先看鼠标是不是还在某个资源管理器窗口上。只要在窗口上，
     * 就完全按窗口内的拖拽处理，绝不去碰底下的容器槽位——否则鼠标明明还在窗口里、
     * 底下恰好有槽位，就会穿透过去把物品取出来。
     *
     * <p>只有当鼠标确实落在窗口之外时，才考虑「拖到容器槽位取出物品」。
     */
    private static void finishDrag(double screenX, double screenY) {
        DropTarget target = resolveDropTarget(screenX, screenY);

        // 鼠标仍停在资源管理器窗口上：按窗口内拖拽处理，不做任何槽位操作。
        if (target != null) {
            if (dragRight) {
                // 只有成功打开 drop 菜单才抑制紧随的 contextmenu。
                target.controller.showExternalDropMenu(dragEntries, dragSourceKey, target.key,
                        new Position(screenX, screenY), dragSource);
                suppressNextContextMenu = true;
            } else {
                boolean alt = Operation.isKeyPressed("key.keyboard.left.alt")
                        || Operation.isKeyPressed("key.keyboard.right.alt");
                boolean ctrl = Operation.isKeyPressed("key.keyboard.left.control")
                        || Operation.isKeyPressed("key.keyboard.right.control");
                boolean moved;
                if (alt) {
                    moved = dragSource.createShortcuts(dragSourceKey, dragEntries, target.key);
                } else if (ctrl) {
                    moved = dragSource.moveOrCopy(dragSourceKey, dragEntries, target.key, true, true);
                } else {
                    boolean crossDrive = isCrossDrive(dragSourceKey, target.key);
                    moved = dragSource.moveOrCopy(dragSourceKey, dragEntries, target.key, crossDrive, true);
                }
                if (moved && target.controller != dragSource) {
                    target.controller.refreshAfterExternal();
                }
            }
            cancelDrag();
            return;
        }

        // 鼠标不在任何资源管理器窗口上：这时才轮到容器槽位。
        // 但其他桌面窗口/任务栏/模态遮罩同样不能穿透，必须先整体确认落点不在桌面上。
        if (!dragRight && dragEntries != null && !dragEntries.isEmpty()
                && !DesktopScreenGate.isPointerOverDesktop(screenX, screenY)) {
            Slot slot = ContainerSlotInterop.slotAt(screenX, screenY);
            if (slot != null) {
                withdrawIntoSlot(slot);
            }
        }
        cancelDrag();
    }

    /**
     * 把拖过来的文件取出到目标槽位。
     *
     * <p>一次拖拽只处理第一个物品条目：数量由服务端按槽位剩余空间决定
     * （不可堆叠物品就是 1 个），超出部分留在磁盘。
     */
    private static void withdrawIntoSlot(Slot slot) {
        for (VirtualFileSystem.Entry entry : dragEntries) {
            if (entry == null || entry.folder || entry.itemKey == null) {
                continue;
            }
            DiskClient.withdraw(entry.itemKey, slot.index, slot.getMaxStackSize(), entry.id,
                    entry.driveId);
            return;
        }
    }

    /**
     * 当前拖拽是「移动到目标文件夹」还是「复制引用」。
     *
     * <p>磁盘模型里已经没有多个分区（一切都在同一个玩家的磁盘内），因此默认就是移动；
     * 复制由 Ctrl 显式触发。保留这个方法是为了不牵动 finishDrag 的分支结构。
     */
    private static boolean isCrossDrive(String sourceKey, String targetKey) {
        return false;
    }

    private static DropTarget resolveDropTarget(double screenX, double screenY) {
        Position screenPos = new Position(screenX, screenY);
        // 按 AUI 的真实层叠顺序（前到后）命中，保证落下时选中鼠标下最上层的窗口。
        List<Document> layered = DocumentLayerOrder.frontToBack(Document.getAll());
        if (layered == null) {
            return null;
        }
        for (Document document : layered) {
            FileExplorerController controller = controllerFor(document);
            if (controller == null) {
                continue;
            }
            DropTarget target = controller.hitDropTarget(screenPos);
            if (target != null) {
                return target;
            }
        }
        return null;
    }

    private static FileExplorerController controllerFor(Document document) {
        for (FileExplorerController controller : windows) {
            if (controller.document() == document) {
                return controller;
            }
        }
        return null;
    }

    /** 鼠标下最上层窗口的光标类型：ew/ns/nwse/pointer；无匹配返回 null。 */
    static String resolveCursorKind(Position screenPos) {
        List<Document> layered = DocumentLayerOrder.frontToBack(Document.getAll());
        if (layered == null) {
            return null;
        }
        for (Document document : layered) {
            FileExplorerController controller = controllerFor(document);
            if (controller == null) {
                continue;
            }
            String kind = controller.resolveCursorKind(screenPos);
            if (kind != null) {
                return kind;
            }
        }
        return null;
    }

    private static void showGlobalGhost(String html) {
        Element ghost = FileExplorerTrigger.getGlobalGhost();
        if (ghost == null) {
            return;
        }
        ghost.setInnerHTML(html);
        // 虚影必须 fixed 定位、相对屏幕视口，跨窗口拖拽时才不会被任何窗口裁剪。
        ghost.setInlineStyleProperty("position", "fixed");
        ghost.setInlineStyleProperty("display", "flex");
        moveGlobalGhost();
    }

    private static void moveGlobalGhost() {
        Element ghost = FileExplorerTrigger.getGlobalGhost();
        Document document = FileExplorerTrigger.getDocument();
        if (ghost == null || document == null) {
            return;
        }
        // 直接用鼠标在文档里的位置（等价 MouseEvent.clientX/clientY），不再手工换算屏幕坐标。
        Position p = document.getMouseDocumentPosition();
        if (p == null) {
            return;
        }
        ghost.setInlineStyleProperty("left", FileExplorerController.px(p.x));
        ghost.setInlineStyleProperty("top", FileExplorerController.px(p.y));
    }

    private static void hideGlobalGhost() {
        Element ghost = FileExplorerTrigger.getGlobalGhost();
        if (ghost != null) {
            ghost.setInlineStyleProperty("display", "none");
        }
    }

    private static void cancelDrag() {
        hideGlobalGhost();
        dragSource = null;
        dragEntries = null;
        dragSourceKey = null;
        dragRight = false;
        dragActive = false;
        dragCursorKind = null;
        hoverFolderSince = 0L;
        hoverFolderKey = null;
    }

    /** 供 FileExplorerCursor 设置拖拽光标类型。 */
    public static void setDragCursorKind(String kind) {
        dragCursorKind = kind;
    }

    /** 返回拖拽激活期间的光标类型（覆盖 hitTest 结果）。 */
    public static String getDragCursorKind() {
        return dragCursorKind;
    }

    private static void setGhostBadge(String text) {
        Element ghost = FileExplorerTrigger.getGlobalGhost();
        if (ghost == null) {
            return;
        }
        Element badge = ghost.querySelector(".fe-ghost-badge");
        if (badge != null) {
            badge.setTextContent(text);
        }
    }

    /** 一次拖拽的落点：目标窗口 + 目标文件夹 key。 */
    record DropTarget(FileExplorerController controller, String key) {
    }
}
