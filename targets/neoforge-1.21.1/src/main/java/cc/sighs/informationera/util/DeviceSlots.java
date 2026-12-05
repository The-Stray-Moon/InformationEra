package cc.sighs.informationera.util;

import cc.sighs.informationera.disk.ItemKey;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 开始菜单设备里的插槽内容：多张储存卡、多枚规则芯片、唯一的定位锚，以及原有的功能模块槽。
 *
 * <p>服务端按玩家 uuid 保存一份，客户端拿到的是同一格式的只读镜像，所以编解码只写在这里
 * 一处、两边共用。行格式（字段用制表符分隔，组件 SNBT 放最后一段）：
 *
 * <pre>
 * c&lt;TAB&gt;...         第一张卡（旧存档兼容）
 * c&lt;n&gt;&lt;TAB&gt;...      第 n 张卡（n ≥ 1）
 * p&lt;TAB&gt;...         第一枚芯片（旧存档兼容）
 * p&lt;n&gt;&lt;TAB&gt;...      第 n 枚芯片（n ≥ 1）
 * a&lt;TAB&gt;...         定位锚（唯一）
 * m&lt;n&gt;&lt;TAB&gt;...      功能模块 n
 * </pre>
 *
 * 空槽不写行，因此解码后列表只保留真实安装的物品；旧存档只写 {@code c}/{@code p}，
 * 解码后自然落到下标 0。列表始终紧凑，删除中间项会前移后续项。
 */
public final class DeviceSlots {

    /** 功能模块区的槽位数。 */
    public static final int MODULE_SLOTS = 2;
    /** 换槽请求里「这个槽是右侧追加空位」的令牌，与服务端槽位形状一起校验。 */
    public static final String APPEND_TOKEN = "@append";

    private static final String CARD_KIND = "c";
    private static final String CHIP_KIND = "p";
    private static final String MODULE_KIND = "m";
    private static final String ANCHOR_KIND = "a";
    private static final char FIELD_SEP = '\t';

    private final List<ItemStack> cards = new ArrayList<>();
    private final List<ItemStack> chips = new ArrayList<>();
    private final List<ItemStack> modules = new ArrayList<>(MODULE_SLOTS);
    private ItemStack locatorAnchor = ItemStack.EMPTY;

    public DeviceSlots() {
        for (int i = 0; i < MODULE_SLOTS; i++) {
            modules.add(ItemStack.EMPTY);
        }
    }

    // ------------------------------------------------------------ 储存卡

    /** 插卡区第一张卡；空表示一张卡都没有。 */
    public ItemStack card() {
        return cardAt(0);
    }

    /** 旧接口：替换第一张卡；传空等于删除第一张。 */
    public void setCard(ItemStack stack) {
        setCardAt(0, stack);
    }

    public List<ItemStack> cards() {
        return Collections.unmodifiableList(cards);
    }

    public int cardCount() {
        return cards.size();
    }

    public ItemStack cardAt(int index) {
        return index >= 0 && index < cards.size() ? cards.get(index) : ItemStack.EMPTY;
    }
    /** 设置/追加卡；下标必须连续。传空删除该项并前移后续项。 */
    public void setCardAt(int index, ItemStack stack) {
        setAt(cards, index, stack);
    }

    public int addCard(ItemStack stack) {
        setCardAt(cards.size(), stack);
        return cards.size() - 1;
    }

    // ------------------------------------------------------------ 规则芯片

    /** 第一枚规则芯片；空表示没有芯片。 */
    public ItemStack pathRuleChip() {
        return chipAt(0);
    }

    /** 旧接口：替换第一枚芯片；传空等于删除第一枚。 */
    public void setPathRuleChip(ItemStack stack) {
        setChipAt(0, stack);
    }

    public List<ItemStack> chips() {
        return Collections.unmodifiableList(chips);
    }

    public int chipCount() {
        return chips.size();
    }

    public ItemStack chipAt(int index) {
        return index >= 0 && index < chips.size() ? chips.get(index) : ItemStack.EMPTY;
    }

    public void setChipAt(int index, ItemStack stack) {
        setAt(chips, index, stack);
    }

    public int addChip(ItemStack stack) {
        setChipAt(chips.size(), stack);
        return chips.size() - 1;
    }

    // ------------------------------------------------------------ 定位锚

    /** 第三行唯一的定位锚安装项；空表示未安装。 */
    public ItemStack locatorAnchor() {
        return locatorAnchor;
    }

    public void setLocatorAnchor(ItemStack stack) {
        locatorAnchor = stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }

    // ------------------------------------------------------------ 功能模块

    public List<ItemStack> modules() {
        return Collections.unmodifiableList(modules);
    }

