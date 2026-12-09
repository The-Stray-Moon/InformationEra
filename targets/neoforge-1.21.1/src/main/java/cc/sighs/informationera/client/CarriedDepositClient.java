package cc.sighs.informationera.client;

import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.util.ItemStacks;
import com.sighs.apricityui.init.Element;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * 原版 pickup 到 carried 后，单击或拖到资源管理器文件夹直接入库。
 *
 * <p>只在真正的容器界面（桌面可见）里生效。落点必须是资源管理器里真实的文件夹行、
 * 面包屑文件夹或内容区空白；工具栏、标签页、文件行、弹窗和任务栏保持原行为。客户端
 * 只发送落点处看到的 item/组件/数量与菜单 id，服务端会重新读取权威 carried；短时间内的
 * 重复操作在客户端先吞掉，服务端仍会以空 carried 拒绝重放。
 */
final class CarriedDepositClient {

    private static final long DUPLICATE_WINDOW_MS = 400L;

    private static int lastMenuId = -1;
    private static ItemKey lastKey;
    private static int lastCount;
    private static long lastSentAt;

    private CarriedDepositClient() {
    }

    /** 当前是否真的有一堆物品被原版拾取到光标上。 */
    static boolean hasCarried() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !DesktopScreenGate.isVisible()
                || !(mc.screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>)) {
            return false;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        return menu != null && !menu.getCarried().isEmpty();
    }

    /**
     * 解析点击位置对应的目标文件夹；不是明确的文件夹目标时返回 null，让窗口保持原行为。
     */
    static String folderAt(FileExplorerController controller, Element hit) {
        if (controller == null || hit == null) {
            return null;
        }
        Element folderElement = hit.closest("[data-path]");
        if (folderElement == null) {
            folderElement = hit.closest(".fe-crumb[data-key]");
        }
        if (folderElement != null) {
            String key = folderElement.getAttribute("data-path");
            if (key == null) {
                key = folderElement.getAttribute("data-key");
            }
            return controller.validDepositFolder(key);
        }
        // 内容区空白：存进当前文件夹。文件行、表头、分组头和任何控件都不算空白。
        if (hit.closest(".fe-content") != null
                && hit.closest(".fe-item") == null
                && hit.closest(".fe-group-header") == null
                && hit.closest("thead") == null
                && hit.closest("th") == null
                && hit.closest("button") == null
                && hit.closest("input") == null
                && hit.closest("select") == null
                && hit.closest("label") == null) {
            return controller.validDepositFolder(controller.currentKey());
        }
        return null;
    }

    /** 发送一次入库；返回是否真的发出了请求。 */
    static boolean deposit(FileExplorerController controller, String folderId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return false;
        }
        AbstractContainerMenu menu = mc.player.containerMenu;
        if (menu == null) {
            return false;
        }
        ItemStack carried = menu.getCarried();
        if (carried.isEmpty()) {
            return false;
        }
        ItemKey key = ItemStacks.keyOf(carried, DiskClient.registryProvider());
        if (key == null) {
            return false;
        }
        int count = carried.getCount();
        long now = System.currentTimeMillis();
        if (menu.containerId == lastMenuId && key.equals(lastKey) && count == lastCount
                && now - lastSentAt <= DUPLICATE_WINDOW_MS) {
            return false;
        }
        lastMenuId = menu.containerId;
        lastKey = key;
        lastCount = count;
        lastSentAt = now;
        String displayName = carried.getHoverName().getString();
        DiskClient.depositCarried(folderId, key, count, displayName, menu.containerId);
        if (controller != null) {
            controller.showTransientStatus(FileExplorerText.t(
                    "informationera.msg.depositing", displayName));
        }
        return true;
    }
}
