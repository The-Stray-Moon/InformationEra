package cc.sighs.informationera.client;

import cc.sighs.informationera.InformationEraNeoForge121;
import cc.sighs.informationera.client.compat.RecipeViewerRegistry;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.lwjgl.glfw.GLFW;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 容器槽位与磁盘之间的两种快捷交互。
 *
 * <h2>Alt + 左键：把槽位物品存入磁盘</h2>
 * 点击普通槽位时，物品默认在光标与槽位之间移动；按住 Alt 则改为存入磁盘，
 * 存入目标由 {@link DiskClient#resolveTargetFolder} 决议：
 * 显式传入 &gt; 聚焦的资源管理器窗口当前文件夹 &gt; 当前磁盘根目录。
 * 也就是说「没打开资源管理器就存进根目录」这条规则在这里落地。
 *
 * <p>按住 Alt 和左键不放、把鼠标划过同一容器界面里的其它有物品槽位时，会逐槽
 * 发送同样的权威存入请求；同一手势内同一个槽位只请求一次，空槽、不可拾取槽位、
 * JEI/EMI 图标列表和桌面窗口覆盖的区域都会跳过。松开左键、松开 Alt、切换或关闭
 * Screen 后手势立即结束，下一次划动必须重新按下才会开始。
 *
 * <h2>从资源管理器拖到槽位：取出物品</h2>
 * 拖拽落点判定在 {@link FileExplorerWindow} 的跨窗口拖拽流程里，这里只提供
 * 「把屏幕坐标映射到某个容器槽位」的能力，供其调用。落点被任一桌面窗口、任务栏或
 * 模态遮罩覆盖时返回 null，窗口内的原生事件也由资源管理器消费，不会穿透到槽位；
 * 真正的槽位规则、同源储存、容量与 ACL 仍由服务端重新校验。
 *
 * <h2>carried 单击或拖到资源管理器：存入文件夹</h2>
 * 原版 pickup 到 carried 后，{@link FileExplorerController} 的捕获阶段 click/mouseup 监听
 * 按 {@link CarriedDepositClient} 解析目标文件夹并发送 {@code DEPOSIT_CARRIED}；不经过
 * 物品栏中转。mouseup 分支让「从真实槽位按住拖到文件夹再松开」与单击存入走同一套判定。
 */
@EventBusSubscriber(modid = InformationEraNeoForge121.MOD_ID, value = Dist.CLIENT)
public final class ContainerSlotInterop {

    /**
     * 当前划存手势所在的界面；null 表示没有有效手势。
     *
     * <p>手势只在「按下第一个合格槽位」时建立，并且限定在同一个 Screen 与菜单上。
     * 这样普通 Alt 单击仍然只存一次，拖拽事件也不会在松开之后继续存物品。
     */
    private static AbstractContainerScreen<?> gestureScreen;
    private static AbstractContainerMenu gestureMenu;
    /** 本手势已经发过请求的槽位下标，防止来回划动重复扣物。 */
    private static final Set<Integer> gestureSlots = new HashSet<>();
    /**
     * 通过 Screen 按键事件看到的 Alt 状态。
     *
     * <p>GLFW 的物理按键查询是真实玩家的主判据；这个状态让同一套输入链路的
     * 脚本按键（ScreenEvent.KeyPressed/Released）也能被识别，并负责在松开 Alt 时
     * 立刻结束手势。两者任一为按下都算 Alt 按住。
     */
    private static boolean altHeldByEvent;

    private ContainerSlotInterop() {
    }

    /**
     * 拦截 Alt + 左键的槽位点击，并在这里开始一次可能的连续划存手势。
     *
     * <p>用可取消的 Pre 事件，在槽位真正处理点击之前把它变成「存入磁盘」，
     * 因此不会与 Shift 快速移动、右键分堆等原版语义冲突。只有第一个槽位合格
     * 才建立手势；在空白、JEI 图标或桌面窗口上按下不会启动后续划存。
     */
    @SubscribeEvent
    public static void onMousePressed(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return;
        }
        if (!isAltDown()) {
            return;
        }
        if (!(event.getScreen() instanceof AbstractContainerScreen<?> screen)) {
            return;
        }
        if (Minecraft.getInstance().screen != screen) {
            return;
        }
        // 桌面窗口/任务栏/模态遮罩与配方浏览器图标列表会消费这次点击，不能穿透到槽位。
        if (DesktopScreenGate.isPointerOverDesktop(event.getMouseX(), event.getMouseY())
                || !RecipeViewerRegistry.hoveredItem().isEmpty()) {
            return;
        }
        Slot slot = slotAt(screen, event.getMouseX(), event.getMouseY());
        if (!canDeposit(slot)) {
            return;
        }
        // 新的按下就是新的手势；上一次手势若因事件丢失没有结束，这里一并复位。
        resetGesture();
        gestureScreen = screen;
        gestureMenu = screen.getMenu();
        depositSlot(screen, slot);
        // 取消原版点击：物品不应该在光标上出现。
        event.setCanceled(true);
    }

    /**
     * 按住 Alt + 左键划过槽位时逐槽存入。
     *
     * <p>事件坐标用于重新做命中测试，不依赖 {@code hoveredSlot} 的上一帧缓存。
     * 只有手势仍然有效、Alt 仍按住、指针没有落在桌面窗口/任务栏/配方浏览器上时
     * 才处理；同一槽位在本手势内只会发送一次请求。有效手势期间取消原版拖拽，
     * 避免 carried 物品被拖拽逻辑分到沿途槽位。
     */
    @SubscribeEvent
    public static void onMouseDragged(ScreenEvent.MouseDragged.Pre event) {
        if (gestureScreen == null) {
            return;
        }
        if (event.getScreen() != gestureScreen) {
            resetGesture();
            return;
        }
        if (event.getMouseButton() != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return;
        }
        if (!isAltDown()) {
            resetGesture();
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != gestureScreen || mc.player == null || gestureMenu != gestureScreen.getMenu()) {
            resetGesture();
            return;
        }
        double mouseX = event.getMouseX();
        double mouseY = event.getMouseY();
        // 桌面窗口/任务栏/模态遮罩以及配方浏览器的图标列表优先消费输入，
        // 不能把鼠标下面恰好存在的槽位当成划存目标。
        if (DesktopScreenGate.isPointerOverDesktop(mouseX, mouseY)
                || !RecipeViewerRegistry.hoveredItem().isEmpty()) {
            return;
        }
        Slot slot = slotAt(gestureScreen, mouseX, mouseY);
        if (slot != null) {
            depositSlot(gestureScreen, slot);
        }
        // 手势有效时由本模组接管左键拖动，避免原版把 carried 物品铺到槽位里。
        event.setCanceled(true);
    }

    /** 松开左键即结束手势；Alt 仍按住也不应继续存物品。 */
    @SubscribeEvent
    public static void onMouseReleased(ScreenEvent.MouseButtonReleased.Pre event) {
        if (event.getButton() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            resetGesture();
        }
    }

    @SubscribeEvent
    public static void onKeyPressed(ScreenEvent.KeyPressed.Pre event) {
        if (isAltKey(event.getKeyCode())) {
            altHeldByEvent = true;
        }
    }

    /** 松开 Alt 立即复位，下一次鼠标移动不会继续沿用旧手势。 */
    @SubscribeEvent
    public static void onKeyReleased(ScreenEvent.KeyReleased.Pre event) {
        if (isAltKey(event.getKeyCode())) {
            altHeldByEvent = false;
            resetGesture();
        }
    }

    /** 切换/关闭界面时复位，防止新界面继承旧手势和漏掉的 Alt 释放事件。 */
    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        altHeldByEvent = false;
        resetGesture();
    }

    @SubscribeEvent
    public static void onScreenClosing(ScreenEvent.Closing event) {
        altHeldByEvent = false;
        resetGesture();
    }

    /** 窗口失焦或界面被 tick 替换时兜底复位；输入事件丢失也不会留着手势。 */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (gestureScreen == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != gestureScreen || mc.player == null || !mc.isWindowActive()) {
            altHeldByEvent = false;
            resetGesture();
            return;
        }
        if (!isAltDown()) {
            resetGesture();
        }
    }

    /** Alt 是否按下。AUI 的 Operation 不提供修饰键查询，直接问 GLFW 并合并脚本按键状态。 */
    static boolean isAltDown() {
        if (altHeldByEvent) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.getWindow() == null) {
            return false;
        }
        long handle = mc.getWindow().getWindow();
        return GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_LEFT_ALT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_RIGHT_ALT) == GLFW.GLFW_PRESS;
    }

    private static boolean isAltKey(int keyCode) {
        return keyCode == GLFW.GLFW_KEY_LEFT_ALT || keyCode == GLFW.GLFW_KEY_RIGHT_ALT;
    }

    static boolean isControlDown() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getWindow() == null) {
            return false;
        }
        long handle = mc.getWindow().getWindow();
        return GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS;
    }

    /**
     * 把 MC 的 GUI 坐标映射到当前容器屏的槽位；没命中返回 null。
     * 供跨窗口拖拽的落点判定使用。
     */
    public static Slot slotAt(double guiX, double guiY) {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.screen instanceof AbstractContainerScreen<?> screen)) {
            return null;
        }
        // 桌面窗口/任务栏/模态遮罩盖住的区域不能穿透到底下的槽位。
        if (DesktopScreenGate.isPointerOverDesktop(guiX, guiY)) {
            return null;
        }
        // 拖拽落点沿用原来的 1px 容差，免得边界上比旧版更难命中。
        return slotAt(screen, guiX, guiY, 1.0);
    }

    /** 某个容器屏内、GUI 坐标下的真实槽位；不含 fake/停用槽位。 */
    private static Slot slotAt(AbstractContainerScreen<?> screen, double guiX, double guiY) {
        return slotAt(screen, guiX, guiY, 0.0);
    }

    private static Slot slotAt(AbstractContainerScreen<?> screen, double guiX, double guiY,
                               double tolerance) {
        AbstractContainerMenu menu = screen.getMenu();
        int left = screen.getGuiLeft();
        int top = screen.getGuiTop();
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.getSlot(i);
            if (!slot.isActive() || slot.isFake()) {
                continue;
            }
            // 槽位坐标是屏幕内相对坐标，需要加上界面的左上偏移。
            double x = guiX - left - slot.x;
            double y = guiY - top - slot.y;
            if (x >= -tolerance && x < 16 + tolerance
                    && y >= -tolerance && y < 16 + tolerance) {
                return slot;
            }
        }
        return null;
    }

    /** 是否正停在某个容器屏上（用于判断「拖到槽位」是否成立）。 */
    public static boolean onContainerScreen() {
        return Minecraft.getInstance().screen instanceof AbstractContainerScreen<?>;
    }

    /** 与 Alt 单击相同的单槽存入资格；任一条件不满足就跳过并保持手势继续。 */
    private static boolean canDeposit(Slot slot) {
        Minecraft mc = Minecraft.getInstance();
        return slot != null && mc.player != null && slot.isActive() && !slot.isFake()
                && slot.hasItem() && slot.mayPickup(mc.player)
                && ItemStacks.keyOf(slot.getItem(), registries()) != null;
    }

    private static void depositSlot(AbstractContainerScreen<?> screen, Slot slot) {
        if (gestureScreen != screen || gestureMenu != screen.getMenu() || !canDeposit(slot)) {
            return;
        }
        // 同一手势内同一个 Slot 只请求一次；标记在发送前完成，避免异步状态回来之前
        // 来回划动重复扣物。
        if (!gestureSlots.add(slot.index)) {
            return;
        }
        ItemStack stack = slot.getItem();
        ItemKey key = ItemStacks.keyOf(stack, registries());
        if (key == null) {
            return;
        }
        // 槽位索引使用菜单内的全局下标，服务端据此重新读取真实物品与数量。
        // 显示名一并带上：物品的本地化名只有客户端知道。
        String displayName = stack.getHoverName().getString();
        DiskClient.deposit(null, List.of(slot.index), List.of(displayName));
    }

    private static void resetGesture() {
        gestureScreen = null;
        gestureMenu = null;
        gestureSlots.clear();
    }

    private static net.minecraft.core.HolderLookup.Provider registries() {
        return DiskClient.registryProvider();
    }
}
