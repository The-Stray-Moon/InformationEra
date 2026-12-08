package cc.sighs.informationera.client;

import cc.sighs.informationera.InformationEraNeoForge121;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** 客户端每 tick 检查按键（游戏事件总线，仅物理客户端）。 */
@EventBusSubscriber(modid = InformationEraNeoForge121.MOD_ID, value = Dist.CLIENT)
public final class InformationEraClientTick {

    private InformationEraClientTick() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        FileExplorerTrigger.tick();
        DesktopScreenGate.tick();
        WorkbenchClient.tick();
        // 一切交互只在世界里生效：主菜单/创建世界界面上没有可操作的磁盘。
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            // 离开世界时把窗口收掉，否则会悬在标题界面上。
            if (FileExplorerWindow.windowCount() > 0) {
                FileExplorerWindow.closeAll();
            }
            PathRulesController.close();
            StartMenuController.close();
            SettingsWindowController.close();
            GuideWindowController.close();
            DiskSettingsWindowController.close();
            ShareWindowController.close();
            GeneratorPanelClient.close();
            // 兜底：任何未来接入窗口服务的窗口也不会悬在标题界面上。
            DesktopWindowManager.closeAllNow();
            // 丢弃标题界面上积压的按键，避免进世界后突然触发。
            drainKeyQueues(InformationEraClientEvents.OPEN_FILE_EXPLORER,
                    InformationEraClientEvents.VIEW_RECIPES,
                    InformationEraClientEvents.VIEW_USES,
                    InformationEraClientEvents.SEARCH_ITEM);
            return;
        }
        if (!DesktopScreenGate.isVisible()) {
            // 没有容器界面：桌面停绘/停收输入，也不处理任何隐藏窗口的快捷键。
            drainKeyQueues(InformationEraClientEvents.OPEN_FILE_EXPLORER,
                    InformationEraClientEvents.VIEW_RECIPES,
                    InformationEraClientEvents.VIEW_USES,
                    InformationEraClientEvents.SEARCH_ITEM);
            pollDriveState();
            return;
        }
        FileExplorerWindow.dragTick();
        FileExplorerWindow.tabDragTick();
        FileExplorerWindow.tooltipTick();
        PathRulesController.tick();
        SettingsWindowController.tick();
        GuideWindowController.tick();
        DiskSettingsWindowController.tick();
        ShareWindowController.tick();
        GeneratorPanelWindowController.tick();
        pollDriveState();
        while (InformationEraClientEvents.OPEN_FILE_EXPLORER.consumeClick()) {
            FileExplorerWindow.open();
        }
        while (InformationEraClientEvents.VIEW_RECIPES.consumeClick()) {
            viewSelectedItem(false);
        }
        while (InformationEraClientEvents.VIEW_USES.consumeClick()) {
            viewSelectedItem(true);
        }
        while (InformationEraClientEvents.SEARCH_ITEM.consumeClick()) {
            searchCurrentItem();
        }
    }

    private static int drivePollTimer;

    /**
     * 资源管理器/开始菜单打开时周期性拉一次设备+磁盘状态。
     *
     * <p>背包内容可能被拾取升级、管道或玩家自己的背包界面改动；客户端没有对应的推送事件，
     * 定时 STATUS 让镜像跟真实背包保持一致。服务端把 STATUS 标记为只读，不会反复写盘。
     */
    private static void pollDriveState() {
        if (++drivePollTimer < 20) {
            return;
        }
        drivePollTimer = 0;
        // 轻量刷新只带设备与背包列表，不重传储存卡正文；没有窗口时也能及时看到新背包。
        DiskClient.requestDrives();
    }

    /**
     * 有 Screen 打开时原版不会处理 key mapping 的点击队列，所以这些快捷键额外在
     * Screen 按键事件里处理。资源管理器是 Overlay，下面可能压着容器界面；JEI/EMI 的
     * 配方页本身也是 Screen，两条路径都必须覆盖。screen 为 null 时仍由
     * {@link #onClientTick} 的 key mapping 队列处理，不会和这里重复。
     *
     * <p>该事件同时接收首次按下和长按重复，用短时间窗口压掉重复，避免按住时反复开界面。
     */
    @SubscribeEvent
    public static void onScreenKeyPressed(ScreenEvent.KeyPressed.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !DesktopScreenGate.isVisible()) {
            return;
        }
        InputConstants.Key key = InputConstants.getKey(event.getKeyCode(), event.getScanCode());
        if (InformationEraClientEvents.VIEW_RECIPES.isActiveAndMatches(key)) {
            if (acceptShortcut(event.getKeyCode()) && viewSelectedItem(false)) {
                event.setCanceled(true);
            }
        } else if (InformationEraClientEvents.VIEW_USES.isActiveAndMatches(key)) {
            if (acceptShortcut(event.getKeyCode()) && viewSelectedItem(true)) {
                event.setCanceled(true);
            }
        } else if (InformationEraClientEvents.SEARCH_ITEM.isActiveAndMatches(key)) {
            if (acceptShortcut(event.getKeyCode()) && searchCurrentItem()) {
                event.setCanceled(true);
            }
        }
    }

    private static int lastShortcutKey = Integer.MIN_VALUE;
    private static long lastShortcutAt;

    private static boolean acceptShortcut(int keyCode) {
        long now = System.currentTimeMillis();
        if (keyCode == lastShortcutKey && now - lastShortcutAt < 500L) {
            return false;
        }
        lastShortcutKey = keyCode;
        lastShortcutAt = now;
        return true;
    }

    /** 配方/用途快捷键只作用于当前显示的资源管理器里恰好选中的一个物品文件。 */
    private static boolean viewSelectedItem(boolean uses) {
        FileExplorerController controller = showingExplorer();
        if (controller == null) {
            return false;
        }
        ItemStack stack = controller.selectedItemStack();
        if (stack.isEmpty()) {
            return false;
        }
        if (uses) {
            ExplorerRecipeViewerActions.showUses(stack);
        } else {
            ExplorerRecipeViewerActions.showRecipes(stack);
        }
        return true;
    }

    /**
     * 搜索快捷键优先取 JEI/EMI 页面里鼠标下的物品；没有浏览器悬停项时退回资源管理器
     * 当前选中的物品。两种来源都没有就保持 no-op。
     */
    private static boolean searchCurrentItem() {
        ItemStack stack = ExplorerRecipeViewerActions.hoveredItem();
        if (stack.isEmpty()) {
            FileExplorerController controller = showingExplorer();
            if (controller != null) {
                stack = controller.selectedItemStack();
            }
        }
        if (stack.isEmpty()) {
            return false;
        }
        ExplorerRecipeViewerActions.searchInExplorer(stack);
        return true;
    }

    private static FileExplorerController showingExplorer() {
        FileExplorerController controller = FileExplorerWindow.focused();
        return controller != null && controller.isOpen() && !controller.isMinimized() ? controller : null;
    }

    private static void drainKeyQueues(net.minecraft.client.KeyMapping... mappings) {
        for (net.minecraft.client.KeyMapping mapping : mappings) {
            while (mapping.consumeClick()) {
                // 故意忽略。
            }
        }
    }
}
