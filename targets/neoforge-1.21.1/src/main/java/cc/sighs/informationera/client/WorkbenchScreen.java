package cc.sighs.informationera.client;

import cc.sighs.informationera.net.WorkbenchRequestType;
import cc.sighs.informationera.net.WorkbenchStatePacket;
import cc.sighs.informationera.server.workbench.WorkbenchBatchMath;
import cc.sighs.informationera.server.workbench.WorkbenchDiskChoice;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.element.Item;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 内建工作台的真实界面：原版 {@link CraftingScreen} + 它自己的 AUI 内容文档。
 *
 * <p>界面外层、槽位、配方书、ESC/关闭与容器协议全部沿用原版 {@link CraftingScreen}。
 * AUI 只叠加在合成台 GUI 右侧：供料盘下拉、选中产物、最大批次数、拖动滑条与
 * 批量合成按钮。点击面板以外的区域仍然落到原版槽位，因此玩家可以照常把配方摆进
 * 3×3 合成格；面板不会吞掉这些点击。
 *
 * <p>合成格是配方模板，批量合成由服务端逐批从磁盘取料，不会消耗模板。客户端只发送
 * 批次意图，所有配方/材料/空间校验以服务端回包为准。
 */
final class WorkbenchScreen extends CraftingScreen {

    private static final String TEMPLATE = "screens/workbench.html";
    private static final long STATUS_MIN_INTERVAL_MS = 200L;
    private static final long STATUS_REFRESH_MS = 2_000L;
    private static final long CRAFT_TIMEOUT_MS = 8_000L;

    private final Screen previousScreen;

    private Document document;
    private Element panel;
    private Element diskSelect;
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

    private long maxBatches;
    private long selectedBatches;
    private String selectedDrive = "";
    private List<WorkbenchDiskChoice.Option> diskOptions = List.of();
    private String diskSelectSignature = "";
    private boolean busy;
    private long craftSentAt;
    /** 合成回包里的结果至少保留这么久，避免紧接着的周期状态包把提示清掉。 */
    private long statusHoldUntil;
    private boolean draggingSlider;
    private long lastStatusAt;
    private boolean statusDirty;
    private List<ItemStack> lastSlots = List.of();
    private int lastLeft = Integer.MIN_VALUE;
    private int lastTop = Integer.MIN_VALUE;

    WorkbenchScreen(CraftingMenu menu, Inventory inventory, Component title, Screen previousScreen) {
        super(menu, inventory, title);
        this.previousScreen = previousScreen;
        WorkbenchClient.registerScreen(this);
    }

    @Override
    protected void init() {
        super.init();
        boolean created = document == null || !document.isActive();
        if (created) {
            document = ApricityUI.createDocument(TEMPLATE);
            if (document == null) {
                return;
            }
            document.setReloadPersistent(true);
            ExplorerTheme.apply(document);
            bindElements();
            bindEvents();
            localize();
            lastSlots = snapshotSlots();
            statusDirty = true;
            lastStatusAt = 0L;
        } else {
            document.applyViewport(false);
        }
        positionPanel();
        updateOutput();
        updateControls();
        if (created) {
            WorkbenchClient.requestStatus(getMenu().containerId, selectedDrive);
        }
    }

    @Override
    public void containerTick() {
        super.containerTick();
        if (document == null) {
            return;
        }
        if (leftPos != lastLeft || topPos != lastTop) {
            positionPanel();
        }
        updateOutput();
        long now = System.currentTimeMillis();
        if (busy && now - craftSentAt > CRAFT_TIMEOUT_MS) {
            busy = false;
            statusLine.setTextContent(FileExplorerText.t("informationera.workbench.msg.timeout"));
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
        if (leftPos != lastLeft || topPos != lastTop) {
            positionPanel();
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && minecraft != null && minecraft.screen == this) {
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
                statusLine.setTextContent(text);
                statusHoldUntil = now + 4_000L;
            }
        } else if (now >= statusHoldUntil) {
            if (!text.isEmpty()) {
                statusLine.setTextContent(text);
            } else if (packet.ok()) {
                statusLine.setTextContent("");
            }
        }
        updateDiskSelect();
        updateControls();
    }

    // ------------------------------------------------------------ 文档

    private void bindElements() {
        panel = document.getElementById("wb-panel");
        diskSelect = document.getElementById("wb-disk");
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
    }

