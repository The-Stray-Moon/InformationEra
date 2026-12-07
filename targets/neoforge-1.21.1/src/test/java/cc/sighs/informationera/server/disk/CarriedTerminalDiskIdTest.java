package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskId;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CarriedTerminalDiskIdTest {

    private static final ResourceKey<Level> OVERWORLD = Level.OVERWORLD;
    private static final BlockPos POS = new BlockPos(12, 64, -9);

    @Test
    void identityIsStableAndSeparatedByKindDimensionAndPosition() {
        DiskId id = CarriedTerminalDiskId.of(CarriedTerminalDiskId.Kind.REFINED_STORAGE,
                OVERWORLD, POS);

        assertEquals(id, CarriedTerminalDiskId.of(CarriedTerminalDiskId.Kind.REFINED_STORAGE,
                OVERWORLD, POS));
        assertNotEquals(id, CarriedTerminalDiskId.of(CarriedTerminalDiskId.Kind.AE2,
                OVERWORLD, POS));
        assertNotEquals(id, CarriedTerminalDiskId.of(CarriedTerminalDiskId.Kind.REFINED_STORAGE,
                ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                        ResourceLocation.withDefaultNamespace("the_nether")), POS));
        assertNotEquals(id, CarriedTerminalDiskId.of(CarriedTerminalDiskId.Kind.REFINED_STORAGE,
                OVERWORLD, POS.offset(1, 0, 0)));
    }

    @Test
    void missingIdentityPartsAreRejected() {
        assertNull(CarriedTerminalDiskId.of(null, OVERWORLD, POS));
        assertNull(CarriedTerminalDiskId.of(CarriedTerminalDiskId.Kind.AE2, null, POS));
        assertNull(CarriedTerminalDiskId.of(CarriedTerminalDiskId.Kind.AE2, OVERWORLD, null));
    }

    @Test
    void netIdIdentityIsStableAndUsesTheGlobalNetworkId() {
        DiskId id = CarriedTerminalDiskId.ofNetId(
                CarriedTerminalDiskId.Kind.BEYOND_DIMENSIONS, 7);

        assertEquals(id, CarriedTerminalDiskId.ofNetId(
                CarriedTerminalDiskId.Kind.BEYOND_DIMENSIONS, 7));
        assertEquals("informationera:terminal/bd/net/7", id.canonical());
        assertNotEquals(id, CarriedTerminalDiskId.ofNetId(
                CarriedTerminalDiskId.Kind.BEYOND_DIMENSIONS, 8));
        assertNotEquals(id, CarriedTerminalDiskId.of(
                CarriedTerminalDiskId.Kind.BEYOND_DIMENSIONS, OVERWORLD, POS));
        assertNull(CarriedTerminalDiskId.ofNetId(null, 7));
        assertNull(CarriedTerminalDiskId.ofNetId(
                CarriedTerminalDiskId.Kind.BEYOND_DIMENSIONS, -1));
        assertNull(CarriedTerminalDiskId.ofNetId(
                CarriedTerminalDiskId.Kind.BEYOND_DIMENSIONS, Integer.MIN_VALUE));
    }

    @Test
    void dimensionEncodingDoesNotCollideAcrossNamespaceAndPath() {
        ResourceKey<Level> first = ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION,
                ResourceLocation.fromNamespaceAndPath("a", "b_c"));
        ResourceKey<Level> second = ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION,
                ResourceLocation.fromNamespaceAndPath("a_b", "c"));

        assertNotEquals(CarriedTerminalDiskId.of(CarriedTerminalDiskId.Kind.REFINED_STORAGE,
                first, POS), CarriedTerminalDiskId.of(CarriedTerminalDiskId.Kind.REFINED_STORAGE,
                second, POS));
    }
}
