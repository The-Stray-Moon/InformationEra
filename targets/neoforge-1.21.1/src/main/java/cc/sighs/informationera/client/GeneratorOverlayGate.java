package cc.sighs.informationera.client;

import com.sighs.apricityui.init.Document;

import java.util.ArrayList;
import java.util.List;

/**
 * 在发生器 Screen 打开期间挂起 AUI 常驻 Overlay（资源管理器窗口、任务栏、设置/规则窗口）。
 *
 * <p>AUI 的 {@code reloadPersistent} 文档在任意原版 Screen 上仍会被
 * {@code Base.drawPersistentScreenDocuments} 画在 Screen 内容之上，并继续参与全局鼠标/键盘
 * 命中；不挂起的话，底层资源管理器窗口会盖住面板或抢走点击。这里只是临时把持久渲染与
 * 自动渲染两个开关关掉，关闭面板时逐项恢复原值，不改动窗口自身的状态、目录或标签页。
 *
 * <p>储存是 <b>identity</b> 级的：同一个 Document 只登记一次，只有面板的文档永远不挂起。
 */
final class GeneratorOverlayGate {

    private record Suspended(Document document, boolean persistent, boolean manual) {
    }

    private static final List<Suspended> suspended = new ArrayList<>();

    private GeneratorOverlayGate() {
    }

    /** 挂起所有会画到 Screen 之上的常驻文档；可重复调用，用于补挂运行期新建的 Overlay。 */
    static void suspend(Document keep) {
        for (Document document : new ArrayList<>(Document.getAll())) {
            if (document == null || document == keep || document.inWorld
                    || document.isDisposed() || !document.isReloadPersistent()
                    || DesktopScreenGate.isDesktopDocument(document)) {
                // 桌面文档由 DesktopScreenGate 按容器界面统一停绘/停收输入；
                // 这里再挂起会让两层恢复顺序互相覆盖。
                continue;
            }
            suspended.add(new Suspended(document, document.isReloadPersistent(),
                    document.isManuallyRendered()));
            document.setReloadPersistent(false);
            document.setManuallyRendered(true);
        }
    }

    /** 恢复所有被挂起文档打开前的渲染开关。已销毁的文档直接跳过。 */
    static void restore() {
        for (Suspended entry : suspended) {
            if (entry.document().isDisposed()) {
                continue;
            }
            entry.document().setReloadPersistent(entry.persistent());
            entry.document().setManuallyRendered(entry.manual());
        }
        suspended.clear();
    }
}
