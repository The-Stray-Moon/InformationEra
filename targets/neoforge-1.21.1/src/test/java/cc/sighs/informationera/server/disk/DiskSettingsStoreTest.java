package cc.sighs.informationera.server.disk;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 单盘 0 库存设置：默认 true、真实键持久化、revision 冲突。 */
class DiskSettingsStoreTest {

    @Test
    void absentSettingDefaultsToTrueAndRevisionZero() {
        DiskSettingsStore store = DiskSettingsStore.createForTest();
        DiskSettingsStore.Value value = store.value("card:abc");
        assertTrue(value.keepZeroStock());
        assertEquals(0, value.revision());
        assertTrue(store.keepZeroStock("drive:bp:some"));
    }

    @Test
    void savesByRealStorageIdAndSurvivesReload() {
        DiskSettingsStore store = DiskSettingsStore.createForTest();
        assertEquals(1, store.set("card:abc", false, 0));
        assertEquals(1, store.set("drive:bp:some", false, 0));
        CompoundTag saved = store.save(new CompoundTag(), null);
        DiskSettingsStore loaded = DiskSettingsStore.loadForTest(saved);
        assertFalse(loaded.keepZeroStock("card:abc"));
        assertFalse(loaded.keepZeroStock("drive:bp:some"));
        assertTrue(loaded.keepZeroStock("card:other"), "other real disks keep the default");
        assertEquals(1, loaded.value("card:abc").revision());
    }

    @Test
    void staleRevisionAndInvalidOrForeignKeysAreRejected() {
        DiskSettingsStore store = DiskSettingsStore.createForTest();
        assertEquals(1, store.set("card:abc", false, 0));
        assertEquals(-1, store.set("card:abc", true, 0));
        assertEquals(-1, store.set("card:abc", true, 99));
        assertEquals(-1, store.set("bp:not-a-real-key", false, 0));
        assertEquals(-1, store.set(null, false, 0));
        assertEquals(2, store.set("card:abc", true, 1));
        assertTrue(store.keepZeroStock("card:abc"));
    }
}
