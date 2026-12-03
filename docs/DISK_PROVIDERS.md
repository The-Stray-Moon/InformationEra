# Disk providers

Information Era discovers third-party disk providers automatically on **NeoForge 1.21.1**.
Other targets do not ship this API yet. A provider does not listen to any startup event:
Information Era scans all mods for `@InformationEraDiskProvider` during common setup, calls each
provider once, then freezes the registry.

## Minimal provider

```java
@InformationEraDiskProvider
public final class ExampleProvider implements DiskProvider {
    public ExampleProvider() {
    }

    @Override
    public void register(DiskRegistry registry) {
        registry.registerItemDisk(new ExampleItemDisks());
    }
}

final class ExampleItemDisks implements ItemDiskProvider {
    @Override
    public DiskId identify(ItemStack stack) {
        String raw = stack.get(EXAMPLE_DISK_UUID); // your own stable component
        return raw == null ? null : DiskId.of("example", "disk/" + raw);
    }

    @Override
    public Component displayName(ItemStack stack) {
        return stack.getHoverName();
    }

    @Override
    public IItemHandler itemHandler(ItemStack stack) {
        return ExampleInventory.of(stack); // current full handler, or null when unavailable
    }
}
```

The provider class must implement `DiskProvider`, have a public no-argument constructor, and be
annotated with `@InformationEraDiskProvider`. Constructor failures, `register` exceptions and
`LinkageError`s only skip that provider. The storage card, Information Era itself and every other
provider keep working.

## Identity rules

- `DiskId` is a stable namespaced value: `namespace:path`. Never derive it from a display name,
  inventory slot or menu position.
- `DiskId.CARD` is the storage card. Its wire form stays `card`.
- Sophisticated Backpacks keeps its existing wire form `bp:<uuid>` and canonical form
  `informationera:backpack/<uuid>`.
- Third-party disks use their own namespace, for example `example:disk/<uuid>`.
- The registry keeps the first provider that identifies a stack. A later provider returning the
  same `DiskId` does not override it.

`ItemDiskProvider.storageIdentities(ItemStack)` may return extra real-storage identities (for
example the underlying inventory UUID). Information Era always adds the stable drive id. If it
returns `null`, identity cannot be proven and cross-disk transfers involving that disk are
rejected instead of risking duplication or loss.

## What is scanned

Each request re-scans the player's current main inventory, armor, offhand and Curios slots.
`identify(ItemStack)` is called with the real stack. Returning `null` means "not my disk".
`itemHandler(ItemStack)` must return the **complete** real handler for that stack, not a filtered
capability view. Return `null` or throw when the disk cannot be accessed safely; the framework
rejects that disk instead of treating it as empty and never falls back to another disk.

The handler is only valid while a callback/request is running. Do not cache it across ticks.

## Public entry points

```java
List<DiskInfo> disks = InformationEraNeoForge121.getPlayerDisks(player);
DiskInfo info = InformationEraNeoForge121.findDisk(player, id);

boolean found = InformationEraNeoForge121.withDisk(player, id, access -> {
    IItemHandler handler = access.itemHandler(); // null for quantity disks
    long count = access.quantity(key);
});
```

`DiskInfo` contains only the stable ID, a `Component` name, an `ItemStack` icon copy and
capabilities. Returned/callback boundaries never expose Sophisticated Backpacks types.

## Quantity disks and the storage card

The storage card is a built-in provider using the registry. It is a long-quantity + file-alias
disk, not a slot inventory:

- capability `DiskCapability.QUANTITY`
- `DiskAccess.itemHandler()` returns `null`
- only `DiskAccess.quantity(ItemKey)` is exposed
- existing explorer deposit/withdraw, capacity and alias semantics are unchanged

Slot-backed disks expose `DiskCapability.ITEM_HANDLER` and the one-shot handler.

## Persistent offline access (optional)

Storage-card disks can always be resolved offline by card UUID. An item provider that can rebuild
a real, complete handler from its own persisted description may additionally implement
`PersistentItemDiskProvider`:

```java
public final class ExampleDisks implements PersistentItemDiskProvider {
    @Override
    public CompoundTag persist(ItemStack stack) {
        return ExampleStorage.describe(stack); // stable real storage descriptor
    }

    @Override
    public DiskId persistId(CompoundTag data) {
        return ExampleStorage.idOf(data);
    }

    @Override
    public IItemHandler itemHandler(CompoundTag data, HolderLookup.Provider registries) {
        return ExampleStorage.open(data, registries); // real handler, never a snapshot
    }
}
```

Information Era captures the descriptor while the owner is online and uses it only when the owner is
offline. Returning `null`/throwing means the share is marked unavailable; it is never treated as an
empty disk. The built-in Sophisticated Backpacks adapter does **not** implement this interface: its
handler lives in the item stack, so there is no verified offline storage location and no NBT snapshot
is used as a substitute.

## Current limitation

The public API currently registers **item disks**: disk instances that are found by scanning the
player's carried item stacks. There is no public registration for arbitrary device slots or
player-owned world data yet; those need a future provider extension rather than reusing a name or
slot as identity.

Optional mods such as Sophisticated Backpacks are `compileOnly` and development runtime only;
their classes never enter the published jar. When they are absent or disabled, no backpack provider
is registered and all other disks start normally.
