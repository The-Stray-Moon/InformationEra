package cc.sighs.informationera.server.disk;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Beyond Dimensions 锚点识别、网络 token 与不可用时的失败关闭。 */
class BeyondDimensionsNetworkAccessTest {

    @Test
    void onlyNetBoundAccessBlocksAreAnchors() {
        assertTrue(BeyondDimensionsNetworkAccess.isAnchorId(
                ResourceLocation.fromNamespaceAndPath("beyonddimensions", "net_interface")));
        assertTrue(BeyondDimensionsNetworkAccess.isAnchorId(
                ResourceLocation.fromNamespaceAndPath("beyonddimensions", "net_terminal_block")));
        // 网络控制器没有方块实体和网络绑定，不能提供稳定身份。
        assertFalse(BeyondDimensionsNetworkAccess.isAnchorId(
                ResourceLocation.fromNamespaceAndPath("beyonddimensions", "net_control")));
        assertFalse(BeyondDimensionsNetworkAccess.isAnchorId(
                ResourceLocation.fromNamespaceAndPath("minecraft", "chest")));
        assertFalse(BeyondDimensionsNetworkAccess.isAnchorId(null));
    }

    @Test
    void networkTokenIsNamespacedAndStable() {
        assertEquals("beyonddimensions_net:0", BeyondDimensionsNetworkAccess.networkToken(0));
        assertEquals("beyonddimensions_net:42", BeyondDimensionsNetworkAccess.networkToken(42));
        assertEquals(BeyondDimensionsNetworkAccess.networkToken(42),
                BeyondDimensionsNetworkAccess.networkToken(42));
        assertNotEquals(BeyondDimensionsNetworkAccess.networkToken(7),
                BeyondDimensionsNetworkAccess.networkToken(8));
        assertNull(BeyondDimensionsNetworkAccess.networkToken(-1));
        assertNull(BeyondDimensionsNetworkAccess.networkToken(-99));
    }

    @Test
    void sameNetworkRejectsInvalidIds() {
        assertTrue(BeyondDimensionsNetworkAccess.sameNetworkIds(3, 3));
        assertFalse(BeyondDimensionsNetworkAccess.sameNetworkIds(3, 4));
        assertFalse(BeyondDimensionsNetworkAccess.sameNetworkIds(-1, -1));
        assertFalse(BeyondDimensionsNetworkAccess.sameNetworkIds(-1, 3));
    }

    @Test
    void dispatchRejectsUnknownAnchor() {
        assertNull(QuantityNetwork.of(null));
        assertFalse(QuantityControllers.isControllerBlock(null));
    }

    @Test
    void unavailableOrUnknownNetworkNeverLooksEmpty() {
        assertNull(BeyondDimensionsNetworkAccess.identities(null, null));
        assertNull(BeyondDimensionsNetworkAccess.snapshot(null, null, null));
        assertEquals(-1L, BeyondDimensionsNetworkAccess.count(null, null, null, null));
        assertEquals(0L, BeyondDimensionsNetworkAccess.insert(null, null, null, null, 1L));
        assertEquals(0L, BeyondDimensionsNetworkAccess.extract(null, null, null, null, 1L));
        assertEquals(0L, BeyondDimensionsNetworkAccess.simulateExtraction(null, null, null, null, 1L));
        assertFalse(BeyondDimensionsNetworkAccess.usable(null, null, null));
        assertFalse(BeyondDimensionsNetworkAccess.networkOnline(null, null));
        assertFalse(BeyondDimensionsNetworkAccess.sameNetwork(null, null, null));
        assertFalse(BeyondDimensionsNetworkAccess.isAnchorBlock(null));
    }
}
