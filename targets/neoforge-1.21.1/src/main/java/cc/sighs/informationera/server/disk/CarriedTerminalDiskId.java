package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskId;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.Locale;

/** Stable disk identity for a carried terminal bound to a real server-side network endpoint. */
final class CarriedTerminalDiskId {
    private CarriedTerminalDiskId() {
    }

    static DiskId of(Kind kind, ResourceKey<Level> dimension, BlockPos pos) {
        if (kind == null || dimension == null || pos == null) {
            return null;
        }
        return DiskId.of(DiskId.NAMESPACE, "terminal/" + kind.path + "/"
                + dimensionId(dimension.location()) + "/"
                + pos.getX() + "/" + pos.getY() + "/" + pos.getZ());
    }

    /**
     * 仅以模组自己的全局网络 id 作为身份的终端（当前为 Beyond Dimensions）。
     * 不编造维度/坐标；负 id 表示未绑定，返回 null。
     */
    static DiskId ofNetId(Kind kind, int netId) {
        if (kind == null || netId < 0) {
            return null;
        }
        return DiskId.of(DiskId.NAMESPACE, "terminal/" + kind.path + "/net/" + netId);
    }

    /**
     * Namespace-length prefix keeps the encoding unambiguous. A plain colon replacement
     * would collide for dimensions such as {@code a:b_c} and {@code a_b:c}.
     */
    private static String dimensionId(ResourceLocation id) {
        String namespace = id.getNamespace().toLowerCase(Locale.ROOT);
        String path = id.getPath().toLowerCase(Locale.ROOT);
        return namespace.length() + "_" + namespace + "_" + path;
    }

    enum Kind {
        REFINED_STORAGE("rs"),
        AE2("ae2"),
        TOMS_ADVANCED("toms"),
        BEYOND_DIMENSIONS("bd");

        private final String path;

        Kind(String path) {
            this.path = path;
        }
    }
}