    private void bindEvents() {
        if (diskSelect != null) {
            diskSelect.addEventListener("change", event -> onSupplyDiskChanged());
        }
        if (panel != null) {
            panel.addEventListener("mousedown", event -> {
                if (event instanceof MouseEvent mouse) {
                    mouse.consumeNative();
                }
            });
        }
        // select 的弹层由 AUI 挂到文档根节点，不在面板里；在捕获阶段消费原生事件，
        // 避免点选项时同时点到它下方的原版槽位。
        document.addEventListener("mousedown", event -> {
            if (event instanceof MouseEvent mouse && inSelectPopup(event.target)) {
                mouse.consumeNative();
            }
        }, true);
        document.addEventListener("click", event -> {
            if (event instanceof MouseEvent mouse && inSelectPopup(event.target)) {
                mouse.consumeNative();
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
        }
    }

    private void localize() {
        setText("wb-title", FileExplorerText.t("informationera.workbench.title"));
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

    private void positionPanel() {
        if (document == null || panel == null) {
            return;
        }
        var viewport = document.getViewport();
        double scale = viewport.renderScale() > 0 ? viewport.renderScale() : 1.0d;
        Size size = document.getViewportSize();
        Element.DOMRect rect = panel.getBoundingClientRect();
        double width = rect.width > 0 ? rect.width : 300.0d;
        double height = rect.height > 0 ? rect.height : 220.0d;
        double guiX = leftPos / scale;
        double guiY = topPos / scale;
        double guiWidth = imageWidth / scale;
        double gap = 8.0d / scale;
        double left = guiX + guiWidth + gap;
        if (left + width > size.width() - 4.0d) {
            left = guiX - gap - width;
        }
        left = clamp(left, 4.0d, Math.max(4.0d, size.width() - width - 4.0d));
        double top = clamp(guiY, 4.0d, Math.max(4.0d, size.height() - height - 4.0d));
        panel.setInlineStyleProperty("left", FileExplorerController.px(left));
        panel.setInlineStyleProperty("top", FileExplorerController.px(top));
        lastLeft = leftPos;
        lastTop = topPos;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    // ------------------------------------------------------------ 状态渲染

    private void updateDiskSelect() {
        if (diskSelect == null) {
            return;
        }
        String label = FileExplorerText.t("informationera.workbench.disk_label");
        if (diskLabel != null) {
            diskLabel.setTextContent(label);
        }
        diskSelect.setAttribute("aria-label", label);
        String signature = diskSignature(diskOptions);
        if (!signature.equals(diskSelectSignature)) {
            diskSelectSignature = signature;
            rebuildDiskOptions();
        }
        refreshDiskOptionLabels();
        int index = selectedOptionIndex();
        if (index >= 0 && diskSelect.getSelectedIndex() != index) {
            diskSelect.setSelectedIndex(index);
        }
    }

    private void rebuildDiskOptions() {
        diskSelect.setTextContent("");
        if (diskOptions.isEmpty()) {
            diskSelect.setDisabled(true);
            Element placeholder = document.createElement("option");
            placeholder.setAttribute("value", "");
            placeholder.setTextContent(FileExplorerText.t("informationera.workbench.no_disk"));
            diskSelect.appendChild(placeholder);
            diskSelect.setSelectedIndex(0);
            return;
        }
        diskSelect.setDisabled(false);
        for (WorkbenchDiskChoice.Option option : diskOptions) {
            Element element = document.createElement("option");
            element.setAttribute("value", option.drive());
            element.setTextContent(diskOptionLabel(option));
            diskSelect.appendChild(element);
        }
        diskSelect.setSelectedIndex(Math.max(0, selectedOptionIndex()));
    }

    private void refreshDiskOptionLabels() {
        List<Element> options = diskSelect.getOptions();
        if (options.size() != diskOptions.size()) {
            return;
        }
        for (int index = 0; index < options.size(); index++) {
            String label = diskOptionLabel(diskOptions.get(index));
            if (!label.equals(options.get(index).getTextContent())) {
                options.get(index).setTextContent(label);
            }
        }
    }

    /** 候选集合的稳定签名；只关心身份与名称，批次数变化时原地更新文本即可。 */
    private static String diskSignature(List<WorkbenchDiskChoice.Option> options) {
        StringBuilder builder = new StringBuilder();
        for (WorkbenchDiskChoice.Option option : options) {
            builder.append(option.drive()).append('\u001f').append(option.name()).append('\u001e');
        }
        return builder.toString();
    }

    /** 下拉项同时显示盘名与该盘对当前配方的可合成批次数（0 也显示）。 */
    private static String diskOptionLabel(WorkbenchDiskChoice.Option option) {
        String name = option.name() == null || option.name().isBlank()
                ? option.drive() : option.name();
        String batches = FileExplorerText.t("informationera.workbench.batches");
        return name + " · " + batches + " " + option.max();
    }

    private int selectedOptionIndex() {
        for (int index = 0; index < diskOptions.size(); index++) {
            if (diskOptions.get(index).drive().equals(selectedDrive)) {
                return index;
            }
        }
        return -1;
    }

    /** 玩家在下拉列表里选定一块盘：滑条上限与之后的批量合成只针对它。 */
    private void onSupplyDiskChanged() {
        if (diskSelect == null) {
            return;
        }
        int index = diskSelect.getSelectedIndex();
        if (index < 0 || index >= diskOptions.size()) {
            return;
        }
        String drive = diskOptions.get(index).drive();
        if (drive.equals(selectedDrive)) {
            return;
        }
        selectedDrive = drive;
        statusDirty = true;
        lastStatusAt = 0L;
        WorkbenchClient.requestStatus(getMenu().containerId, selectedDrive);
    }

    private static boolean inSelectPopup(Object target) {
        return target instanceof Element element && element.closest(".aui-select-popup") != null;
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
        if (statusLine != null) {
            statusLine.setTextContent(FileExplorerText.t("informationera.workbench.crafting"));
        }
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
}
