package cc.sighs.informationera.client;

import cc.sighs.informationera.item.ModItems;
import cc.sighs.informationera.item.StorageCardItem;
import cc.sighs.informationera.net.DiskStateHandler;
import cc.sighs.informationera.util.DeviceSlots;
import cc.sighs.informationera.util.DiskAccess;
import cc.sighs.informationera.util.ItemStacks;
import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.element.Item;
import com.sighs.apricityui.event.MouseEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.ui.Tooltip;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * 开始菜单：多张储存卡 / 多枚规则芯片与玩家背包之间的换槽。
 *
 * <p>主视图是设置页式大窗口：封面 + 左右等宽的插槽表。每一类设备都列出所有真实安装项，
 * 并在右侧永远提供一个追加空位；设备多时右列换行，整个内容区可滚动。点击指定槽进入
 * 紧凑互换页，只显示 36 个真实物品栏格子。
 *
 * <p>设备槽是服务端权威状态（{@link DiskStateHandler#device()}），物品栏是客户端镜像。
 * 换槽请求携带客户端看到的目标槽物品令牌，服务端在设备已被其它操作改变时拒绝陈旧请求，
 * 不会错换另一张卡/另一枚芯片。
 */
public final class StartMenuController {

    private static final int COLUMNS = 9;
    private static final int MAIN_ROWS = 3;
    private static final int MAIN_SLOTS = COLUMNS * MAIN_ROWS;
    private static final int HOTBAR_SLOTS = 9;
    private static final int SLOT_SIZE = 32;
    private static final int SLOT_GAP = 4;
    /** 主背包与快捷栏之间额外保留的逻辑像素；没有分割线。 */
    private static final int INVENTORY_EXTRA_GAP = 5;

    /** 格子里的物品图标尺寸。 */
    private static final int ICON_SIZE = 24;

    private static final String KIND_CARD = "card";
    private static final String KIND_CHIP = "path";
    private static final String KIND_ANCHOR = "anchor";

    private static final String TEMPLATE = "screens/start-menu.html";

    private static Document document;
    private static Element contentHost;
    private static Element windowTitle;
    private static Element windowDisk;
    private static DesktopWindow windowSession;

    /** 是否处于物品栏视图。 */
    private static boolean inventoryMode;
    /** 物品栏视图里被选中的设备槽标识，例如 {@code card0} / {@code path2}。 */
    private static String selectedSlot = "";
    /** 点开该槽时看到的物品令牌；空槽（追加位）为空串。 */
    private static String selectedSlotToken = "";

    private static int languageVersion = -1;

    private StartMenuController() {
    }

    static boolean isOpen() {
        return windowSession != null;
    }

    static void applyTheme() {
        if (document != null) {
            ExplorerTheme.apply(document);
        }
    }

    /** 打开单实例开始菜单窗口；已存在时恢复并聚焦。 */
    static void open() {
        if (!DesktopScreenGate.isVisible()) {
            return;
        }
        if (windowSession != null) {
            DesktopWindowManager.restore(windowSession);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !DiskAccess.canConvert(mc.player)) {
            return;
        }
        document = ApricityUI.createDocument(TEMPLATE);
        if (document == null) {
            return;
        }
        document.setReloadPersistent(true);
        ExplorerTheme.apply(document);
        GuideHelp.install(document);
        contentHost = document.getElementById("sm-content");
        windowTitle = document.getElementById("sm-title");
        windowDisk = document.getElementById("sm-disk");
        inventoryMode = false;
        selectedSlot = "";
        selectedSlotToken = "";
        languageVersion = ExplorerKeywordIndex.languageVersion();
        windowSession = new DesktopWindow(DesktopWindowKind.START_MENU, new DesktopWindow.Delegate() {
            @Override
            public String taskbarTitle() {
                return FileExplorerText.t("informationera.start.title");
            }

            @Override
            public String taskbarSubtitle() {
                return diskLabel(DiskStateHandler.device());
            }

            @Override
            public void onVisibilityChanged(boolean visible) {
                if (!visible) {
                    StartMenuItemTooltip.hide(null);
                    Tooltip.hide(document);
                }
            }

            @Override
            public void onCloseRequested(DesktopWindow ignored) {
                close();
            }

            @Override
            public void onClosed(DesktopWindow ignored) {
                resetFields();
            }
        });
        windowSession.mount(document, document.getElementById("sm-window"),
                document.getElementById("sm-titlebar"), document.getElementById("sm-min"),
                document.getElementById("sm-max"), document.getElementById("sm-close"));
        DesktopWindowManager.register(windowSession);
        render();
    }

    static void close() {
        DesktopWindow session = windowSession;
        if (session != null) {
            session.closeNow();
            return;
        }
        if (document != null) {
            document.remove();
        }
        resetFields();
        StartMenuItemTooltip.hide(null);
    }

    private static void resetFields() {
        Tooltip.hide(document);
        document = null;
        contentHost = null;
        windowTitle = null;
        windowDisk = null;
        windowSession = null;
        inventoryMode = false;
        selectedSlot = "";
        selectedSlotToken = "";
        StartMenuItemTooltip.hide(null);
    }

    /** 服务端状态更新后重画：插卡、换槽的结果都在这里体现。 */
    static void refresh() {
        if (windowSession != null) {
            render();
        }
    }

    /** 每客户端 tick：语言切换时重画，并刷新原生物品提示。 */
    static void tick() {
        if (windowSession == null) {
            StartMenuItemTooltip.hide(null);
            return;
        }
        int version = ExplorerKeywordIndex.languageVersion();
        if (version != languageVersion) {
            languageVersion = version;
            render();
            return;
        }
        updateTooltip();
    }

    private static void render() {
        Element host = contentHost;
        if (host == null) {
            return;
        }
        Tooltip.hide(document);
        DeviceSlots device = DiskStateHandler.device();
        boolean compact = inventoryMode && !selectedSlot.isEmpty();
        StringBuilder sb = new StringBuilder();
        if (compact) {
            appendPickerTitlebar(sb);
            appendInventoryView(sb);
        } else {
            sb.append("<div class=\"fe-start-content\">");
            appendDeviceView(sb, device);
            sb.append("</div>");
        }
        host.setInnerHTML(sb.toString());
        GuideHelp.localize(document);
        if (compact) {
            host.getClassList().add("fe-start-content-compact-host");
        } else {
            host.getClassList().remove("fe-start-content-compact-host");
        }
        String title = FileExplorerText.t("informationera.start.title");
        String disk = diskLabel(device);
        if (windowTitle != null) {
            windowTitle.setTextContent(title);
        }
        if (windowDisk != null) {
            windowDisk.setTextContent(disk);
        }
        if (windowSession != null) {
            windowSession.setTaskbarTitle(title);
            windowSession.setTaskbarSubtitle(disk);
        }
        bindSlots();
        driveIcons();
        StartMenuItemTooltip.hide(null);
    }

    // ------------------------------------------------------------ 主视图

    private static void appendDeviceView(StringBuilder sb, DeviceSlots device) {
        sb.append("<div class=\"fe-start-cover\">")
          .append("<texture class=\"fe-start-cover-img\" src=\"informationera:textures/gui/cover.png\"")
          .append(" style=\"width:256px;height:160px;\"></texture>")
          .append("</div>");

        sb.append("<div class=\"fe-start-table\" role=\"table\">")
          .append("<div class=\"fe-start-table-row fe-start-table-head\" role=\"row\">")
          .append("<div class=\"fe-start-table-name\" role=\"columnheader\">")
          .append(escape(FileExplorerText.t("informationera.start.name_column"))).append("</div>")
          .append("<div class=\"fe-start-table-slot\" role=\"columnheader\">")
          .append(escape(FileExplorerText.t("informationera.start.slot_column"))).append("</div>")
          .append("</div>");
        appendInstallRow(sb, KIND_CARD, "informationera.start.item.storage_card", device.cards());
        appendInstallRow(sb, KIND_CHIP, "informationera.start.item.path_rule_chip", device.chips());
        appendAnchorRow(sb, device.locatorAnchor());
        sb.append("</div>");

        if (device.cardCount() == 0) {
            sb.append("<div class=\"fe-start-hint\">")
              .append(escape(FileExplorerText.t("informationera.start.no_card_hint")))
              .append(" <button class=\"guide-help-link\" type=\"button\" data-guide-topic=\"")
              .append(GuideTopic.STORAGE_CARD.token()).append("\" data-guide-label-key=\"")
              .append(GuideTopic.STORAGE_CARD.labelKey()).append("\" data-guide-text=\"1\">")
              .append(escape(FileExplorerText.t(GuideTopic.STORAGE_CARD.labelKey())))
              .append("</button></div>");
        }
        if (device.chipCount() > 0 && !PathRulesController.lastInitialized()) {
            sb.append("<button class=\"fe-start-chip-init button button-normal button-small\" type=\"button\">")
              .append(escape(FileExplorerText.t("informationera.rules.init_title"))).append("</button>");
        }
        sb.append("<div class=\"fe-start-hint\">")
          .append(escape(FileExplorerText.t("informationera.start.slot_hint"))).append("</div>");
    }

    private static void appendInstallRow(StringBuilder sb, String kind, String nameKey,
                                         List<ItemStack> stacks) {
        sb.append("<div class=\"fe-start-table-row\" role=\"row\">")
          .append("<div class=\"fe-start-table-name\" role=\"cell\">")
          .append(escape(FileExplorerText.t(nameKey))).append("</div>")
          .append("<div class=\"fe-start-table-slot\" role=\"cell\">")
          .append("<div class=\"fe-start-install-list\">");
        for (int i = 0; i < stacks.size(); i++) {
            appendInstalledSlot(sb, kind, i, stacks.get(i), nameKey);
        }
        appendAppendSlot(sb, kind, stacks.size(), nameKey);
        sb.append("</div></div></div>");
    }

    private static void appendInstalledSlot(StringBuilder sb, String kind, int index,
                                            ItemStack stack, String nameKey) {
        boolean valid = slotAccepts(kind, stack);
        sb.append("<div class=\"fe-start-slot slot fe-start-device-slot");
        if (valid && !stack.isEmpty()) {
            sb.append(" fe-start-tip");
        }
        sb.append("\" data-slot=\"").append(kind).append(index)
          .append("\" role=\"button\" tabindex=\"0\" aria-label=\"")
          .append(escape(FileExplorerText.t(nameKey))).append(" ")
          .append(index + 1).append("\">");
        if (valid && !stack.isEmpty()) {
            sb.append(iconHtml());
        }
        sb.append("</div>");
    }

    private static void appendAppendSlot(StringBuilder sb, String kind, int index, String nameKey) {
        sb.append("<div class=\"fe-start-slot slot fe-start-device-slot fe-start-append\" data-slot=\"")
          .append(kind).append(index).append("\" role=\"button\" tabindex=\"0\" aria-label=\"")
          .append(escape(FileExplorerText.t(nameKey))).append(" +1\">")
          .append("<span class=\"fe-start-append-mark\">+</span></div>");
    }

    /** 定位锚只有唯一一个真实槽位：没有追加位，也不允许第二个。 */
    private static void appendAnchorRow(StringBuilder sb, ItemStack current) {
        boolean valid = slotAccepts(KIND_ANCHOR, current);
        sb.append("<div class=\"fe-start-table-row\" role=\"row\">")
          .append("<div class=\"fe-start-table-name\" role=\"cell\">")
          .append(escape(FileExplorerText.t("item.informationera.locator_anchor"))).append("</div>")
          .append("<div class=\"fe-start-table-slot\" role=\"cell\">")
          .append("<div class=\"fe-start-slot slot fe-start-device-slot");
        if (valid && !current.isEmpty()) {
            sb.append(" fe-start-tip");
        }
        sb.append("\" data-slot=\"").append(KIND_ANCHOR)
          .append("\" role=\"button\" tabindex=\"0\" aria-label=\"")
          .append(escape(FileExplorerText.t("item.informationera.locator_anchor"))).append("\">");
        if (valid && !current.isEmpty()) {
            sb.append(iconHtml());
        }
        sb.append("</div></div></div>");
    }

    // ------------------------------------------------------------ 紧凑互换页

    /**
     * 互换页只保留返回入口；关闭由统一窗口标题栏负责。
     */
    private static void appendPickerTitlebar(StringBuilder sb) {
        sb.append("<div class=\"fe-titlebar fe-start-titlebar fe-start-pickerbar\">")
          .append("<button class=\"fe-window-btn fe-start-back icon-button\" type=\"button\" aria-label=\"")
          .append(escape(FileExplorerText.t("informationera.start.back"))).append("\">")
          .append("<svg viewBox=\"0 0 24 24\"><path d=\"M15 5L8 12l7 7\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\"/></svg>")
          .append("</button>")
          .append("<span class=\"fe-start-picker-spacer\"></span>")
          .append("</div>");
    }

    private static void appendInventoryView(StringBuilder sb) {
        sb.append("<div class=\"fe-start-content fe-start-content-compact\">");
        appendInventoryGrid(sb, 9, MAIN_SLOTS);
        sb.append("<div class=\"fe-start-inv-gap\"></div>");
        appendInventoryGrid(sb, 0, HOTBAR_SLOTS);
        sb.append("</div>");
    }

    private static void appendInventoryGrid(StringBuilder sb, int start, int count) {
        Inventory inventory = playerInventory();
        sb.append("<div class=\"fe-start-inv-grid\">");
        for (int i = 0; i < count; i++) {
            appendInventoryCell(sb, start + i, inventory);
        }
        sb.append("</div>");
    }

    /**
     * 单个真实物品栏格子。
     *
     * <p>空槽保留真实下标，点击可以卸下设备槽物品；能接收的物品画图标并挂 tooltip；
     * 其它物品直接渲染成无图标、无下标、无提示的占位格——既不响应点击，也不会漏出 tooltip。
     */
    private static void appendInventoryCell(StringBuilder sb, int index, Inventory inventory) {
        ItemStack stack = inventory == null ? ItemStack.EMPTY : inventory.getItem(index);
        if (stack.isEmpty()) {
            sb.append("<div class=\"fe-start-slot slot fe-start-inv-slot fe-start-inv-empty\" data-inv=\"")
              .append(index).append("\"></div>");
            return;
        }
        if (!slotAccepts(selectedSlot, stack)) {
            sb.append("<div class=\"fe-start-slot slot fe-start-inv-slot fe-start-inv-hidden\" aria-hidden=\"true\"></div>");
            return;
        }
        sb.append("<div class=\"fe-start-slot slot fe-start-inv-slot fe-start-tip\" data-inv=\"")
          .append(index).append("\">").append(iconHtml()).append("</div>");
    }

    // ------------------------------------------------------------ 绑定与数据

    /** 重画之后元素是新的，监听器必须重新挂。 */
    private static void bindSlots() {
        Element panel = panel();
        if (panel == null) {
            return;
        }
        Element backButton = panel.querySelector(".fe-start-back");
        if (backButton != null) {
            backButton.addEventListener("click", e -> {
                consume(e);
                inventoryMode = false;
                selectedSlot = "";
                selectedSlotToken = "";
                render();
            });
        }
        Element initButton = panel.querySelector(".fe-start-chip-init");
        if (initButton != null) {
            initButton.addEventListener("click", e -> {
                consume(e);
                close();
                PathRuleChipInitPrompt.showForCurrentChip();
            });
        }
        List<Element> slots = document() == null ? null : document().querySelectorAll(".fe-start-slot");
        if (slots == null) {
            return;
        }
        for (Element slot : slots) {
            String slotId = slot.getAttribute("data-slot");
            String inventoryIndex = slot.getAttribute("data-inv");
            if (slotId == null && inventoryIndex == null) {
                continue;
            }
            slot.addEventListener("click", e -> {
                consume(e);
                if (inventoryIndex != null) {
                    onInventoryClick(parseInt(inventoryIndex, -1));
                } else if (slotId != null) {
                    onDeviceSlotClick(slotId);
                }
            });
            // 空设备槽没有物品可以走原版提示，用窗口内的可见悬停说明安装动作与前置。
            // 已安装的槽继续使用物品自身的原版 tooltip，避免两套提示叠在一起。
            if (inventoryIndex == null && slotId != null && stackFor(slot).isEmpty()) {
                String hint = slotHintKey(slotId);
                if (hint != null) {
                    Tooltip.bindTranslation(slot, hint);
                }
            }
        }
    }

    private static String slotHintKey(String slotId) {
        String kind = slotKind(slotId);
        if (KIND_CARD.equals(kind)) {
            return "informationera.start.empty_card_hint";
        }
        if (KIND_CHIP.equals(kind)) {
            return "informationera.start.empty_chip_hint";
        }
        if (KIND_ANCHOR.equals(kind)) {
            return "informationera.start.empty_anchor_hint";
        }
        return null;
    }

    /** 点设备槽：切到物品栏视图，等玩家挑一个格子来互换。 */
    private static void onDeviceSlotClick(String slotId) {
        if (slotKind(slotId) == null) {
            return;
        }
        ItemStack current = deviceStackAt(slotId);
        String kind = slotKind(slotId);
        int index = slotIndex(slotId, kind);
        int count = KIND_CARD.equals(kind) ? DiskStateHandler.device().cardCount()
                : KIND_CHIP.equals(kind) ? DiskStateHandler.device().chipCount() : 1;
        selectedSlot = slotId;
        selectedSlotToken = KIND_ANCHOR.equals(kind) || index != count
                ? tokenOf(current) : DeviceSlots.APPEND_TOKEN;
        inventoryMode = true;
        render();
    }

    /** 点物品栏格子：与刚才选中的设备槽互换。不可交互的物品没有格子可点。 */
    private static void onInventoryClick(int inventoryIndex) {
        if (inventoryIndex < 0 || selectedSlot.isEmpty()) {
            return;
        }
        Inventory inventory = playerInventory();
        if (inventory == null || inventoryIndex >= inventory.getContainerSize()) {
            return;
        }
        ItemStack stack = inventory.getItem(inventoryIndex);
        if (!stack.isEmpty() && !slotAccepts(selectedSlot, stack)) {
            return;
        }
        DiskClient.swapSlot(selectedSlot, inventoryIndex, selectedSlotToken);
        // 立刻回到设备视图，服务端状态回来时会重画成换过之后的样子。
        inventoryMode = false;
        selectedSlot = "";
        selectedSlotToken = "";
        render();
    }

    /**
     * 槽位是否接收这件物品：卡槽只收储存卡；芯片槽只收数量为 1 的规则芯片。
     * {@code slotId} 可以是 {@code cardN}/{@code pathN}，也可以是不带下标的旧别名。
     */
    private static boolean slotAccepts(String slotId, ItemStack stack) {
        if (slotId == null || stack == null || stack.isEmpty()) {
            return false;
        }
        if (slotKind(slotId) == KIND_CARD) {
            return stack.getItem() instanceof StorageCardItem;
        }
        if (slotKind(slotId) == KIND_CHIP) {
            return stack.is(ModItems.PATH_RULE_CHIP.get()) && stack.getCount() == 1;
        }
        if (slotKind(slotId) == KIND_ANCHOR) {
            return stack.is(ModItems.LOCATOR_ANCHOR.get()) && stack.getCount() == 1;
        }
        return false;
    }

    /** 槽位种类：{@code card} 或 {@code path}；不是这两类返回 null。 */
    private static String slotKind(String slotId) {
        if (slotId == null) {
            return null;
        }
        if (slotId.equals(KIND_CARD) || slotId.startsWith(KIND_CARD)) {
            return KIND_CARD;
        }
        if (slotId.equals(KIND_CHIP) || slotId.startsWith(KIND_CHIP)) {
            return KIND_CHIP;
        }
        if (slotId.equals(KIND_ANCHOR)) {
            return KIND_ANCHOR;
        }
        return null;
    }

    private static int slotIndex(String slotId, String kind) {
        if (slotId == null || kind == null || !slotId.startsWith(kind)) {
            return -1;
        }
        if (slotId.length() == kind.length()) {
            return 0;
        }
        return parseInt(slotId.substring(kind.length()), -1);
    }

    private static ItemStack deviceStackAt(String slotId) {
        String kind = slotKind(slotId);
        if (kind == null) {
            return ItemStack.EMPTY;
        }
        int index = slotIndex(slotId, kind);
        if (index < 0) {
            return ItemStack.EMPTY;
        }
        DeviceSlots device = DiskStateHandler.device();
        if (KIND_CARD.equals(kind)) {
            return device.cardAt(index);
        }
        if (KIND_ANCHOR.equals(kind)) {
            return device.locatorAnchor();
        }
        return device.chipAt(index);
    }

    private static String tokenOf(ItemStack stack) {
        Minecraft mc = Minecraft.getInstance();
        if (stack == null || stack.isEmpty() || mc.level == null) {
            return "";
        }
        return ItemStacks.tokenOf(stack, mc.level.registryAccess());
    }

    /** 把真实物品栈喂给每个格子里的 {@code <item>} 元素；这一步必须在 DOM 建好之后做。 */
    private static void driveIcons() {
        Document document = document();
        if (document == null) {
            return;
        }
        List<Element> cells = document.querySelectorAll(".fe-start-slot");
        if (cells == null) {
            return;
        }
        for (Element cell : cells) {
            Element iconSlot = cell.querySelector(".fe-start-icon");
            if (iconSlot == null) {
                continue;
            }
            Element child = iconSlot.querySelector("item");
            if (!(child instanceof Item item)) {
                continue;
            }
            ItemStack stack = stackFor(cell);
            if (stack.isEmpty()) {
                continue;
            }
            item.setDrivenState(stack, null, false, false, Item.Source.INGREDIENT);
        }
    }

    private static ItemStack stackFor(Element cell) {
        String inventoryIndex = cell.getAttribute("data-inv");
        if (inventoryIndex != null) {
            Inventory inventory = playerInventory();
            int index = parseInt(inventoryIndex, -1);
            if (inventory == null || index < 0 || index >= inventory.getContainerSize()) {
                return ItemStack.EMPTY;
            }
            ItemStack stack = inventory.getItem(index);
            return slotAccepts(selectedSlot, stack) ? stack : ItemStack.EMPTY;
        }
        String slotId = cell.getAttribute("data-slot");
        if (slotId == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = deviceStackAt(slotId);
        return slotAccepts(slotId, stack) ? stack : ItemStack.EMPTY;
    }

    /** 悬停到可交互物品上时显示原版 tooltip；被隐藏的物品没有 fe-start-tip，不会触发。 */
    private static void updateTooltip() {
        Document document = document();
        if (document == null || windowSession == null) {
            StartMenuItemTooltip.hide(null);
            return;
        }
        List<Element> tips = document.querySelectorAll(".fe-start-slot.fe-start-tip");
        if (tips != null) {
            for (Element cell : tips) {
                if (!isHovered(cell)) {
                    continue;
                }
                ItemStack stack = stackFor(cell);
                if (stack.isEmpty()) {
                    continue;
                }
                StartMenuItemTooltip.show(cell, stack);
                return;
            }
        }
        StartMenuItemTooltip.hide(null);
    }

    /** 悬停可能标在格子本身，也可能标在格子里的 {@code <item>} 上。 */
    static boolean isHovered(Element cell) {
        if (cell == null) {
            return false;
        }
        if (cell.isHover) {
            return true;
        }
        Element item = cell.querySelector("item");
        return item != null && item.isHover;
    }

    // ------------------------------------------------------------ 文案与工具

    /** 面板标题上显示的磁盘名：没插卡就明说。 */
    private static String diskLabel(DeviceSlots device) {
        if (device.cardCount() == 0) {
            if (!DiskStateHandler.extraDrives().isEmpty()) {
                return DiskStateHandler.extraDrives().get(0).name();
            }
            return FileExplorerText.t("informationera.start.no_disk");
        }
        if (DiskStateHandler.mirror() == null) {
            return "";
        }
        return DiskStateHandler.mirror().diskName();
    }

    /** 格子里的物品图标：{@code <item>} 只会按 16px 画，所以对元素做 CSS 缩放把图标放大到格子大小。 */
    private static String iconHtml() {
        return "<span class=\"fe-start-icon\""
                + " style=\"width:" + ICON_SIZE + "px;height:" + ICON_SIZE + "px\">"
                + "<item interactive=\"0\" style=\"width:" + ICON_SIZE + "px;height:" + ICON_SIZE + "px;"
                + "transform:scale(" + FileExplorerController.iconScaleFor(ICON_SIZE)
                + ");transform-origin:50% 50%\"></item></span>";
    }

    /** 面板里的点击不该穿透到游戏界面。 */
    private static void consume(com.sighs.apricityui.event.Event event) {
        if (event instanceof MouseEvent mouse) {
            mouse.consumeNative();
        }
    }

    private static Inventory playerInventory() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player == null ? null : mc.player.getInventory();
    }

    private static Element panel() {
        return contentHost;
    }

    private static Document document() {
        return document;
    }

    private static String escape(String text) {
        return FileExplorerController.escape(text);
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
