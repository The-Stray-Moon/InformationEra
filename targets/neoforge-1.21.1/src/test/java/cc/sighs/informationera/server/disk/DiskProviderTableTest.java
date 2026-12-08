package cc.sighs.informationera.server.disk;

import cc.sighs.informationera.api.disk.DiskId;
import cc.sighs.informationera.api.disk.DiskProvider;
import cc.sighs.informationera.api.disk.ItemDiskProvider;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** provider 注册表：重复 ID 先到先得、冻结后拒绝、单个 provider 异常隔离。 */
class DiskProviderTableTest {

    @Test
    void duplicateIdDoesNotOverrideFirstProvider() {
        DiskProviderTable table = new DiskProviderTable();
        ItemDiskProvider first = providerFor("example:one");
        ItemDiskProvider second = providerFor("example:one");
        table.addProvider(first);
        table.addProvider(second);

        DiskProviderTable.ItemDiskMatch match = table.findFirst(null);
        assertNotNull(match);
        assertEquals(DiskId.parse("example:one"), match.id());
        assertSame(first, match.provider());
        assertEquals(2, table.providers().size());
    }

    @Test
    void frozenRegistryRejectsFurtherRegistration() {
        DiskProviderTable table = new DiskProviderTable();
        table.freeze();
        assertTrue(table.isFrozen());
        assertThrows(IllegalStateException.class, () -> table.addProvider(providerFor("example:late")));
        assertFalse(table.registerProvider(registry -> registry.registerItemDisk(providerFor("example:late"))));
        assertTrue(table.providers().isEmpty());
    }

    @Test
    void failedProviderIsDiscardedWithoutAffectingOthers() {
        DiskProviderTable table = new DiskProviderTable();
        ItemDiskProvider goodItem = providerFor("example:good");
        DiskProvider good = registry -> registry.registerItemDisk(goodItem);
        DiskProvider throwsAfterRegistering = registry -> {
            registry.registerItemDisk(providerFor("example:bad"));
            throw new IllegalStateException("intentional failure");
        };
        DiskProvider linkageFailure = registry -> {
            throw new LinkageError("intentional linkage failure");
        };

        assertTrue(table.registerProvider(good));
        assertFalse(table.registerProvider(throwsAfterRegistering));
        assertFalse(table.registerProvider(linkageFailure));

        assertEquals(1, table.providers().size());
        assertSame(goodItem, table.providers().get(0));
        assertEquals(DiskId.parse("example:good"), table.findFirst(null).id());
    }

    @Test
    void identifyingProviderFailureOnlySkipsThatProvider() {
        DiskProviderTable table = new DiskProviderTable();
        ItemDiskProvider broken = new ItemDiskProvider() {
            @Override
            public DiskId identify(ItemStack stack) {
                throw new IllegalStateException("intentional identify failure");
            }

            @Override
            public IItemHandler itemHandler(ItemStack stack) {
                return null;
            }
        };
        ItemDiskProvider working = providerFor("example:working");
        table.addProvider(broken);
        table.addProvider(working);

        DiskProviderTable.ItemDiskMatch match = table.findFirst(null);
        assertNotNull(match);
        assertSame(working, match.provider());
    }

    @Test
    void itemDiskProviderPreservesExistingNamesByDefault() {
        ItemDiskProvider provider = providerFor("example:name");
        assertEquals("My Custom", provider.migrateName("My Custom", "Item Name"));
        assertEquals("Item Name", provider.migrateName(null, "Item Name"));
        assertEquals("Item Name", provider.migrateName("  ", "Item Name"));
    }

    private static ItemDiskProvider providerFor(String id) {
        DiskId diskId = DiskId.parse(id);
        // 测试只验证注册表顺序，不触碰 Minecraft 物品注册表；provider 忽略传入的栈。
        return new ItemDiskProvider() {
            @Override
            public DiskId identify(ItemStack stack) {
                return diskId;
            }

            @Override
            public IItemHandler itemHandler(ItemStack stack) {
                return null;
            }
        };
    }
}
