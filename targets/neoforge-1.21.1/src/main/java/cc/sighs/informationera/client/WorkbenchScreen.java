package cc.sighs.informationera.client;

import cc.sighs.informationera.client.compat.RecipeViewerRegistry;
import cc.sighs.informationera.net.WorkbenchRequestType;
import cc.sighs.informationera.net.WorkbenchStatePacket;
import cc.sighs.informationera.server.workbench.WorkbenchBatchMath;
import cc.sighs.informationera.server.workbench.WorkbenchDiskChoice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Position;
import com.sighs.apricityui.parser.Color;
import com.sighs.apricityui.render.Base;
import com.sighs.apricityui.render.Mask;
import com.sighs.apricityui.render.PoseMatrices;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.ResultSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.ContainerScreenEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 内建工作台的真实界面：仍是原版 {@link CraftingScreen} 子类与真实 {@link CraftingMenu}，
 * 但不再绘制原版工作台底图、标题、槽框或配方书按钮；所有可见内容由 AUI 的 t01-ore 窗口
 * 绘制成一个整体（3×3、结果槽、36 格、供料盘、批次与合成按钮）。
 *
 * <p>槽位点击、拖动、拆分、快速移动、悬停与配方书仍走原版容器逻辑：原生槽位的位置由
 * 窗口布局换算，AUI 只画槽框/面板/控件。AUI 文档在槽位物品之后绘制，因此面板与下拉
 * 弹层不会被物品盖住；槽位物品、悬浮提示和 carried 物品在 AUI 之后按原版语义重绘。
 */
final class WorkbenchScreen extends CraftingScreen {

    private static final String TEMPLATE = "screens/workbench.html";
    private static final String NO_RECIPE_MESSAGE = "informationera.workbench.msg.no_recipe";
    private static final long STATUS_MIN_INTERVAL_MS = 200L;
    private static final long STATUS_REFRESH_MS = 2_000L;
    private static final long CRAFT_TIMEOUT_MS = 8_000L;
    private static final int GUI_WIDTH = 176;
    private static final int GUI_HEIGHT = 205;
    private static final float OVERLAY_Z = 5000.0F;
    private static final int TOOLTIP_MAX_TEXT_WIDTH = 170;
    private static final int TOOLTIP_PADDING = 5;
    private static final int TOOLTIP_GAP = 4;

    private final Screen previousScreen;

    private Document document;
    private Element window;
    private Element titlebar;
    private Element diskSelect;
    private Element diskText;
    private Element diskPopup;
    private Element sliderValue;
    private Element sliderTrack;
    private Element sliderFill;
    private Element sliderThumb;
    private Element sliderHit;
    private Element craftButton;
    private Element readAllCheckbox;
    private Element readAllLabel;
    private Element readAllRow;
    private Element outInventoryButton;
    private Element outDiskButton;
    private Element statusLine;
    private Element arrow;
    private final List<Element> slotFrames = new ArrayList<>();
    private boolean slotsRelocated;

    private int winX;
    private int winY;
    private int winW;
    private int winH;
    private int lastWidth = -1;
    private int lastHeight = -1;
    private int lastReservedWidth = -1;
    private int lastHoveredSlot = -2;
    /** 最近一次工作台鼠标事件的 GUI 坐标；自定义提示只由这里驱动，不读真实屏外鼠标。 */
    private double tooltipMouseX = -1.0d;
    private double tooltipMouseY = -1.0d;

    private long maxBatches;
    private long selectedBatches;
    private String selectedDrive = "";
    private boolean readAllDisks = true;
    private boolean outputToDisk;
    private List<WorkbenchDiskChoice.Option> diskOptions = List.of();
    private boolean diskPopupOpen;
    private String diskOptionSignature = "";
    private boolean busy;
    private long craftSentAt;
    /** 合成回包里的结果至少保留这么久，避免紧接着的周期状态包把提示清掉。 */
    private long statusHoldUntil;
    private boolean draggingSlider;
    /** 本次左/右键按下已被 AUI 消费，释放时不能再交给原版槽位处理。 */
    private boolean auiMouseCaptured;
    private long lastStatusAt;
    private boolean statusDirty;
    private List<ItemStack> lastSlots = List.of();

    WorkbenchScreen(CraftingMenu menu, Inventory inventory, Component title, Screen previousScreen) {
        super(menu, inventory, title);
        this.previousScreen = previousScreen;
        this.selectedDrive = ExplorerPreferences.workbenchSupplyDisk();
        this.readAllDisks = ExplorerPreferences.workbenchReadAllDisks();
        this.outputToDisk = "disk".equals(ExplorerPreferences.workbenchOutputTarget());
        WorkbenchClient.registerScreen(this);
    }

    @Override
    protected void init() {
        super.init();
        removeRecipeBookButton();
        hideRecipeBook();
        relocateSlots();
        boolean created = document == null || !document.isActive();
        if (!ensureDocument()) {
            return;
        }
        if (created) {
            lastSlots = snapshotSlots();
            statusDirty = true;
            lastStatusAt = 0L;
        } else {
            document.applyViewport(false);
            layoutWindow();
        }
        updateControls();
        if (created) {
            requestStatus();
        }
    }

