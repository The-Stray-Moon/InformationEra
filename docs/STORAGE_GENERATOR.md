# Storage generator

The storage generator is a NeoForge 1.21.1 block that turns a Sophisticated Storage
Storage Controller network into one disk owned by the player who placed it.

## Placement and identity

- The block id is `informationera:storage_generator` (`storage_generator` in code,
  resources and translation keys).
- It can only be placed on the **top face of a Sophisticated Storage controller**
  (`sophisticatedstorage:controller`). Normal right-clicking the controller uses the
  controller itself, so place the generator while sneaking. It is a normal block
  entity, not a storage network member.
- The placing `ServerPlayer` is written to the block entity as the owner. A
  non-player placement is removed; no owner is inferred from item data, names or
  the client.
- Each placement gets a fresh generator UUID. The disk id is
  `informationera:storage_generator/<uuid>`. It is not the display name, the
  controller position or the block slot.
- A world-level index enforces one live generator per controller and one generator
  per position. A stale index entry can only be replaced when the old generator and
  its block entity can be proven absent.

The generator's own chunk is force-loaded through NeoForge's
`TicketController` API. The ticket is released when the block is removed and is
validated on world load; no vanilla `setChunkForced` call is used, so other mods'
tickets are untouched. NeoForge region tickets load the current chunk plus the
API's minimal surrounding radius; the generator does not request any additional
storage chunks.

## Disk behavior

- The real inventory is always the live controller capability handler. No second
  inventory, item snapshot or shadow stack is created.
- Every read resolves the block entity, verifies the owner and index, and re-reads
  the controller network. The layout (folders, file names, recycle bin) is stored by
  the existing per-disk layout store and its counts are synchronized from the real
  handler.
- The network is usable only when the controller and every storage position reported
  by the controller are in loaded chunks with loaded block entities. If any position
  is not loaded, the disk is unavailable. It is never treated as an empty network.
- Only the generator's own chunk is force-loaded. Networks that cross unloaded chunks
  stay unavailable until those chunks are loaded by other means.
- Zero-stock retention, cross-disk real transfers, path rules and automatic filing
  use the normal disk services. The controller identity is included in the disk's
  storage identities.

## Access boundaries

- `getPlayerDisks`, `findDisk` and `withDisk` only expose the disk to its owner.
  Other players receive no disk and no handler. The block entity and world index
  remain authoritative while the owner is offline, but access is only resolved for
  an online owner because the existing API is per-`ServerPlayer`; no snapshot or
  second inventory is created for offline access.
- The disk cannot be bound to the sharing system; shared entries never resolve to a
  generator disk.
- The generator does **not** add an owner check to the Sophisticated Storage
  controller itself. Other players, hoppers, pipes and the controller GUI still use
  the storage mod's own rules. The owner UUID only controls this mod's disk listing
  and access.
- Breaking the generator or the controller removes the registration and releases
  the ticket. A later generator gets a new UUID; an existing layout is not guessed
  onto a new controller. The real storage blocks are never modified by this
  lifecycle.

## Optional dependency

The integration is compiled against Sophisticated Storage
`1.21.1-1.6.24.2256` and Sophisticated Core `1.21.1-1.5.44.2506` as `compileOnly`
and development `runtimeOnly` dependencies. Neither mod is bundled or required:
without either mod the client and server still start, and the generator disk is
simply unavailable. The only Sophisticated Storage type referenced is the
controller block entity in a small isolated adapter used to read the loaded storage
positions. Capability access uses the standard NeoForge item-handler capability with
a `null` side.
