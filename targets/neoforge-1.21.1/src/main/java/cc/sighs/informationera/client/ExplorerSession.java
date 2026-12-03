package cc.sighs.informationera.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 文件资源管理器的全局会话状态：剪贴板与撤销/重做栈。
 * 与真实的 Windows 资源管理器一致，这些状态跨窗口共享。
 */
public final class ExplorerSession {

    /** 剪贴板条目：sourceFolderKey 非空表示剪切，null 表示复制。 */
    public record ClipItem(String sourceFolderKey, VirtualFileSystem.Entry entry) {
    }

    public static final List<ClipItem> clipboard = new ArrayList<>();
    public static boolean clipboardCut = false;

    public static final Deque<Runnable> undoStack = new ArrayDeque<>();
    public static final Deque<Runnable> redoStack = new ArrayDeque<>();

    /** 全局前进/后退栈（跨窗口共享）。 */
    public static final Deque<String> globalBackStack = new ArrayDeque<>();
    public static final Deque<String> globalForwardStack = new ArrayDeque<>();

    private ExplorerSession() {
    }

    public static void clearClipboard() {
        clipboard.clear();
        clipboardCut = false;
    }

    /**
     * 权威视图刷新后重建剪贴板条目。
     *
     * <p>资源管理器在切换磁盘（尤其共享盘挂载）时会整体替换视图；直接清空剪贴板会让
     * 跨盘剪切在切换目标盘的瞬间失效。这里改为按稳定 id 重新绑定当前条目，并丢弃
     * 源文件夹或节点已不存在的陈旧项。服务端票据仍会独立校验文件/数量/身份。
     */
    public static void refreshClipboard(VirtualFileSystem fs) {
        if (clipboard.isEmpty() || fs == null) {
            return;
        }
        List<ClipItem> refreshed = new ArrayList<>();
        for (ClipItem item : clipboard) {
            if (item.sourceFolderKey() != null && fs.folder(item.sourceFolderKey()) == null) {
                continue;
            }
            VirtualFileSystem.Entry entry = fs.entryById(item.entry().id);
            if (entry == null) {
                continue;
            }
            refreshed.add(new ClipItem(item.sourceFolderKey(), entry));
        }
        clipboard.clear();
        clipboard.addAll(refreshed);
        if (clipboard.isEmpty()) {
            clipboardCut = false;
        }
    }
}
