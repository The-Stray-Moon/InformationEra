package cc.sighs.informationera.mixin;

import cc.sighs.informationera.client.FloatingItemOverlay;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 把原版容器界面的浮动物品绘制交给 {@link FloatingItemOverlay}，在 AUI 桌面之后重画。
 *
 * <p>只取消 {@code renderFloatingItem}，不碰槽位物品、背景、tooltip 或原版点击逻辑。
 */
@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenFloatingItemMixin {

    @Shadow
    private ItemStack draggingItem;

    @Inject(method = "render", at = @At("HEAD"))
    private void informationera$beginFloatingItems(GuiGraphics graphics, int mouseX, int mouseY,
                                                   float partialTick, CallbackInfo callback) {
        FloatingItemOverlay.beginFrame();
    }

    @Inject(method = "renderFloatingItem", at = @At("HEAD"), cancellable = true)
    private void informationera$deferFloatingItem(GuiGraphics graphics, ItemStack stack,
                                                  int x, int y, String overlay,
                                                  CallbackInfo callback) {
        AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;
        if (!FloatingItemOverlay.shouldDefer(screen)) {
            return;
        }
        FloatingItemOverlay.defer(stack, x, y, overlay, draggingItem != null && !draggingItem.isEmpty());
        callback.cancel();
    }
}