    public ItemStack module(int index) {
        return index >= 0 && index < modules.size() ? modules.get(index) : ItemStack.EMPTY;
    }

    public void setModule(int index, ItemStack stack) {
        if (index >= 0 && index < modules.size()) {
            modules.set(index, stack == null ? ItemStack.EMPTY : stack);
        }
    }

    // ------------------------------------------------------------ 编解码

    public String encode(HolderLookup.Provider registries) {
        StringBuilder sb = new StringBuilder();
        appendLine(sb, CARD_KIND, cardAt(0), registries);
        for (int i = 1; i < cards.size(); i++) {
            appendLine(sb, CARD_KIND + i, cards.get(i), registries);
        }
        appendLine(sb, CHIP_KIND, chipAt(0), registries);
        for (int i = 1; i < chips.size(); i++) {
            appendLine(sb, CHIP_KIND + i, chips.get(i), registries);
        }
        appendLine(sb, ANCHOR_KIND, locatorAnchor, registries);
        for (int i = 0; i < modules.size(); i++) {
            appendLine(sb, MODULE_KIND + i, modules.get(i), registries);
        }
        return sb.toString();
    }

    /**
     * 解码；空串或坏行一律跳过，返回一个槽位全空的设备。
     *
     * <p>旧存档只有 {@code c}/{@code p} 无下标行，映射到下标 0，因此单槽数据无损迁移；
     * 新存档的 {@code c1}/{@code p1} 继续按序号追加。解码按真实序号收集后排序重建，
     * 乱序行/空洞/可变长度都不会被静默截掉；只有无法解析或空物品的行才跳过。
     */
    public static DeviceSlots decode(String encoded, HolderLookup.Provider registries) {
        DeviceSlots slots = new DeviceSlots();
        if (encoded == null || encoded.isEmpty()) {
            return slots;
        }
        java.util.TreeMap<Integer, ItemStack> cardEntries = new java.util.TreeMap<>();
        java.util.TreeMap<Integer, ItemStack> chipEntries = new java.util.TreeMap<>();
        for (String line : encoded.split("\n")) {
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = line.split(String.valueOf(FIELD_SEP), 4);
            if (parts.length < 4) {
                continue;
            }
            ItemStack stack = stackOf(parts[1], parts[2], parts[3], registries);
            if (stack.isEmpty()) {
                continue;
            }
            String kind = parts[0];
            if (ANCHOR_KIND.equals(kind)) {
                slots.setLocatorAnchor(stack);
            } else if (CARD_KIND.equals(kind)) {
                cardEntries.put(0, stack);
            } else if (CHIP_KIND.equals(kind)) {
                chipEntries.put(0, stack);
            } else if (kind.startsWith(CARD_KIND)) {
                int index = parseInt(kind.substring(CARD_KIND.length()), -1);
                if (index >= 0) {
                    cardEntries.put(index, stack);
                }
            } else if (kind.startsWith(CHIP_KIND)) {
                int index = parseInt(kind.substring(CHIP_KIND.length()), -1);
                if (index >= 0) {
                    chipEntries.put(index, stack);
                }
            } else if (kind.startsWith(MODULE_KIND)) {
                slots.setModule(parseInt(kind.substring(MODULE_KIND.length()), -1), stack);
            }
        }
        slots.cards.addAll(cardEntries.values());
        slots.chips.addAll(chipEntries.values());
        return slots;
    }

    private static void setAt(List<ItemStack> list, int index, ItemStack stack) {
        boolean empty = stack == null || stack.isEmpty();
        if (index < 0 || index > list.size()) {
            return;
        }
        if (empty) {
            if (index < list.size()) {
                list.remove(index);
            }
            return;
        }
        if (index == list.size()) {
            list.add(stack.copy());
            return;
        }
        list.set(index, stack.copy());
    }

    private static void appendLine(StringBuilder sb, String kind, ItemStack stack, HolderLookup.Provider registries) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        ItemKey key = ItemStacks.keyOf(stack, registries);
        if (key == null) {
            return;
        }
        sb.append(kind).append(FIELD_SEP).append(key.itemId()).append(FIELD_SEP)
          .append(stack.getCount()).append(FIELD_SEP).append(key.nbt()).append('\n');
    }

    private static ItemStack stackOf(String itemId, String countText, String nbt, HolderLookup.Provider registries) {
        if (itemId == null || itemId.isEmpty()) {
            return ItemStack.EMPTY;
        }
        int count = parseInt(countText, 1);
        if (count <= 0) {
            return ItemStack.EMPTY;
        }
        return ItemStacks.stackOf(new ItemKey(itemId, nbt == null ? "" : nbt), count, registries);
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
