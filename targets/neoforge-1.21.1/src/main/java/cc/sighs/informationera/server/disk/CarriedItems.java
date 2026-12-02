package cc.sighs.informationera.server.disk;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import top.theillusivec4.curios.api.CuriosApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * 玩家身上所有可能承载磁盘的物品栈：主物品栏、盔甲、副手与 Curios 饰品栏。
 *
 * <p>Curios 是必需前置，但仍按异常隔离处理；饰品 API 读失败时只少扫描饰品，
 * 不影响主物品栏里的磁盘或储存卡。
 */
final class CarriedItems {

    private CarriedItems() {
    }

    static List<ItemStack> visible(ServerPlayer player) {
        if (player == null) {
            return List.of();
        }
        Set<ItemStack> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<ItemStack> result = new ArrayList<>();
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            add(result, seen, inventory.getItem(i));
        }
        try {
            CuriosApi.getCuriosInventory(player).ifPresent(curios -> {
                for (var handler : curios.getCurios().values()) {
                    var stacks = handler.getStacks();
                    for (int i = 0; i < stacks.getSlots(); i++) {
                        add(result, seen, stacks.getStackInSlot(i));
                    }
                }
            });
        } catch (RuntimeException | LinkageError ignored) {
            // Curios 不可用时主物品栏/盔甲/副手仍然完整。
        }
        return result;
    }

    private static void add(List<ItemStack> result, Set<ItemStack> seen, ItemStack stack) {
        if (stack != null && !stack.isEmpty() && seen.add(stack)) {
            result.add(stack);
        }
    }
}
