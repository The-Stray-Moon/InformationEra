package cc.sighs.informationera.client;

import cc.sighs.informationera.client.compat.RecipeViewerRegistry;
import cc.sighs.informationera.net.WorkbenchRequestType;
import cc.sighs.informationera.net.WorkbenchStatePacket;
import cc.sighs.informationera.server.workbench.WorkbenchBatchMath;
import cc.sighs.informationera.server.workbench.WorkbenchDiskChoice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.element.Item;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.render.Base;
import com.sighs.apricityui.render.Mask;
import com.sighs.apricityui.render.PoseMatrices;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.ContainerScreenEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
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
    private static final long STATUS_MIN_INTERVAL_MS = 200L;
    private static final long STATUS_REFRESH_MS = 2_000L;
    private static final long CRAFT_TIMEOUT_MS = 8_000L;
    private static final int GUI_WIDTH = 176;
    private static final int GUI_HEIGHT = 166;
    private static final float OVERLAY_Z = 5000.0F;

    private final Screen previousScreen;

    private Document document;
    private Element window;
    private Element titlebar;
    private Element panel;
    private Element diskSelect;
    private Element diskText;
    private Element diskPopup;
    private Element diskLabel;
    private Element iconHolder;
    private Element outputName;
    private Element outputCount;
    private Element sliderLabel;
    private Element sliderValue;
    private Element sliderTrack;
    private Element sliderHit;
    private Element scaleMax;
    private Element hint;
    private Element craftButton;
    private Element statusLine;
    private Element recipesButton;
    private Element craftLabel;
    private Element inventoryLabel;
    private Element arrow;
    private final List<Element> slotFrames = new ArrayList<>();

    private int winX;
    private int winY;
    private int winW;
    private int winH;
    private int lastWidth = -1;
    private int lastHeight = -1;
    private int lastReservedWidth = -1;
    private int lastHoveredSlot = -2;

    private long maxBatches;
    private long selectedBatches;
    private String selectedDrive = "";
    private List<WorkbenchDiskChoice.Option> diskOptions = List.of();
    private boolean diskPopupOpen;
    private boolean busy;
    private long craftSentAt;
    /** 合成回包里的结果至少保留这么久，避免紧接着的周期状态包把提示清掉。 */
    private long statusHoldUntil;
    private boolean draggingSlider;
    private long lastStatusAt;
    private boolean statusDirty;
    private List<ItemStack> lastSlots = List.of();

    WorkbenchScreen(CraftingMenu menu, Inventory inventory, Component title, Screen previousScreen) {
        super(menu, inventory, title);
        this.previousScreen = previousScreen;
        WorkbenchClient.registerScreen(this);
    }

    @Override
    protected void init() {
        super.init();
        removeRecipeBookButton();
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
        updateOutput();
        updateControls();
        if (created) {
            WorkbenchClient.requestStatus(getMenu().containerId, selectedDrive);
        }
    }

    @Override
    public void containerTick() {
        super.containerTick();
        if (!ensureDocument()) {
            return;
        }
        layoutWindowIfNeeded();
        updateOutput();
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
            WorkbenchClient.requestStatus(getMenu().containerId, selectedDrive);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        layoutWindowIfNeeded();
        // Keep the vanilla container render pipeline: JEI draws its ingredient list from
        // ContainerScreenEvent.Render.Foreground, which AbstractContainerScreen.render fires.
        // renderBg/renderLabels/renderTooltip are overridden below to retain the integrated UI.
        super.render(graphics, mouseX, mouseY, partialTick);

        updateSlotHover();
        drawDocument(graphics);
        renderHoverTooltip(graphics, mouseX, mouseY);
        renderCarried(graphics, mouseX, mouseY);
        graphics.flush();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = winX;
        int y = winY;
        graphics.fill(x, y, x + GUI_WIDTH, y + GUI_HEIGHT, 0xFF1E1E1F);
        graphics.fill(x + 2, y + 2, x + GUI_WIDTH - 2, y + GUI_HEIGHT - 2, 0xFF313233);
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
        if (getRecipeBookComponent().isVisible()
                && !getRecipeBookComponent().hasClickedOutside(mouseX, mouseY, guiLeft, guiTop,
                imageWidth, imageHeight, button)) {
            return false;
        }
        return mouseX < winX || mouseY < winY
                || mouseX >= winX + winW || mouseY >= winY + winH;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && minecraft != null && minecraft.screen == this) {
            if (getRecipeBookComponent().isVisible()) {
                getRecipeBookComponent().toggleVisibility();
                return true;
            }
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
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
        document = Document.create(TEMPLATE);
        if (document == null) {
            return false;
        }
        document.applyViewport(false);
        ExplorerTheme.apply(document);
        bindElements();
        bindEvents();
        localize();
        layoutWindow();
        return true;
    }

    private void bindElements() {
        window = document.getElementById("wb-window");
        titlebar = document.getElementById("wb-titlebar");
        panel = document.getElementById("wb-panel");
        diskSelect = document.getElementById("wb-disk");
        diskText = document.getElementById("wb-disk-text");
        diskPopup = document.getElementById("wb-disk-popup");
        diskLabel = document.getElementById("wb-disk-label");
        iconHolder = document.getElementById("wb-icon");
        outputName = document.getElementById("wb-output-name");
        outputCount = document.getElementById("wb-output-count");
        sliderLabel = document.getElementById("wb-slider-label");
        sliderValue = document.getElementById("wb-slider-value");
        sliderTrack = document.getElementById("wb-slider");
        sliderHit = document.getElementById("wb-slider-hit");
        scaleMax = document.getElementById("wb-scale-max");
        hint = document.getElementById("wb-hint");
        craftButton = document.getElementById("wb-craft");
        statusLine = document.getElementById("wb-status");
        recipesButton = document.getElementById("wb-recipes");
        craftLabel = document.getElementById("wb-craft-label");
        inventoryLabel = document.getElementById("wb-inv-label");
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
            if (draggingSlider && event instanceof MouseEvent mouse) {
                updateSelectionFromPointer(mouse.clientX);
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
        if (recipesButton != null) {
            recipesButton.addEventListener("click", event -> {
                event.stopPropagation();
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
                getRecipeBookComponent().toggleVisibility();
            });
            recipesButton.addEventListener("mousedown", event -> {
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
            });
        }
    }

    private void localize() {
        setText("wb-title", FileExplorerText.t("informationera.workbench.title"));
        setText("wb-recipes", FileExplorerText.t("informationera.workbench.recipes"));
        setText("wb-craft-label", FileExplorerText.t("informationera.workbench.crafting_label"));
        setText("wb-inv-label", FileExplorerText.t("informationera.workbench.inventory_label"));
        if (sliderLabel != null) {
            sliderLabel.setTextContent(FileExplorerText.t("informationera.workbench.batches"));
        }
        if (hint != null) {
            hint.setTextContent(FileExplorerText.t("informationera.workbench.hint.template"));
        }
        if (outputName != null) {
            String current = outputName.getTextContent();
            if (current == null || current.isBlank()) {
                outputName.setTextContent(FileExplorerText.t("informationera.workbench.no_recipe"));
            }
        }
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

    // ------------------------------------------------------------ 布局

    private void layoutWindowIfNeeded() {
        if (width != lastWidth || height != lastHeight) {
            layoutWindow();
        }
    }

    /**
     * 在 GUI 坐标里确定居中的窗口与原生槽位布局；AUI 用同一组坐标绘制槽框和面板。
     *
     * <p>槽位本身仍是原版 {@link CraftingMenu} 的槽位：只改 {@code leftPos/topPos}，
     * 点击/拖动/快速移动和悬停都由原版按同一组坐标命中。
     */
    private void layoutWindow() {
        if (document == null || window == null) {
            return;
        }
        lastWidth = width;
        lastHeight = height;
        winW = GUI_WIDTH;
        winH = GUI_HEIGHT;
        winX = (width - GUI_WIDTH) / 2;
        winY = (height - GUI_HEIGHT) / 2;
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
        setRect(titlebar, 0.0d, 0.0d, GUI_WIDTH / scaleX, 16.0d / scaleY);
        setRect(panel, 0.0d, 68.0d / scaleY, GUI_WIDTH / scaleX, 16.0d / scaleY);
        setPosition(window, winX, winY, scaleX, scaleY);

        for (int index = 0; index < menu.slots.size(); index++) {
            Slot slot = menu.slots.get(index);
            double frameX = (slot.x - 1.0d) / scaleX;
            double frameY = (slot.y - 1.0d) / scaleY;
            setRect(slotFrames.get(index), frameX, frameY, 18.0d / scaleX, 18.0d / scaleY);
        }
        setRect(craftLabel, 9.0d / scaleX, 21.0d / scaleY, 0.0d, 0.0d);
        setRect(inventoryLabel, 8.0d / scaleX, 80.0d / scaleY, 0.0d, 0.0d);
        setRect(arrow, 99.0d / scaleX, 39.0d / scaleY, 0.0d, 0.0d);
        setRect(statusLine, 102.0d / scaleX, 55.0d / scaleY,
                68.0d / scaleX, 22.0d / scaleY);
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
        if (!menu.getCarried().isEmpty() || hoveredSlot == null || !hoveredSlot.hasItem()) {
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

    private void renderCarried(GuiGraphics graphics, int mouseX, int mouseY) {
        ItemStack carried = menu.getCarried();
        if (carried.isEmpty()) {
            return;
        }
        int x = mouseX - 8;
        int y = mouseY - 8;
        graphics.pose().pushPose();
        try {
            graphics.pose().translate(0.0F, 0.0F, OVERLAY_Z);
            graphics.renderItem(carried, x, y);
            Font countFont = IClientItemExtensions.of(carried)
                    .getFont(carried, IClientItemExtensions.FontContext.ITEM_COUNT);
            graphics.renderItemDecorations(countFont == null ? font : countFont, carried, x, y);
        } finally {
            graphics.pose().popPose();
        }
    }

    private void updateControls() {
        if (sliderTrack == null || craftButton == null) {
            return;
        }
        boolean hasBatches = maxBatches > 0L && selectedBatches > 0L;
        int percent = WorkbenchBatchMath.sliderPercent(selectedBatches, maxBatches);
        sliderTrack.setInlineStyleProperty("--value", percent + "%");
        sliderTrack.setAttribute("aria-valuemax", String.valueOf(maxBatches));
        sliderTrack.setAttribute("aria-valuenow", String.valueOf(selectedBatches));
        if (hasBatches) {
            sliderTrack.getClassList().remove("disabled");
        } else {
            sliderTrack.getClassList().add("disabled");
        }
        if (sliderValue != null) {
            sliderValue.setTextContent(hasBatches
                    ? selectedBatches + " / " + maxBatches : "0 / 0");
        }
        if (scaleMax != null) {
            scaleMax.setTextContent(String.valueOf(maxBatches));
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

    private void updateOutput() {
        if (outputName == null) {
            return;
        }
        ItemStack result = getMenu().getSlot(0).getItem();
        Item icon = iconItem();
        if (result.isEmpty()) {
            outputName.setTextContent(FileExplorerText.t("informationera.workbench.no_recipe"));
            if (outputCount != null) {
                outputCount.setTextContent("");
            }
            if (icon != null) {
                icon.clearDrivenState(Item.Source.INGREDIENT);
            }
            return;
        }
        outputName.setTextContent(result.getHoverName().getString());
        if (outputCount != null) {
            outputCount.setTextContent(FileExplorerText.t(
                    "informationera.workbench.output_count", String.valueOf(result.getCount())));
        }
        if (icon != null) {
            icon.setDrivenState(result.copy(), null, false, false, Item.Source.INGREDIENT);
        }
    }

    private Item iconItem() {
        if (iconHolder == null) {
            return null;
        }
        return iconHolder.querySelector("item") instanceof Item item ? item : null;
    }

    private void handleCraftClick() {
        if (busy || maxBatches <= 0L || selectedBatches <= 0L) {
            return;
        }
        busy = true;
        craftSentAt = System.currentTimeMillis();
        setStatusText(FileExplorerText.t("informationera.workbench.crafting"));
        updateControls();
        WorkbenchClient.craft(getMenu().containerId, selectedDrive, selectedBatches);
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

    // ------------------------------------------------------------ 供料盘下拉

    private void updateDiskSelect() {
        if (diskSelect == null) {
            return;
        }
        String label = FileExplorerText.t("informationera.workbench.disk_label");
        if (diskLabel != null) {
            diskLabel.setTextContent(label);
        }
        diskSelect.setAttribute("aria-label", label);
        refreshDiskButton();
        if (diskPopupOpen) {
            rebuildDiskOptions();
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
        diskPopup.setInlineStyleProperty("width", FileExplorerController.px(button.width));
        for (int index = 0; index < diskOptions.size(); index++) {
            if (diskOptions.get(index).drive().equals(selectedDrive)) {
                diskPopup.setScrollTop(Math.max(0.0d, (index - 2) * 13.0d));
                break;
            }
        }
    }

    private void rebuildDiskOptions() {
        if (diskPopup == null) {
            return;
        }
        diskPopup.setTextContent("");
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
    }

    /** 候选集合的稳定签名；只关心身份与名称，批次数变化时原地更新文本即可。 */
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
        statusDirty = true;
        lastStatusAt = 0L;
        WorkbenchClient.requestStatus(getMenu().containerId, selectedDrive);
    }

    private static boolean isInside(Object target, Element ancestor) {
        return ancestor != null && target instanceof Element element
                && (element == ancestor || ancestor.contains(element));
    }
}
