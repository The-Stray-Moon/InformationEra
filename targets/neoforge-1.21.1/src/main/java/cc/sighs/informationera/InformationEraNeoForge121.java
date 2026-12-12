package cc.sighs.informationera;

import cc.sighs.informationera.api.disk.DiskAccess;
import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.DiskInfo;
import cc.sighs.informationera.client.InformationEraClientEvents;
import cc.sighs.informationera.server.PlayerDiskStore;
import cc.sighs.informationera.server.disk.DiskProviderRegistry;
import cc.sighs.informationera.server.disk.PlayerDiskService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.List;
import java.util.function.Consumer;

@Mod(InformationEraNeoForge121.MOD_ID)
public final class InformationEraNeoForge121 {
    public static final String MOD_ID = "informationera";

    /** 每多少 tick 把脏掉的磁盘落盘一次，避免每次操作都写盘。 */
    private static final int SAVE_INTERVAL_TICKS = 200;

    private int saveTimer;

    public InformationEraNeoForge121(IEventBus modEventBus, net.neoforged.fml.ModContainer modContainer, Dist dist) {
        // 物品注册两端都要做：客户端也要有物品定义才能画出图标。
        cc.sighs.informationera.item.ModItems.register(modEventBus);
        cc.sighs.informationera.block.ModBlocks.register(modEventBus);
        cc.sighs.informationera.block.ModBlockEntities.register(modEventBus);
        modEventBus.addListener(cc.sighs.informationera.server.disk.StorageGeneratorTickets::register);
        // Server-authoritative optional integration switch. The client may load this file too,
        // but only the server uses it to decide whether backpack drives are scanned/sent.
        modContainer.registerConfig(net.neoforged.fml.config.ModConfig.Type.COMMON,
                cc.sighs.informationera.config.InformationEraCommonConfig.SPEC);
        if (dist.isClient()) {
            InformationEraClientEvents.register(modEventBus);
            // 客户端偏好（快速访问的固定项、常用文件夹记录）落盘在 config/informationera-client.toml。
            modContainer.registerConfig(net.neoforged.fml.config.ModConfig.Type.CLIENT,
                    cc.sighs.informationera.client.ExplorerPreferences.SPEC);
        }
        // 发现并冻结第三方磁盘 provider。第三方不需要监听启动事件。
        modEventBus.addListener(this::onCommonSetup);
        NeoForge.EVENT_BUS.addListener(this::onPlayerTick);
        NeoForge.EVENT_BUS.addListener(this::onItemCrafted);
        NeoForge.EVENT_BUS.addListener(this::onPlayerLoggedOut);
        NeoForge.EVENT_BUS.addListener(this::onPlayerClone);
        NeoForge.EVENT_BUS.addListener(this::onServerTick);
        NeoForge.EVENT_BUS.addListener(this::onServerStarted);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);
        NeoForge.EVENT_BUS.addListener(cc.sighs.informationera.server.workbench.WorkbenchService::onContainerClosed);
    }

    // ---------------------------------------------------------------- 对外磁盘 API

    private void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(DiskProviderRegistry::initialize);
    }

    /** 玩家当前可见的全部磁盘（储存卡 + 当前携带的槽位型磁盘）。 */
    public static List<DiskInfo> getPlayerDisks(ServerPlayer player) {
        return PlayerDiskService.getPlayerDisks(player);
    }

    /** 按稳定身份查找磁盘描述；不存在的盘返回 null，不回退到别的盘。 */
    public static DiskInfo findDisk(ServerPlayer player, DiskId id) {
        return PlayerDiskService.findDisk(player, id);
    }

    /**
     * 重新解析玩家当前仍持有的磁盘并执行回调。
     *
     * <p>回调里的 {@link DiskAccess#itemHandler()} 只在本次回调期间有效；储存卡等
     * 数量型磁盘返回 null。返回 false 表示磁盘不存在、已卸下或能力不可用。
     */
    public static boolean withDisk(ServerPlayer player, DiskId id, Consumer<DiskAccess> callback) {
        return PlayerDiskService.withDisk(player, id, callback);
    }

    private void onPlayerTick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player
                && player.tickCount % cc.sighs.informationera.server.PathRuleAutomation.SWEEP_INTERVAL_TICKS == 0) {
            cc.sighs.informationera.server.PathRuleAutomation.sweep(player);
        }
    }

    /** 反应炉合成交付后按公共配置附带记忆卡；原版与内建工作台都只在真实合成时触发一次。 */
    private void onItemCrafted(net.neoforged.neoforge.event.entity.player.PlayerEvent.ItemCraftedEvent event) {
        if (event.getEntity() instanceof ServerPlayer player
                && event.getCrafting().is(cc.sighs.informationera.item.ModItems.QUANTUM_COLLAPSE_REACTOR.get())) {
            cc.sighs.informationera.item.QuantumCollapseReactorItem.grantCraftedMemoryCard(
                    player, event.getCrafting().getCount());
        }
    }

    /** 退出时丢掉自动归类的基线，重新登录后不会把离线期间的变化当成新到货。 */
    private void onPlayerLoggedOut(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            cc.sighs.informationera.server.PathRuleAutomation.forget(player);
            cc.sighs.informationera.net.DiskRequestDispatcher.forgetWithdrawTickets(player);
            cc.sighs.informationera.server.workbench.WorkbenchService.forget(player);
        }
    }

    /**
     * 死亡重生/换维度会重建玩家实体：旧的物品栏快照不再可信，直接丢掉基线，
     * 让下一次扫描把当前物品栏（含 keepInventory、墓碑模组恢复的物品）当作已有物品。
     * 未确认的取出票据同样作废，避免重生后误用旧库存快照。
     */
    private void onPlayerClone(net.neoforged.neoforge.event.entity.player.PlayerEvent.Clone event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            cc.sighs.informationera.server.PathRuleAutomation.forget(player);
            cc.sighs.informationera.net.DiskRequestDispatcher.forgetWithdrawTickets(player);
            cc.sighs.informationera.server.workbench.WorkbenchService.forget(player);
        }
    }

    /** 服务端启动后校对发生器索引，恢复仍在的强加载票据并清理已被拆除的机器。 */
    private void onServerStarted(net.neoforged.neoforge.event.server.ServerStartedEvent event) {
        cc.sighs.informationera.server.disk.StorageGeneratorDisks.reconcileWorld(event.getServer());
    }

    /** 定期把标记为脏的磁盘刷进存档数据；真正写文件由 SavedData 自己按需完成。 */
    private void onServerTick(ServerTickEvent.Post event) {
        if (++saveTimer < SAVE_INTERVAL_TICKS) {
            return;
        }
        saveTimer = 0;
        PlayerDiskStore store = PlayerDiskStore.get(event.getServer());
        if (store != null) {
            store.flush();
        }
    }

    /** 服务器停止前强制刷一次，避免丢失最后一段时间的变更。 */
    private void onServerStopping(ServerStoppingEvent event) {
        cc.sighs.informationera.server.PathRuleAutomation.clear();
        cc.sighs.informationera.net.DiskRequestDispatcher.clearWithdrawTickets();
        MinecraftServer server = event.getServer();
        PlayerDiskStore store = PlayerDiskStore.get(server);
        if (store != null) {
            store.flush();
            store.setDirty();
        }
    }
}
