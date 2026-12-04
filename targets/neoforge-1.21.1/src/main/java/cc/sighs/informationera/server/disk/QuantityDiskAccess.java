package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Set;

/**
 * 一张真实长数量网络库存的最小访问面。
 *
 * <p>实现必须每次调用都重新解析当前网络/终端绑定，不能缓存 handler、数量或快照。
 * 无法证明网络仍可用时返回 {@code null} / {@code -1} / {@code 0}，调用方不得当成空库存。
 */
interface QuantityDiskAccess {

    /**
     * 当前网络的稳定身份（用于同网去重与跨盘票据）；无法证明时返回 {@code null}。
     */
    Set<String> storageIdentities();

    /** 真实库存快照；不可用时返回 {@code null}。 */
    List<RefinedStorageNetworkAccess.Entry> snapshot();

    /** 真实长数量；不可用时返回 {@code -1}。 */
    long count(ItemStack stack);

    long insert(ItemStack stack, long amount);

    long extract(ItemStack stack, long amount);

    long simulateExtraction(ItemStack stack, long amount);

    static QuantityDiskAccess at(QuantityNetwork network, ServerLevel level,
                                 BlockPos pos, ServerPlayer player) {
        if (network == null || level == null || pos == null || player == null) {
            return null;
        }
        return new QuantityDiskAccess() {
            @Override
            public Set<String> storageIdentities() {
                return network.identities(level, pos);
            }

            @Override
            public List<RefinedStorageNetworkAccess.Entry> snapshot() {
                return network.snapshot(level, pos, player);
            }

            @Override
            public long count(ItemStack stack) {
                return network.count(level, pos, player, stack);
            }

            @Override
            public long insert(ItemStack stack, long amount) {
                return network.insert(level, pos, player, stack, amount);
            }

            @Override
            public long extract(ItemStack stack, long amount) {
                return network.extract(level, pos, player, stack, amount);
            }

            @Override
            public long simulateExtraction(ItemStack stack, long amount) {
                return network.simulateExtraction(level, pos, player, stack, amount);
            }
        };
    }
}
