package cc.sighs.informationera.client;

import cc.sighs.informationera.InformationEraNeoForge121;
import com.sighs.apricityui.screen.ApricityContainerScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;

import java.util.ArrayList;
import java.util.List;

/**
 * 把容器界面里的浮动物品（carried、拆分中的堆叠、quick-craft、snapback）推迟到 AUI 桌面之后绘制。
 *
 * <p>AUI 的常驻窗口在 {@link ScreenEvent.Render.Post} 里盖在原版容器界面之上；原版
 * {@code AbstractContainerScreen.renderFloatingItem} 在 Screen 自身渲染时就画完了，于是
 * 光标上的 carried 会被资源管理器窗口遮住，而普通槽位物品本来就应该在窗口下面。
 *
 * <p>Mixin 在 {@code renderFloatingItem} 的 HEAD 取消原绘制，把物品与真实 GUI 坐标记下来；
 * 本类在 {@code Render.Post} 的最低优先级、也就是 AUI 之后，用足够高的 Z 只画一次。这样
 * 不存在“原版画一份、上面再画一份”的双影；普通槽位物品不进入这个列表，仍然留在窗口下。
 *
 * <p>只在桌面可见（真正的原版 {@link AbstractContainerScreen}）时接管；离开容器、AUI
 * 自绘的 {@link ApricityContainerScreen} 和普通 Screen 都保持原版绘制。
 */
@EventBusSubscriber(modid = InformationEraNeoForge121.MOD_ID, value = Dist.CLIENT)
public final class FloatingItemOverlay {

    /** 高于 AUI 文档的平面层（1 + 文档序号 × 251.25），并留在 GUI 远平面之内。 */
    private static final float OVERLAY_Z = 5000.0F;

    private record Deferred(ItemStack stack, int x, int y, String overlay, boolean dragging) {
    }

    private static final List<Deferred> deferred = new ArrayList<>();

    private FloatingItemOverlay() {
    }

    /** 每个容器界面 render 的 HEAD 调用一次，开始收集本帧的浮动物品。 */
    public static void beginFrame() {
        deferred.clear();
    }

    /** 当前界面是否把浮动物品交给本类在 AUI 之后绘制。 */
    public static boolean shouldDefer(AbstractContainerScreen<?> screen) {
        if (screen instanceof WorkbenchScreen workbench && workbench.isDiskPopupOpen()) {
            // 下拉列表打开时把 carried 交给原版先画，避免物品盖住列表。
            return false;
        }
        return screen != null
                && (DesktopScreenGate.isVisible() || screen instanceof WorkbenchScreen)
                && !(screen instanceof ApricityContainerScreen);
    }

    /** 记下一次原版浮动物品绘制；坐标是相对容器界面左上角的 GUI 坐标。 */
    public static void defer(ItemStack stack, int x, int y, String overlay, boolean dragging) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        deferred.add(new Deferred(stack.copy(), x, y, overlay, dragging));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onScreenRenderPost(ScreenEvent.Render.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (deferred.isEmpty()) {
            return;
        }
        if (event.getScreen() != mc.screen
                || !(event.getScreen() instanceof AbstractContainerScreen<?> screen)
                || !shouldDefer(screen)) {
            deferred.clear();
            return;
        }
        GuiGraphics graphics = event.getGuiGraphics();
        int guiLeft = screen.getGuiLeft();
        int guiTop = screen.getGuiTop();
        graphics.pose().pushPose();
        try {
            graphics.pose().translate(0.0F, 0.0F, OVERLAY_Z);
            for (Deferred item : deferred) {
                int x = guiLeft + item.x();
                int y = guiTop + item.y();
                graphics.renderItem(item.stack(), x, y);
                Font font = IClientItemExtensions.of(item.stack())
                        .getFont(item.stack(), IClientItemExtensions.FontContext.ITEM_COUNT);
                graphics.renderItemDecorations(font == null ? mc.font : font, item.stack(),
                        x, y - (item.dragging() ? 8 : 0), item.overlay());
            }
        } finally {
            graphics.pose().popPose();
            // 每个渲染帧只画一次，避免半透明物品/数量文字叠加成双影。
            deferred.clear();
        }
    }
}
