package cc.sighs.informationera.server.backpack;

import cc.sighs.informationera.disk.ItemKey;

/**
 * 一只被玩家带在身上的精妙背包：稳定身份、图标/显示名与真实库存入口。
 *
 * @param id          稳定身份（{@code bp:<uuid>}），不随名称/槽位变化
 * @param iconKey     用来绘制磁盘图标的物品标识（背包本身，含颜色/自定义名称等组件）
 * @param displayName 服务端视角的背包名称（通常是自定义名）
 * @param inventory   真实背包库存；不是影子副本
 */
public record BackpackDriveInfo(String id, ItemKey iconKey, String displayName, BackpackInventory inventory) {

    public BackpackDriveInfo {
        if (id == null || id.isEmpty() || iconKey == null || inventory == null) {
            throw new IllegalArgumentException("incomplete backpack drive");
        }
        displayName = displayName == null ? "" : displayName;
    }
}
