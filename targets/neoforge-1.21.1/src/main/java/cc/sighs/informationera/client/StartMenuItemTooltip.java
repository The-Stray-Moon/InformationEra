package cc.sighs.informationera.client;

import cc.sighs.informationera.InformationEraNeoForge121;
import com.sighs.apricityui.client.Client;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Position;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

/**
 * 开始菜单里悬停物品时显示的原版提示框。
 *
 * <p>开始菜单的背包是自绘的 {@code <item>} 网格，AUI 不会给它附带原版 tooltip；
 * 这里复用 {@link ExplorerItemTooltip#drawStackTooltip}，把组件、磁盘/芯片身份、耐久、
 * 附魔等原版信息完整画出来。只对 {@code .fe-start-slot.fe-start-tip} 生效——被槽位
 * 判定为不可交互的物品根本没有这个 class，也没有 {@code <item>}，因此不会出现提示。
 */
@EventBusSubscriber(modid = InformationEraNeoForge121.MOD_ID, value = Dist.CLIENT)
public final class StartMenuItemTooltip {

    private static Element slot;
    private static ItemStack stack = ItemStack.EMPTY;

    private StartMenuItemTooltip() {
    }

    static void show(Element element, ItemStack itemStack) {
        if (element == null || itemStack == null || itemStack.isEmpty()) {
            hide(element);
            return;
        }
        slot = element;
        stack = itemStack.copy();
    }

    static void hide(Element element) {
        if (slot == null || element == null || element == slot) {
            slot = null;
            stack = ItemStack.EMPTY;
        }
    }

    private static boolean stillHovered() {
        if (!StartMenuController.isOpen() || slot == null || !slot.isConnected()
                || stack.isEmpty() || !StartMenuController.isHovered(slot)) {
            return false;
        }
        Document document = FileExplorerTrigger.getDocument();
        return document != null && document.isActive();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderHud(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!DesktopScreenGate.isVisible()) {
            hide(null);
            return;
        }
        if (mc.screen != null) {
            return;
        }
        render(event.getGuiGraphics(), mc);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderScreen(ScreenEvent.Render.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!DesktopScreenGate.isVisible()) {
            hide(null);
            return;
        }
        if (mc.screen == null || event.getScreen() != mc.screen) {
            return;
        }
        render(event.getGuiGraphics(), mc);
    }

    private static void render(GuiGraphics graphics, Minecraft mc) {
        if (!stillHovered()) {
            hide(null);
            return;
        }
        Position mouse = Client.getMousePosition();
        if (mouse == null) {
            return;
        }
        ExplorerItemTooltip.drawStackTooltip(graphics, mc, stack, null, mouse);
    }
}
