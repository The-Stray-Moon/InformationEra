package cc.sighs.informationera.server.disk;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.UUID;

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

    @Test
    void ownerIsRecordedOnceAndSurvivesReload() {
        UUID first = UUID.fromString("11111111-2222-3333-4444-555555555555");
        UUID second = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa");
        DiskSettingsStore store = DiskSettingsStore.createForTest();
        assertTrue(store.ensureOwner("card:abc", first));
        assertTrue(store.ensureOwner("card:abc", second), "existing owner stays valid");
        assertEquals(first.toString(), store.owner("card:abc"));
        assertEquals("", store.owner("card:other"));

        CompoundTag saved = store.save(new CompoundTag(), null);
        DiskSettingsStore loaded = DiskSettingsStore.loadForTest(saved);
        assertEquals(first.toString(), loaded.owner("card:abc"));
    }

    @Test
    void ownerRequiresRealStorageIdAndValidUuid() {
        UUID owner = UUID.fromString("11111111-2222-3333-4444-555555555555");
        DiskSettingsStore store = DiskSettingsStore.createForTest();
        assertFalse(store.ensureOwner("bp:not-a-real-key", owner));
        assertFalse(store.ensureOwner(null, owner));
        assertFalse(store.ensureOwner("card:abc", null));
        assertEquals("", store.owner("card:abc"));
    }

    @Test
    void legacySettingsWithoutOwnerSectionStillLoad() {
        CompoundTag settings = new CompoundTag();
        CompoundTag value = new CompoundTag();
        value.putBoolean("keepZeroStock", false);
        value.putInt("revision", 3);
        settings.put("card:legacy", value);
        CompoundTag tag = new CompoundTag();
        tag.put("settings", settings);
        tag.putInt("version", 1);

        DiskSettingsStore loaded = DiskSettingsStore.loadForTest(tag);
        assertFalse(loaded.keepZeroStock("card:legacy"));
        assertEquals(3, loaded.value("card:legacy").revision());
        assertEquals("", loaded.owner("card:legacy"));
    }
}
