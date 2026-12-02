package cc.sighs.informationera.server.backpack;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.ItemDiskProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * 精妙背包的内置物品磁盘解析器。
 *
 * <p>本类只通过 {@link BackpackDrives} 的可选依赖闸门访问精妙背包；未安装模组或配置关闭时
 * 根本不会被注册。它不向公开 API 暴露 {@code BackpackWrapper}/{@code InventoryHandler}，
 * 真实存取仍走背包自己的完整 handler，嵌套检查保持 fail-closed。
 */
public final class BackpackItemDiskProvider implements ItemDiskProvider {

    @Override
    public DiskId identify(ItemStack stack) {
        String driveId = BackpackDrives.driveIdForStack(stack);
        return driveId == null ? null : DiskId.parse(driveId);
    }

    @Override
    public Component displayName(ItemStack stack) {
        return stack.getHoverName();
    }

    @Override
    public ItemStack icon(ItemStack stack) {
        ItemStack icon = stack.copy();
        icon.setCount(1);
        return icon;
    }

    @Override
    public IItemHandler itemHandler(ItemStack stack) {
        return BackpackDrives.itemHandlerForStack(stack);
    }

    @Override
    public java.util.Set<String> storageIdentities(ItemStack stack) {
        return BackpackDrives.identitiesForStack(stack);
    }

    @Override
    public boolean rename(ItemStack stack, String name) {
        return BackpackDrives.renameStack(stack, name);
    }

    @Override
    public void save(ItemStack stack) {
        BackpackDrives.saveStack(stack);
    }

    @Override
    public boolean allowsDeposit(ServerPlayer player, ItemStack target, ItemStack incoming) {
        return !BackpackDrives.wouldNest(target, incoming);
    }
}
