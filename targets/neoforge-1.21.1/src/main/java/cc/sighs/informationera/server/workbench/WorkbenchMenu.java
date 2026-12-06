package cc.sighs.informationera.server.workbench;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.level.Level;

/**
 * 内建工作台的菜单：完整复用原版 {@link CraftingMenu} 的槽位、配方匹配、快速移动与
 * 关闭时返还合成格内容，只去掉「旁边必须真的摆着合成台方块」这一条位置限制。
 *
 * <p>原版两参数构造函数使用 {@link ContainerLevelAccess#NULL}，而 NULL 的
 * {@code execute} 什么都不做，结果槽永远不会重算；三参数构造函数又让
 * {@code stillValid} 要求目标位置真的存在合成台方块。因此这里给原版菜单一个真实
 * 服务器的 {@link ContainerLevelAccess}（让配方结果正常计算），并只把
 * {@code stillValid} 改为『玩家仍活着』。
 */
final class WorkbenchMenu extends CraftingMenu {

    WorkbenchMenu(int containerId, Inventory inventory, Level level) {
        super(containerId, inventory,
                ContainerLevelAccess.create(level, inventory.player.blockPosition()));
    }

    @Override
    public boolean stillValid(Player player) {
        return player != null && player.isAlive() && !player.isRemoved();
    }
}
