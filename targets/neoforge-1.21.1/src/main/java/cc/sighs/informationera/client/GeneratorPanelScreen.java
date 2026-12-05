package cc.sighs.informationera.client;

import com.sighs.apricityui.screen.ApricityScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * 储存发生器管理面板的真实 Minecraft Screen。
 *
 * <p>生命周期完全遵循原版 {@link net.minecraft.client.gui.screens.Screen}：由
 * {@link GeneratorPanelClient} 通过 {@link Minecraft#setScreen} 打开，ESC/关闭按钮走
 * {@link #onClose()}，替换界面或离开世界走 {@link #removed()}。AUI 只承担内容渲染：
 * {@link ApricityScreen} 负责创建/绘制模板文档，文档的存活时间跟随本 Screen，而不是
 * 挂在世界上的常驻 Overlay。
 */
final class GeneratorPanelScreen extends ApricityScreen {

    private static final String TEMPLATE = "screens/storage-generator.html";

    private final BlockPos pos;
    private boolean mounted;

    GeneratorPanelScreen(BlockPos pos) {
        super(TEMPLATE);
        this.pos = pos.immutable();
        // 面板需要持续接收服务端状态；单人世界暂停会冻结集成服务器，状态包就回不来。
        // 服务端权限与网络校验始终独立执行，不依赖本界面是否可见。
        setPauseGame(false);
        // 面板自带全屏遮罩，不使用原版菜单背景（避免暂停模糊和双重背景）。
        setShowDefaultBackground(false);
    }

    BlockPos pos() {
        return pos;
    }

    @Override
    protected void init() {
        super.init();
        if (getLinkedDocument() == null) {
            return;
        }
        if (!mounted) {
            mounted = true;
            GeneratorPanelWindowController.attach(this, getLinkedDocument());
        } else {
            GeneratorPanelWindowController.onResize();
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // ESC 属于 Screen 语义：文档是否持有焦点都必须关闭整个界面。
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (Minecraft.getInstance().screen == this) {
                onClose();
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void removed() {
        // 无论关闭、切界面还是离开世界，都在这里退回客户端通道并恢复被挂起的 Overlay。
        GeneratorPanelClient.onScreenClosed(this);
        GeneratorPanelWindowController.detach();
        super.removed();
    }

    @Override
    public Component getTitle() {
        return Component.translatable("informationera.generator.title");
    }
}
