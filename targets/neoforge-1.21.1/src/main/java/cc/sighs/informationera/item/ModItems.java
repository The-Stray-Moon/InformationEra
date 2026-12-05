package cc.sighs.informationera.item;

import cc.sighs.informationera.InformationEraNeoForge121;
import cc.sighs.informationera.block.ModBlocks;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 本模组的物品注册。
 *
 * <p>所有物品都在这里定义、只注册一次，服务端和客户端都要注册——少了客户端那一半，
 * 物品栏里的图标就渲染不出来。
 */
public final class ModItems {

    private ModItems() {
    }

    public static final DeferredRegister.Items ITEMS =
            DeferredRegister.createItems(InformationEraNeoForge121.MOD_ID);

    /** 储存卡：一块信息磁盘的载体，单张携带，插进设备后资源管理器才可用。 */
    public static final DeferredItem<StorageCardItem> STORAGE_CARD = ITEMS.registerItem(
            "storage_card", StorageCardItem::new, new Item.Properties().stacksTo(1));

    /** 自动分类规则设备芯片。 */
    public static final DeferredItem<PathRuleChipItem> PATH_RULE_CHIP = ITEMS.registerItem(
            "path_rule_chip", PathRuleChipItem::new, new Item.Properties().stacksTo(1));

    /** 储存发生器方块物品；显示名只来自语言文件。 */
    public static final DeferredItem<BlockItem> STORAGE_GENERATOR = ITEMS.registerSimpleBlockItem(
            "storage_generator", ModBlocks.STORAGE_GENERATOR::get);

    /** 定位锚：装入开始菜单设备槽后启用共享磁盘与发生器网络访问。 */
    public static final DeferredItem<LocatorAnchorItem> LOCATOR_ANCHOR = ITEMS.registerItem(
            "locator_anchor", LocatorAnchorItem::new, new Item.Properties().stacksTo(1));

    /** 量子坍缩反应炉：核心饰品，一次只带一个。 */
    public static final DeferredItem<QuantumCollapseReactorItem> QUANTUM_COLLAPSE_REACTOR = ITEMS.registerItem(
            "quantum_collapse_reactor", QuantumCollapseReactorItem::new, new Item.Properties().stacksTo(1));

    public static void register(IEventBus modEventBus) {
        ITEMS.register(modEventBus);
        ModDataComponents.register(modEventBus);
        modEventBus.addListener(ModItems::addToCreativeTab);
    }

    /** 放进原版的「工具与实用物品」页，省得只能用指令拿。 */
    private static void addToCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(STORAGE_CARD);
            event.accept(PATH_RULE_CHIP);
            event.accept(STORAGE_GENERATOR);
            event.accept(LOCATOR_ANCHOR);
            event.accept(QUANTUM_COLLAPSE_REACTOR);
        }
    }
}