    @Override
    public void containerTick() {
        super.containerTick();
        hideRecipeBook();
        if (!ensureDocument()) {
            return;
        }
        layoutWindowIfNeeded();
        long now = System.currentTimeMillis();
        if (busy && now - craftSentAt > CRAFT_TIMEOUT_MS) {
            busy = false;
            setStatusText(FileExplorerText.t("informationera.workbench.msg.timeout"));
            statusHoldUntil = now + 4_000L;
            updateControls();
        }
        List<ItemStack> current = snapshotSlots();
        if (!sameSlots(current, lastSlots)) {
            lastSlots = current;
            statusDirty = true;
            statusHoldUntil = 0L;
            // 新配方/新模板是一次新的供料上下文：先让服务端自动选择真正有料的盘，
            // 不把上一份配方自动选中的 0 库存主卡固定下来；玩家随后仍可显式切换。
            selectedDrive = "";
        }
        if ((statusDirty && now - lastStatusAt >= STATUS_MIN_INTERVAL_MS)
                || now - lastStatusAt >= STATUS_REFRESH_MS) {
            statusDirty = false;
            lastStatusAt = now;
            requestStatus();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        layoutWindowIfNeeded();
        hideRecipeBook();
        // Keep the vanilla container render pipeline: JEI draws its ingredient list from
        // ContainerScreenEvent.Render.Foreground, which AbstractContainerScreen.render fires.
        // renderBg/renderLabels/renderTooltip are overridden below to retain the integrated UI.
        super.render(graphics, mouseX, mouseY, partialTick);

        updateSlotHover();
        drawDocument(graphics);
        renderHoverTooltip(graphics, mouseX, mouseY);
        renderCustomTooltip(graphics);
        graphics.flush();
    }

    // ------------------------------------------------------------ 鼠标输入
    //
    // 工作台文档是 manuallyRendered：AUI 的全局 MouseEvent 分发会跳过它，所以这里
    // 必须按文档定向转发。先让 AUI 命中控件；只有它通过 consumeNative 明确接管时
    // 才跳过原版，否则继续交给 super 处理原生槽位。mouseReleased 无条件先转发，
    // 保证滑条在槽位区域松开也能收到 mouseup。

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        super.mouseMoved(mouseX, mouseY);
        tooltipMouseX = mouseX;
        tooltipMouseY = mouseY;
        if (hasLiveDocument()) {
            MouseEvent.tiggerEvent(newMouseEvent("mousemove", mouseX, mouseY, -1), document);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!hasLiveDocument()) {
            auiMouseCaptured = false;
            return super.mouseClicked(mouseX, mouseY, button);
        }
        MouseEvent event = newMouseEvent("mousedown", mouseX, mouseY, button);
        MouseEvent.tiggerEvent(event, document);
        // 有些控件只在 click 里 consumeNative；按下时也要把它们视为 AUI 控件，
        // 否则原版会先吃掉这次点击。body/面板不在列表里，槽位点击仍走 super。
        if (event.isNativeConsumed() || isAuiControl(event.target)) {
            auiMouseCaptured = true;
            return true;
        }
        // body/面板上的 mousedown 不算消费；原版槽位仍要收到这次点击。
        auiMouseCaptured = false;
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        boolean captured = auiMouseCaptured;
        auiMouseCaptured = false;
        if (!hasLiveDocument()) {
            return super.mouseReleased(mouseX, mouseY, button);
        }
        MouseEvent event = newMouseEvent("mouseup", mouseX, mouseY, button);
        MouseEvent.tiggerEvent(event, document);
        // 按下已被 AUI 接管（滑条/按钮）时不能把释放交给槽位，否则拖出滑条后
        // 在槽位上松手会把 carried 物品放进槽位。
        if (captured || event.isNativeConsumed()) {
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button,
                                double dragX, double dragY) {
        if (!hasLiveDocument()) {
            return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }
        tooltipMouseX = mouseX;
        tooltipMouseY = mouseY;
        MouseEvent event = newMouseEvent("mousemove", mouseX, mouseY, -1);
        event.movementX = dragX;
        event.movementY = dragY;
        MouseEvent.tiggerEvent(event, document);
        if (auiMouseCaptured) {
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY,
                                 double scrollX, double scrollY) {
        if (!hasLiveDocument()) {
            return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        }
        MouseEvent event = newMouseEvent("wheel", mouseX, mouseY, -1);
        event.deltaX = -scrollX * 50.0d;
        event.deltaY = -scrollY * 50.0d;
        event.scrollDelta = event.deltaY;
        event.cancelable = true;
        MouseEvent.tiggerEvent(event, document);
        if (event.isNativeConsumed()) {
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private boolean hasLiveDocument() {
        return document != null && document.isActive();
    }

    private MouseEvent newMouseEvent(String type, double mouseX, double mouseY, int button) {
        MouseEvent event = new MouseEvent(type, new Position(mouseX, mouseY), button);
        event.altKey = hasAltDown();
        event.shiftKey = hasShiftDown();
        event.controlKey = hasControlDown();
        return event;
    }

    private boolean isAuiControl(Object target) {
        return isInside(target, diskSelect)
                || isInside(target, diskPopup)
                || isInside(target, sliderHit)
                || isInside(target, craftButton)
                || isInside(target, readAllCheckbox)
                || isInside(target, outInventoryButton)
                || isInside(target, outDiskButton);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        // AUI 文档在物品之后绘制，窗口底图不能放进 CSS（不透明背景会盖住原生槽位物品），
        // 因此仍由这里铺底；颜色取固定 Ore 皮肤的 canvas/surface token。
        int edge = themeColor("--edge", 0xFF1E1E1F);
        int surface = themeColor("--surface", 0xFF313233);
        int deep = themeColor("--surface-deep", 0xFF242425);
        int x = winX;
        int y = winY;
        graphics.fill(x, y, x + GUI_WIDTH, y + GUI_HEIGHT, edge);
        graphics.fill(x + 2, y + 2, x + GUI_WIDTH - 2, y + GUI_HEIGHT - 2, surface);
        graphics.fill(x + 2, y + 2, x + GUI_WIDTH - 2, y + 20, deep);
        graphics.fill(x + 4, y + 22, x + GUI_WIDTH - 4, y + 40, deep);
        graphics.fill(x + 4, y + 42, x + GUI_WIDTH - 4, y + 111, deep);
        graphics.fill(x + 4, y + 115, x + GUI_WIDTH - 4, y + 199, deep);
    }

    /** 读固定 Ore 皮肤作用域上的自定义属性；样式表尚未加载时退回 Ore 的暗色值。 */
    private int themeColor(String token, int fallback) {
        // 自定义属性不是通过 getCustomProperty 沿父链继承的；主题 token 定义在 body 上，
        // 因此从 body 读取，窗口元素上读只会得到 null。
        Element source = document != null && document.body != null ? document.body : window;
        if (source == null) {
            return fallback;
        }
        String value = source.getCustomProperty(token);
        if (value == null || value.isBlank() || value.contains("var(")) {
            return fallback;
        }
        int parsed = Color.parse(value);
        return parsed == 0 && !"transparent".equalsIgnoreCase(value.trim()) ? fallback : parsed;
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // 标题/物品栏标签改由 AUI 绘制。
    }

    @Override
    protected void renderTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        // 原版提示在 AUI 之前绘制会被窗口盖住；由 renderHoverTooltip 在 AUI 之后重绘。
    }

    @Override
    protected boolean hasClickedOutside(double mouseX, double mouseY, int guiLeft, int guiTop,
                                        int button) {
        return mouseX < winX || mouseY < winY
                || mouseX >= winX + winW || mouseY >= winY + winH;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && minecraft != null && minecraft.screen == this) {
            hideRecipeBook();
            onClose();
            return true;
        }
        boolean handled = super.keyPressed(keyCode, scanCode, modifiers);
        // 原版配方书不在本界面显示：任何键（包括原版配方书快捷键）打开它后立即收起。
        hideRecipeBook();
        return handled;
    }

    @Override
    public void onClose() {
        Screen restore = previousScreen;
        super.onClose();
        Minecraft mc = Minecraft.getInstance();
        if (restore instanceof InventoryScreen && mc.player != null && mc.level != null
                && mc.screen == null && !mc.player.isRemoved() && !mc.player.isDeadOrDying()) {
            // 工作台通常从物品栏的任务栏打开；关闭后回到物品栏，避免把玩家丢回世界。
            mc.setScreen(new InventoryScreen(mc.player));
        }
    }

    @Override
    public void removed() {
        auiMouseCaptured = false;
        tooltipMouseX = -1.0d;
        tooltipMouseY = -1.0d;
        WorkbenchClient.onScreenClosed(this);
        if (document != null) {
            document.remove();
            document = null;
        }
        super.removed();
    }

    int menuContainerId() {
        return getMenu().containerId;
    }

    @Override
    public int getXSize() {
        return winW > 0 ? winW : imageWidth;
    }

    @Override
    public int getYSize() {
        return winH > 0 ? winH : imageHeight;
    }

    /**
     * 客户端重新放置真实菜单槽位：原版 {@code Slot.x/y} 是 final，不能改字段，因此用
     * 相同的 container / containerSlot 重建 Slot；结果槽用同一个 craft/result container
     * 重建 {@link ResultSlot}。服务端菜单、物品和校验完全不变。
     */
    private void relocateSlots() {
        if (slotsRelocated || menu.slots.size() < 46 || minecraft == null
                || minecraft.player == null) {
            return;
        }
        Slot resultSlot = menu.getSlot(0);
        Slot gridSlot = menu.getSlot(1);
        if (!(gridSlot.container instanceof CraftingContainer craft)
                || resultSlot.container == null) {
            return;
        }
        ResultSlot result = new ResultSlot(minecraft.player, craft, resultSlot.container,
                0, 124, 52);
        result.index = 0;
        menu.slots.set(0, result);

        int[] gridX = {30, 48, 66, 30, 48, 66, 30, 48, 66};
        int[] gridY = {50, 50, 50, 68, 68, 68, 86, 86, 86};
        for (int i = 0; i < 9; i++) {
            Slot slot = new Slot(craft, i, gridX[i], gridY[i]);
            slot.index = 1 + i;
            menu.slots.set(1 + i, slot);
        }
        for (int i = 10; i < 46; i++) {
            Slot old = menu.getSlot(i);
            int column = (i - 10) % 9;
            int row = (i - 10) / 9;
            int x = 8 + column * 18;
            int y = row < 3 ? 119 + row * 18 : 179;
            Slot slot = new Slot(old.container, old.getContainerSlot(), x, y);
            slot.index = i;
            menu.slots.set(i, slot);
        }
        slotsRelocated = true;
    }

    // ------------------------------------------------------------ 服务端状态

    void applyServerState(WorkbenchStatePacket packet) {
        if (packet == null) {
            return;
        }
        long previousMax = maxBatches;
        maxBatches = Math.max(0L, packet.maxBatches());
        selectedDrive = packet.diskDrive();
        diskOptions = WorkbenchDiskChoice.decode(packet.disks());
        if (maxBatches <= 0L) {
            selectedBatches = 0L;
        } else if (selectedBatches <= 0L || selectedBatches > maxBatches || previousMax <= 0L) {
            selectedBatches = maxBatches;
        }
        if (packet.kind() == WorkbenchRequestType.CRAFT) {
            busy = false;
        }
        String text = WorkbenchClient.messageText(packet.messageKey(), packet.messageArg());
        if (NO_RECIPE_MESSAGE.equals(packet.messageKey())) {
            // 空白合成格只显示卡片本身，不再输出“请摆放配方”的提示文字。
            text = "";
        }
        long now = System.currentTimeMillis();
        if (packet.kind() == WorkbenchRequestType.CRAFT) {
            if (!text.isEmpty()) {
                setStatusText(text);
                statusHoldUntil = now + 4_000L;
            }
        } else if (now >= statusHoldUntil) {
            if (!text.isEmpty()) {
                setStatusText(text);
            } else if (packet.ok()) {
                setStatusText("");
            }
        }
        updateDiskSelect();
        updateControls();
    }

    private void setStatusText(String text) {
        if (statusLine != null) {
            statusLine.setTextContent(text);
        }
    }

    // ------------------------------------------------------------ 文档

    /** 重新建立/复用 AUI 文档；资源热重载后文档可能失效。 */
    private boolean ensureDocument() {
        if (document != null && document.isActive()) {
            return true;
        }
        // 死亡/热重载可能留下不再显示的同路径文档；它仍会抢输入，先清掉再建新的。
        for (Document stale : new ArrayList<>(ApricityUI.getDocument(TEMPLATE))) {
            if (stale != null) {
                stale.remove();
            }
        }
        auiMouseCaptured = false;
        tooltipMouseX = -1.0d;
        tooltipMouseY = -1.0d;
        document = Document.create(TEMPLATE);
        if (document == null) {
            return false;
        }
        // 工作台固定使用 Ore 皮肤，不随任务栏全局主题切换；这里只在文档创建时写入一次，
        // 全局换肤流程不会重新应用工作台，避免每 tick / 每次换肤重写 DOM。
        ExplorerTheme.applyDefault(document);
        // 由 render() 在 super.render 之后手动绘制，禁止 AUI 自动先画一遍，
        // 否则下拉列表会落在原版槽位物品下面。
        document.setManuallyRendered(true);
        document.applyViewport(false);
        bindElements();
        bindEvents();
        localize();
        layoutWindow();
        return true;
    }

    private void bindElements() {
        window = document.getElementById("wb-window");
        titlebar = document.getElementById("wb-titlebar");
        diskSelect = document.getElementById("wb-disk");
        diskText = document.getElementById("wb-disk-text");
        diskPopup = document.getElementById("wb-disk-popup");
        sliderValue = document.getElementById("wb-slider-value");
        sliderTrack = document.getElementById("wb-slider");
        sliderFill = document.getElementById("wb-slider-fill");
        sliderThumb = document.getElementById("wb-slider-thumb");
        sliderHit = document.getElementById("wb-slider-hit");
        craftButton = document.getElementById("wb-craft");
        statusLine = document.getElementById("wb-status");
        readAllCheckbox = document.getElementById("wb-read-all");
        readAllLabel = document.getElementById("wb-read-all-label");
        readAllRow = document.getElementById("wb-read-all-row");
        outInventoryButton = document.getElementById("wb-out-inv");
        outDiskButton = document.getElementById("wb-out-disk");
        arrow = document.getElementById("wb-arrow");
        buildSlotFrames();
    }

    private void buildSlotFrames() {
        slotFrames.clear();
        lastHoveredSlot = -2;
        if (window == null) {
            return;
        }
        for (int index = 0; index < menu.slots.size(); index++) {
            Element frame = document.createElement("div");
            frame.getClassList().add("wb-slot");
            if (index == 0) {
                frame.getClassList().add("wb-result");
            } else if (index <= 9) {
                frame.getClassList().add("wb-grid");
            } else if (index >= 37) {
                frame.getClassList().add("wb-hotbar");
            } else {
                frame.getClassList().add("wb-inventory");
            }
            frame.setAttribute("data-slot", String.valueOf(index));
            window.appendChild(frame);
            slotFrames.add(frame);
        }
    }

    private void bindEvents() {
        if (diskSelect != null) {
            diskSelect.addEventListener("click", event -> {
                event.stopPropagation();
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
                toggleDiskPopup();
            });
        }
        if (diskPopup != null) {
            diskPopup.addEventListener("click", event -> {
                event.stopPropagation();
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
            });
        }
        // 点击弹层及按钮以外的地方收起下拉，同时消费命中弹层的原生事件，
        // 避免列表点击穿透到它下方的原版槽位。
        document.addEventListener("mousedown", event -> {
            if (!(event instanceof MouseEvent mouse)) {
                return;
            }
            if (isInside(event.target, diskPopup) || isInside(event.target, diskSelect)) {
                mouse.consumeNative();
                return;
            }
            if (diskPopupOpen) {
                closeDiskPopup();
            }
        }, true);
        if (sliderHit != null) {
            sliderHit.addEventListener("mousedown", event -> {
                if (!(event instanceof MouseEvent mouse) || mouse.button != 0 || maxBatches <= 0L) {
                    return;
                }
                draggingSlider = true;
                mouse.consumeNative();
                event.stopPropagation();
                updateSelectionFromPointer(mouse.clientX);
            });
        }
        document.addEventListener("mousemove", event -> {
            if (event instanceof MouseEvent mouse) {
                Position gui = document.documentToGuiPosition(
                        new Position(mouse.clientX, mouse.clientY));
                tooltipMouseX = gui.x;
                tooltipMouseY = gui.y;
                if (draggingSlider) {
                    updateSelectionFromPointer(mouse.clientX);
                }
            }
        });
        document.addEventListener("mouseup", event -> draggingSlider = false);
        if (craftButton != null) {
            craftButton.addEventListener("click", event -> {
                event.stopPropagation();
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
                handleCraftClick();
            });
            craftButton.addEventListener("mousedown", event -> {
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
            });
        }
        if (readAllCheckbox != null) {
            readAllCheckbox.addEventListener("click", event -> {
                event.stopPropagation();
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
                readAllDisks = !readAllDisks;
                syncOptionControls();
                persistWorkbenchOptions();
                requestStatus();
            });
        }
        if (outInventoryButton != null) {
            outInventoryButton.addEventListener("click", event -> {
                event.stopPropagation();
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
                setOutputToDisk(false);
            });
        }
        if (outDiskButton != null) {
            outDiskButton.addEventListener("click", event -> {
                event.stopPropagation();
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
                setOutputToDisk(true);
            });
        }
    }

    private void localize() {
        if (readAllLabel != null) {
            readAllLabel.setTextContent(
                    FileExplorerText.t("informationera.workbench.read_all_disks"));
        }
        if (outInventoryButton != null) {
            outInventoryButton.setTextContent(
                    FileExplorerText.t("informationera.workbench.output_inventory"));
        }
        if (outDiskButton != null) {
            outDiskButton.setTextContent(
                    FileExplorerText.t("informationera.workbench.output_disk"));
        }
        syncOptionControls();
        updateDiskSelect();
        updateControls();
    }

    private void setText(String id, String text) {
        Element element = document.getElementById(id);
        if (element != null) {
            element.setTextContent(text);
        }
    }

    private void removeRecipeBookButton() {
        for (var child : new ArrayList<>(this.children())) {
            if (child instanceof ImageButton) {
                this.removeWidget(child);
            }
        }
    }

    /** 工作台不提供原版配方书 UI；任何来源把它设为可见时立即收起。JEI 侧栏不受影响。 */
    private void hideRecipeBook() {
        if (getRecipeBookComponent() != null && getRecipeBookComponent().isVisible()) {
            getRecipeBookComponent().toggleVisibility();
        }
    }

    // ------------------------------------------------------------ 布局

    private void layoutWindowIfNeeded() {
        int reserved = RecipeViewerRegistry.reservedRightWidth();
        if (width != lastWidth || height != lastHeight || reserved != lastReservedWidth) {
            layoutWindow();
        }
    }

    /**
     * 单栏窗口：宽 176、高 205；标题/供料盘、合成卡、批量卡、物品栏自上而下排列。
     * 槽位由 {@link #relocateSlots()} 放在窗口内固定的 GUI 坐标，AUI 槽框按同一坐标绘制。
     */
    private void layoutWindow() {
        if (document == null || window == null) {
            return;
        }
        if (width != lastWidth || height != lastHeight) {
            // 最大化/修改 GUI scale 后，原版槽位按新 scale 绘制；AUI 必须重新解析视口。
            document.applyViewport(false);
        }
        // AUI 的 GUI 文档缩放上限是 5；GUI scale 更高时文档单位会小于真实 GUI 单位，
        // 卡片与原生槽位错位。把文档缩放归一化到 1，让 1 文档像素始终等于 1 GUI 像素。
        double renderScale = document.getViewport().renderScale();
        if (renderScale > 0.0d && Math.abs(renderScale - 1.0d) > 1.0e-4d) {
            document.setViewportZoom(document.getViewport().zoom() / renderScale);
        }
        lastWidth = width;
        lastHeight = height;
        int reserved = RecipeViewerRegistry.reservedRightWidth();
        lastReservedWidth = reserved;
        int margin = 4;
        int usable = Math.max(GUI_WIDTH, width - reserved - margin * 2);
        winW = GUI_WIDTH;
        winH = GUI_HEIGHT;
        winX = margin + Math.max(0, (usable - GUI_WIDTH) / 2);
        winX = Math.max(margin, Math.min(winX, width - margin - GUI_WIDTH));
        winY = Math.max(2, (height - GUI_HEIGHT) / 2);
        leftPos = winX;
        topPos = winY;

        double scaleX = document.getViewportScaleX();
        double scaleY = document.getViewportScaleY();
        if (scaleX <= 0.0d) {
            scaleX = 1.0d;
        }
        if (scaleY <= 0.0d) {
            scaleY = 1.0d;
        }
        setRect(window, 0.0d, 0.0d, GUI_WIDTH / scaleX, GUI_HEIGHT / scaleY);
        setPosition(window, winX, winY, scaleX, scaleY);

        for (int index = 0; index < slotFrames.size() && index < menu.slots.size(); index++) {
            Slot slot = menu.slots.get(index);
            setRect(slotFrames.get(index), (slot.x - 1.0d) / scaleX,
                    (slot.y - 1.0d) / scaleY, 18.0d / scaleX, 18.0d / scaleY);
        }
        updateSliderVisual(WorkbenchBatchMath.sliderPercent(selectedBatches, maxBatches));
    }

    private static void setPosition(Element element, int x, int y, double scaleX, double scaleY) {
        if (element == null) {
            return;
        }
        element.setInlineStyleProperty("left", FileExplorerController.px(x / scaleX));
        element.setInlineStyleProperty("top", FileExplorerController.px(y / scaleY));
    }

    private static void setRect(Element element, double x, double y, double width, double height) {
        if (element == null) {
            return;
        }
        element.setInlineStyleProperty("left", FileExplorerController.px(x));
        element.setInlineStyleProperty("top", FileExplorerController.px(y));
        if (width > 0.0d) {
            element.setInlineStyleProperty("width", FileExplorerController.px(width));
        }
        if (height > 0.0d) {
            element.setInlineStyleProperty("height", FileExplorerController.px(height));
        }
    }

    // ------------------------------------------------------------ 绘制

    /** 在原生槽位物品之后绘制 AUI 窗口；文档是非持久 overlay，不会重复自动绘制。 */
    private void drawDocument(GuiGraphics graphics) {
        if (document == null || !document.isActive()) {
            return;
        }
        var viewport = document.getViewport();
        graphics.pose().pushPose();
        try {
            // 原版槽位物品在 Z=150 绘制；工作台文档必须高于它，否则下拉列表会被槽位物品盖住。
            graphics.pose().translate(0.0F, 0.0F, 1000.0F);
            PoseMatrices.scale2D(graphics.pose(), viewport.renderScale(), viewport.renderScale());
            Mask.pushScissorScale(viewport.scissorScale(), graphics.pose());
            try {
                Base.drawScreenDocument(graphics.pose(), document, List.of());
            } finally {
                Mask.popScissorScale();
            }
        } finally {
            graphics.pose().popPose();
        }
    }

    private boolean isSlotHovered(Slot slot, int mouseX, int mouseY) {
        if (width < 379 && getRecipeBookComponent().isVisible()) {
            return false;
        }
        int x = leftPos + slot.x;
        int y = topPos + slot.y;
        return mouseX >= x && mouseY >= y && mouseX < x + 16 && mouseY < y + 16;
    }

    private void updateSlotHover() {
        int hovered = hoveredSlot == null ? -1 : hoveredSlot.index;
        if (hovered == lastHoveredSlot) {
            return;
        }
        lastHoveredSlot = hovered;
        for (int index = 0; index < slotFrames.size(); index++) {
            Element frame = slotFrames.get(index);
            if (index == hovered) {
                frame.getClassList().add("wb-slot-hover");
            } else {
                frame.getClassList().remove("wb-slot-hover");
            }
        }
    }

    private void renderHoverTooltip(GuiGraphics graphics, int mouseX, int mouseY) {
        if (diskPopupOpen || !menu.getCarried().isEmpty()
                || hoveredSlot == null || !hoveredSlot.hasItem()) {
            return;
        }
        ItemStack stack = hoveredSlot.getItem();
        graphics.pose().pushPose();
        try {
            graphics.pose().translate(0.0F, 0.0F, OVERLAY_Z);
            graphics.renderTooltip(font, getTooltipFromContainerItem(stack),
                    stack.getTooltipImage(), stack, mouseX, mouseY);
        } finally {
            graphics.pose().popPose();
        }
    }

    private record HoverTip(String text, Element anchor) {
    }

    /**
     * 工作台自己的悬浮提示：不经过 AUI Tooltip，直接在 Screen 最后绘制。
     * 命中由 AUI 的 hitTest 提供（只用于确定鼠标下是哪个控件），提示内容和样式全部在这里管理。
     */
    private HoverTip customTooltipAt() {
        if (!hasLiveDocument() || tooltipMouseX < 0.0d || tooltipMouseY < 0.0d) {
            return null;
        }
        Element hit = document.hitTest(document.screenToDocumentPosition(
                new Position(tooltipMouseX, tooltipMouseY)));
        if (hit == null) {
            return null;
        }
        if (isInside(hit, diskSelect)) {
            String name = diskText == null ? "" : diskText.getTextContent();
            name = name == null ? "" : name.trim();
            String hint = FileExplorerText.t("informationera.workbench.disk_tooltip");
            return new HoverTip(name.isEmpty() ? hint : name + "\n" + hint, diskSelect);
        }
        if (isInside(hit, sliderHit) || isInside(hit, sliderValue)) {
            String text = FileExplorerText.t("informationera.workbench.batch_tooltip",
                    Long.toString(selectedBatches), Long.toString(maxBatches));
            return new HoverTip(text, isInside(hit, sliderValue) ? sliderValue : sliderHit);
        }
        if (isInside(hit, readAllRow) || isInside(hit, readAllCheckbox) || isInside(hit, readAllLabel)) {
            Element anchor = readAllRow != null ? readAllRow : readAllCheckbox;
            return new HoverTip(FileExplorerText.t("informationera.workbench.read_all_tooltip"), anchor);
        }
        if (isInside(hit, craftButton)) {
            String key;
            if (busy) {
                key = "informationera.workbench.craft_busy_tooltip";
            } else if (maxBatches <= 0L || selectedBatches <= 0L) {
                key = "informationera.workbench.craft_disabled_tooltip";
            } else {
                key = "informationera.workbench.craft_tooltip";
            }
            return new HoverTip(FileExplorerText.t(key), craftButton);
        }
        if (isInside(hit, outInventoryButton)) {
            return new HoverTip(FileExplorerText.t("informationera.workbench.output_inventory_tooltip"),
                    outInventoryButton);
        }
        if (isInside(hit, outDiskButton)) {
            return new HoverTip(FileExplorerText.t("informationera.workbench.output_disk_tooltip"),
                    outDiskButton);
        }
        Element help = findDiskHelp();
        if (help != null && isInside(hit, help)) {
            String text = help.getTextContent();
            text = text == null ? "" : text.trim();
            return new HoverTip(text.isEmpty()
                    ? FileExplorerText.t(GuideTopic.WORKBENCH.labelKey()) : text, help);
        }
        return null;
    }

    private Element findDiskHelp() {
        if (diskPopup == null) {
            return null;
        }
        for (Element child : diskPopup.getChildren()) {
            if (child.getClassList().contains("wb-disk-help")) {
                return child;
            }
        }
        return null;
    }

    private void renderCustomTooltip(GuiGraphics graphics) {
        HoverTip tip = customTooltipAt();
        if (tip == null || tip.anchor() == null) {
            return;
        }
        int wrapWidth = Math.max(40, Math.min(TOOLTIP_MAX_TEXT_WIDTH, this.width - 32));
        List<FormattedCharSequence> lines = wrapTooltip(tip.text(), wrapWidth);
        if (lines.isEmpty()) {
            return;
        }
        int textWidth = 0;
        for (FormattedCharSequence line : lines) {
            textWidth = Math.max(textWidth, font.width(line));
        }
        int maxWidth = Math.max(40, this.width - TOOLTIP_GAP * 2);
        int boxWidth = Math.min(maxWidth, textWidth + TOOLTIP_PADDING * 2);
        int boxHeight = lines.size() * font.lineHeight + TOOLTIP_PADDING * 2;

        Element.DOMRect rect = tip.anchor().getBoundingClientRect();
        Position topLeft = document.documentToGuiPosition(new Position(rect.left, rect.top));
        Position bottomRight = document.documentToGuiPosition(new Position(rect.right, rect.bottom));
        int anchorX = (int) Math.round((topLeft.x + bottomRight.x) / 2.0d);
        int x = anchorX - boxWidth / 2;
        int y = (int) Math.round(topLeft.y) - boxHeight - TOOLTIP_GAP;
        if (y < TOOLTIP_GAP) {
            y = (int) Math.round(bottomRight.y) + TOOLTIP_GAP;
        }
        x = Math.max(TOOLTIP_GAP, Math.min(x, this.width - boxWidth - TOOLTIP_GAP));
        y = Math.max(TOOLTIP_GAP, Math.min(y, this.height - boxHeight - TOOLTIP_GAP));

        int edge = themeColor("--edge-light", 0xFF55575A);
        int surface = themeColor("--surface-deep", 0xFF313233);
        int ink = themeColor("--ink", 0xFFF4F5F7);
        graphics.pose().pushPose();
        try {
            graphics.pose().translate(0.0F, 0.0F, OVERLAY_Z + 10.0F);
            graphics.fill(x - 1, y - 1, x + boxWidth + 1, y + boxHeight + 1, edge);
            graphics.fill(x, y, x + boxWidth, y + boxHeight, surface);
            int lineY = y + TOOLTIP_PADDING;
            for (FormattedCharSequence line : lines) {
                graphics.drawString(font, line, x + TOOLTIP_PADDING, lineY, ink, false);
                lineY += font.lineHeight;
            }
        } finally {
            graphics.pose().popPose();
        }
    }

    private List<FormattedCharSequence> wrapTooltip(String text, int wrapWidth) {
        List<FormattedCharSequence> lines = new ArrayList<>();
        for (String paragraph : text.split("\\R", -1)) {
            if (paragraph.isEmpty()) {
                lines.add(FormattedCharSequence.EMPTY);
            } else {
                List<FormattedCharSequence> wrapped =
                        font.split(Component.literal(paragraph), wrapWidth);
                if (wrapped.isEmpty()) {
                    lines.add(FormattedCharSequence.EMPTY);
                } else {
                    lines.addAll(wrapped);
                }
            }
        }
        return lines;
    }

    private void updateSliderVisual(int percent) {
        if (sliderFill != null) {
            sliderFill.setInlineStyleProperty("width", percent + "%");
        }
        if (sliderThumb != null && sliderTrack != null) {
            Element.DOMRect rect = sliderTrack.getBoundingClientRect();
            double usable = Math.max(0.0d, rect.width - 9.0d);
            sliderThumb.setInlineStyleProperty("left",
                    FileExplorerController.px(usable * percent / 100.0d));
        }
    }

    private void updateControls() {
        if (sliderTrack == null || craftButton == null) {
            return;
        }
        boolean hasBatches = maxBatches > 0L && selectedBatches > 0L;
        int percent = WorkbenchBatchMath.sliderPercent(selectedBatches, maxBatches);
        sliderTrack.setAttribute("aria-valuemax", String.valueOf(maxBatches));
        sliderTrack.setAttribute("aria-valuenow", String.valueOf(selectedBatches));
        updateSliderVisual(percent);
        if (hasBatches) {
            sliderTrack.getClassList().remove("disabled");
        } else {
            sliderTrack.getClassList().add("disabled");
        }
        if (sliderValue != null) {
            sliderValue.setTextContent(maxBatches > 0L
                    ? maxBatches + FileExplorerText.t("informationera.workbench.batch_short")
                    : "0");
        }
        if (craftButton != null) {
            craftButton.setTextContent(FileExplorerText.t(busy
                    ? "informationera.workbench.crafting"
                    : "informationera.workbench.craft"));
            craftButton.setAttribute("aria-disabled",
                    hasBatches && !busy ? "false" : "true");
            if (hasBatches && !busy) {
                craftButton.getClassList().remove("disabled");
            } else {
                craftButton.getClassList().add("disabled");
            }
        }
    }

    private void handleCraftClick() {
        if (busy || maxBatches <= 0L || selectedBatches <= 0L) {
            return;
        }
        busy = true;
        craftSentAt = System.currentTimeMillis();
        setStatusText(FileExplorerText.t("informationera.workbench.crafting"));
        updateControls();
        WorkbenchClient.craft(getMenu().containerId, selectedDrive, selectedBatches,
                readAllDisks, outputToDisk);
    }

    private void updateSelectionFromPointer(double clientX) {
        if (sliderTrack == null) {
            return;
        }
        Element.DOMRect rect = sliderTrack.getBoundingClientRect();
        if (rect == null || rect.width <= 0) {
            return;
        }
        double fraction = (clientX - rect.left) / rect.width;
        selectedBatches = WorkbenchBatchMath.sliderValue(fraction, maxBatches);
        updateControls();
    }

    private List<ItemStack> snapshotSlots() {
        List<ItemStack> slots = new ArrayList<>(10);
        for (int slot = 0; slot <= 9; slot++) {
            slots.add(getMenu().getSlot(slot).getItem().copy());
        }
        return List.copyOf(slots);
    }

    private static boolean sameSlots(List<ItemStack> left, List<ItemStack> right) {
        if (left.size() != right.size()) {
            return false;
        }
        for (int i = 0; i < left.size(); i++) {
            if (!ItemStack.matches(left.get(i), right.get(i))) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------ 工作台选项

    private void requestStatus() {
        WorkbenchClient.requestStatus(getMenu().containerId, selectedDrive,
                readAllDisks, outputToDisk);
    }

    private void setOutputToDisk(boolean disk) {
        if (outputToDisk == disk) {
            return;
        }
        outputToDisk = disk;
        syncOptionControls();
        persistWorkbenchOptions();
        requestStatus();
    }

    private void persistWorkbenchOptions() {
        ExplorerPreferences.saveWorkbenchOptions(readAllDisks,
                outputToDisk ? "disk" : "inventory", selectedDrive);
    }

    private void syncOptionControls() {
        if (readAllCheckbox != null) {
            if (readAllDisks) {
                readAllCheckbox.getClassList().add("on");
            } else {
                readAllCheckbox.getClassList().remove("on");
            }
            readAllCheckbox.setAttribute("aria-checked", readAllDisks ? "true" : "false");
        }
        if (outInventoryButton != null) {
            setSegmentedActive(outInventoryButton, !outputToDisk);
        }
        if (outDiskButton != null) {
            setSegmentedActive(outDiskButton, outputToDisk);
        }
    }

    private static void setSegmentedActive(Element button, boolean active) {
        if (active) {
            button.getClassList().add("active");
        } else {
            button.getClassList().remove("active");
        }
        button.setAttribute("aria-pressed", active ? "true" : "false");
    }

    // ------------------------------------------------------------ 供料盘下拉

    private void updateDiskSelect() {
        if (diskSelect == null) {
            return;
        }
        String label = FileExplorerText.t("informationera.workbench.disk_label");
        diskSelect.setAttribute("aria-label", label);
        refreshDiskButton();
        if (diskPopupOpen && diskPopup != null) {
            String signature = diskSignature();
            if (!signature.equals(diskOptionSignature)) {
                double scroll = diskPopup.getTargetScrollTop();
                rebuildDiskOptions();
                diskPopup.setScrollTop(scroll);
            } else {
                refreshDiskOptionLabels();
            }
            positionDiskPopup();
        }
    }

    /** 收起状态只在按钮上显示当前盘与批次数；完整候选在弹层里。 */
    private void refreshDiskButton() {
        if (diskText == null) {
            return;
        }
        if (diskOptions.isEmpty()) {
            diskText.setTextContent(FileExplorerText.t("informationera.workbench.no_disk"));
            diskSelect.getClassList().add("disabled");
            return;
        }
        diskSelect.getClassList().remove("disabled");
        for (WorkbenchDiskChoice.Option option : diskOptions) {
            if (option.drive().equals(selectedDrive)) {
                diskText.setTextContent(diskOptionLabel(option));
                return;
            }
        }
        diskText.setTextContent(diskOptionLabel(diskOptions.get(0)));
    }

    private void toggleDiskPopup() {
        if (diskPopupOpen) {
            closeDiskPopup();
        } else if (!diskOptions.isEmpty()) {
            diskPopupOpen = true;
            if (diskPopup != null) {
                diskPopup.getClassList().add("open");
            }
            diskSelect.setAttribute("aria-expanded", "true");
            rebuildDiskOptions();
            scrollDiskToSelected();
            positionDiskPopup();
        }
    }

    private void closeDiskPopup() {
        diskPopupOpen = false;
        if (diskPopup != null) {
            diskPopup.getClassList().remove("open");
            diskPopup.setTextContent("");
        }
        if (diskSelect != null) {
            diskSelect.setAttribute("aria-expanded", "false");
        }
    }

    /** 紧凑弹层：13 px 行高，宽度跟随按钮，最多约 6 行后出现窄滚动条。 */
    private void positionDiskPopup() {
        if (diskPopup == null || window == null || diskSelect == null) {
            return;
        }
        Element.DOMRect win = window.getBoundingClientRect();
        Element.DOMRect button = diskSelect.getBoundingClientRect();
        double left = button.x - win.x;
        double top = button.y - win.y + button.height + 1.0d;
        diskPopup.setInlineStyleProperty("left", FileExplorerController.px(left));
        diskPopup.setInlineStyleProperty("top", FileExplorerController.px(top));
        diskPopup.setInlineStyleProperty("width",
                FileExplorerController.px(Math.max(button.width, 168.0d - left)));
    }

    private void scrollDiskToSelected() {
        for (int index = 0; index < diskOptions.size(); index++) {
            if (diskOptions.get(index).drive().equals(selectedDrive)) {
                diskPopup.setScrollTop(Math.max(0.0d, (index - 2) * 13.0d));
                return;
            }
        }
    }

    private void rebuildDiskOptions() {
        if (diskPopup == null) {
            return;
        }
        diskPopup.setTextContent("");
        diskOptionSignature = diskSignature();
        for (WorkbenchDiskChoice.Option option : diskOptions) {
            Element row = document.createElement("div");
            row.getClassList().add("wb-disk-option");
            if (option.drive().equals(selectedDrive)) {
                row.getClassList().add("selected");
            }
            row.setAttribute("data-drive", option.drive());
            row.setTextContent(diskOptionLabel(option));
            row.addEventListener("click", event -> {
                event.stopPropagation();
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
                selectDisk(option.drive());
            });
            diskPopup.appendChild(row);
        }
        Element separator = document.createElement("div");
        separator.getClassList().add("wb-disk-sep");
        diskPopup.appendChild(separator);
        Element help = document.createElement("div");
        help.getClassList().add("wb-disk-option");
        help.getClassList().add("wb-disk-help");
        help.setTextContent(FileExplorerText.t(GuideTopic.WORKBENCH.labelKey()));
        help.setAttribute("aria-label", FileExplorerText.t(GuideTopic.WORKBENCH.labelKey()));
        help.setAttribute("data-guide-topic", GuideTopic.WORKBENCH.token());
        help.addEventListener("mousedown", event -> {
            if (event instanceof MouseEvent mouse) {
                mouse.consumeNative();
            }
            event.stopPropagation();
        });
        help.addEventListener("click", event -> {
            event.stopPropagation();
            if (event instanceof MouseEvent mouse) {
                mouse.consumeNative();
            }
            closeDiskPopup();
            GuideHelp.open(GuideTopic.WORKBENCH);
        });
        diskPopup.appendChild(help);
    }

    private String diskSignature() {
        StringBuilder builder = new StringBuilder();
        for (WorkbenchDiskChoice.Option option : diskOptions) {
            builder.append(option.drive()).append('').append(option.name()).append('');
        }
        return builder.toString();
    }

    private void refreshDiskOptionLabels() {
        List<Element> rows = new ArrayList<>();
        for (Element child : diskPopup.getChildren()) {
            if (child.getClassList().contains("wb-disk-option")
                    && child.hasAttribute("data-drive")) {
                rows.add(child);
            }
        }
        if (rows.size() != diskOptions.size()) {
            rebuildDiskOptions();
            return;
        }
        for (int index = 0; index < rows.size(); index++) {
            WorkbenchDiskChoice.Option option = diskOptions.get(index);
            Element row = rows.get(index);
            String label = diskOptionLabel(option);
            if (!label.equals(row.getTextContent())) {
                row.setTextContent(label);
            }
            if (option.drive().equals(selectedDrive)) {
                row.getClassList().add("selected");
            } else {
                row.getClassList().remove("selected");
            }
        }
        for (Element child : diskPopup.getChildren()) {
            if (child.getClassList().contains("wb-disk-help")) {
                String label = FileExplorerText.t(GuideTopic.WORKBENCH.labelKey());
                child.setTextContent(label);
                child.setAttribute("aria-label", label);
            }
        }
    }

    /** 收集下拉菜单是否打开，供浮动物品层级判断使用。 */
    boolean isDiskPopupOpen() {
        return diskPopupOpen;
    }

    /** 下拉项同时显示盘名与该盘对当前配方的可合成批次数（0 也显示）。 */
    private static String diskOptionLabel(WorkbenchDiskChoice.Option option) {
        String name = option.name() == null || option.name().isBlank()
                ? option.drive() : option.name();
        String batchUnit = FileExplorerText.t("informationera.workbench.batch_short");
        return name + " · " + option.max() + batchUnit;
    }

    /** 玩家在下拉列表里选定一块盘：滑条上限与之后的批量合成只针对它。 */
    private void selectDisk(String drive) {
        closeDiskPopup();
        if (drive == null || drive.equals(selectedDrive)) {
            return;
        }
        selectedDrive = drive;
        refreshDiskButton();
        persistWorkbenchOptions();
        statusDirty = true;
        lastStatusAt = 0L;
        requestStatus();
    }

    private static boolean isInside(Object target, Element ancestor) {
        return ancestor != null && target instanceof Element element
                && (element == ancestor || ancestor.contains(element));
    }
}
