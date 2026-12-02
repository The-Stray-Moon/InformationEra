package cc.sighs.informationera.client;

import cc.sighs.informationera.InformationEraNeoForge121;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;
import cc.sighs.informationera.net.DiskStateHandler;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/**
 * 在物品提示框末尾追加已同步的磁盘数量。
 *
 * <p>JEI 和 EMI 构造物品提示时都会调用 {@link ItemStack#getTooltipLines}，因此同一个
 * 事件既覆盖原版物品提示，也覆盖两个配方浏览器的配方页与物品列表。数量只读
 * {@link DiskStateHandler#mirror()} 这份服务端权威镜像，不在客户端伪造库存。
 *
 * <p>没有磁盘状态、物品解析失败或配置关闭时不添加；添加前按可见文本去重，避免同一行
 * 被重复追加。
 */
@EventBusSubscriber(modid = InformationEraNeoForge121.MOD_ID, value = Dist.CLIENT)
public final class DiskCountTooltip {

    private DiskCountTooltip() {
    }

    @SubscribeEvent
    public static void onItemTooltip(ItemTooltipEvent event) {
        if (!ExplorerPreferences.showDiskCountInTooltips()) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (stack == null || stack.isEmpty()) {
            return;
        }
        PlayerDisk disk = DiskStateHandler.mirror();
        if (disk == null) {
            return;
        }
        HolderLookup.Provider registries = event.getContext().registries();
        if (registries == null) {
            registries = DiskClient.registryProvider();
        }
        ItemKey key = ItemStacks.keyOf(stack, registries);
        if (key == null) {
            return;
        }
        long count = disk.quantityOf(key);
        if (count < 0L) {
            return;
        }
        Component line = Component.translatable("informationera.tooltip.disk_count", count)
                .withStyle(ChatFormatting.GRAY);
        String rendered = line.getString();
        for (Component existing : event.getToolTip()) {
            if (rendered.equals(existing.getString())) {
                return;
            }
        }
        event.getToolTip().add(line);
    }
}
