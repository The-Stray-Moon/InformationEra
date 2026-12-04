# Storage generator

The storage generator is a NeoForge 1.21.1 block that turns a supported storage
network into one disk owned by the player who placed it. Four optional anchors are supported:

- the **top face of an ME Controller** (`ae2:controller`). Sneak to place. AE2
  19.2.20 requires NeoForge 21.1.169+ and GuideME 21.1.1+; development uses
  NeoForge 21.1.238 and GuideME 21.1.22. No ME terminal, extra node or channel is
  needed. Only an active, powered, booted grid with an online controller mounts;
  the earliest generator on a multiblock/grid wins. Item quantities come from
  ME storage, not crafting patterns or fluids. Insert and extract use the real
  player's action source and AE2's powered operations. Removing cells can show
  zero for existing files without erasing their names or folders; reconnecting
  restores the quantities. Transfers to RS, Tom or cards use normal disk rules.

- the **top face of a Sophisticated Storage controller**
  (`sophisticatedstorage:controller`, optional Sophisticated Storage/Core), and
- the **top face of a Tom's Simple Storage Inventory Connector**
  (`toms_storage:inventory_connector`, optional Tom's Simple Storage 2.4.2 for
  NeoForge 1.21.1), and
- the **top face of a Refined Storage controller** (optional Refined Storage 2.0.9
  for NeoForge 1.21.1). Plain, dyed and creative controller variants are accepted:
  `refinedstorage:controller`, `refinedstorage:<color>_controller`,
  `refinedstorage:creative_controller` and
  `refinedstorage:<color>_creative_controller`.

## Placement and identity

- The block id is `informationera:storage_generator` (`storage_generator` in code,
  resources and translation keys).
- Right-clicking the anchor normally uses the anchor itself, so place the generator
  while sneaking. It is a normal block entity, not a storage network member.
- Only the registered Inventory Connector block is accepted as a Tom anchor.
  Terminals, cables, cable connectors, proxies, interfaces and wireless links are
  never treated as the whole network.
- The placing `ServerPlayer` is written to the block entity as the owner. A
  non-player placement is removed; no owner is inferred from item data, names or
  the client.
- Each placement gets a fresh generator UUID. The disk id is
  `informationera:storage_generator/<uuid>`. It is not the display name, the anchor
  position or the block slot. Existing generator UUIDs and their layouts are
  unchanged by the Tom integration.
- A world-level index enforces one live generator per anchor position and one
  generator per Sophisticated Storage controller. Refined Storage generators are
  additionally limited to one per live `Network` at resolution time. A stale index
  entry can only be replaced when the old generator and its block entity can be
  proven absent.

The generator's own chunk is force-loaded through NeoForge's `TicketController`
API. The ticket is released when the block is removed and is validated on world
load; no vanilla `setChunkForced` call is used, so other mods' tickets are
untouched. NeoForge region tickets load the current chunk plus the API's minimal
surrounding radius; the generator does not request any additional storage chunks.
Other network chunks are never force-loaded.

## Disk behavior

- The real inventory is always the live anchor. For a slot-based anchor (Tom or a
  capability-backed controller) this is the anchor's own handler; for Refined
  Storage it is the network's `StorageNetworkComponent`, read and written with its
  native long resource API. Tom's local filters, priority order and remaining-stock
  behavior are executed by Tom itself. No second inventory, item snapshot, fake slot
  or shadow stack is created.
- Every read resolves the anchor block entity, verifies the owner and index, and
  re-reads the network. The layout (folders, file names, recycle bin) is stored by
  the existing per-disk layout store and its counts are synchronized from the real
  source.
- Zero-stock retention, cross-disk real transfers, path rules and automatic filing
  use the normal disk services. Node and inventory positions are included in the
  disk's storage identities, so two disks over the same real storage cannot perform
  dangerous cross-drive transfers between each other.

### Sophisticated Storage completeness

The controller reports every storage block position in its network. The disk is
usable only when the controller and every reported storage position are in loaded
chunks with loaded block entities. If any position is not loaded, the disk is
unavailable. It is never treated as an empty network.

### Tom's Simple Storage completeness

Tom's `InventoryCableNetwork` intentionally skips unloaded nodes, so "the current
list is fully loaded" does **not** prove the network is complete. The integration
therefore keeps a per-generator topology baseline:

- a scan walks Tom's own cable connection rules and records topology nodes
  (connectors, cables, interfaces) and directly connected inventory positions;
- a scan is **boundary complete** only when every scanned face is in a loaded
  chunk. A face pointing into an unloaded chunk makes the scan inconclusive;
- the baseline is stored only after a boundary-complete scan;
- later reads are usable only when the current scan exactly equals the baseline.
  A missing baseline, a strict subset caused by unloaded chunks, or any topology
  change without a boundary-complete scan fails closed: the disk is unavailable,
  no layout is rewritten, and existing aliases are preserved;
- when the current scan differs and the boundary is complete (for example after a
  cable or connector was removed, or the network was extended while the player was
  present), the disk may rebuild its baseline. This is the only path that adopts a
  changed topology.

This also covers the first mount: a connector that has never been ticked is
refreshed through Tom's public `updateServer()` before the scan is accepted, so an
immediately opened disk does not see an empty merged handler.

### Refined Storage network

Refined Storage is network-based rather than slot-based, so its disk is a `QUANTITY`
disk: there is no `IItemHandler`, no fake slot and no second inventory.

- The only RS API surface lives in `RefinedStorageNetworkAccess`. It uses the
  registered `NetworkNodeContainerProvider` capability and the network's
  `StorageNetworkComponent`. No reflection and no optional RS type appears in the
  public API or the network protocol.
- Every mount, read, deposit, withdrawal and purge re-resolves the current
  controller network. The disk is available only while the controller is loaded,
  the network is assembled, the network has running energy (when RS requires
  energy), and the viewer has the RS `OPEN` permission. Deposits additionally
  require `INSERT`; withdrawals and destructive deletes require `EXTRACT`.
  Permission or energy loss, topology changes or a broken optional-mod link make
  the disk unavailable; its layout is preserved.
- Only item resources from the network storage are shown. Fluids and non-storage
  autocrafting data are never converted into files. Item identity includes the full
  data-component patch; quantities and transfers use RS's long API. Inserts and
  extracts run `SIMULATE` first and then `EXECUTE`, and only the amount RS actually
  accepted or returned is written to the layout.
- The same RS network can expose at most one generator disk. A later generator on
  the same live `Network` object is hidden (its layout remains). Independent RS
  networks, Tom/Sophisticated networks and local disks use the normal cross-drive
  storage identity, real-quantity and ticket checks; there is no additional
  network-type separation gate.
- An external sync never removes existing folders, files or zero-stock aliases.
  Disappearing networks, revoked permissions and topology changes therefore cannot
  delete the player's classification. Only an explicit withdrawal of the whole
  stock, an explicit purge or an empty recycle bin performs the corresponding real
  RS extract and applies the per-disk zero-stock policy.

### Carried wireless terminals

A player carrying a terminal with its own persistent network link can use it as a
real network disk without placing a storage generator. Supported terminals:

- Tom's Simple Storage `adv_wireless_terminal`, bound through its `boundPos`
  (`WorldPos`) component. Plain `wireless_terminal` has no persistent identity and
  is never exposed.
- Refined Storage `wireless_grid` and `creative_wireless_grid`, using the item's
  `network_location` component.
- AE2 `wireless_terminal` and `wireless_crafting_terminal`, using
  `AEComponents.WIRELESS_LINK_TARGET`.

The disk id is derived only from the terminal kind, the real dimension and the
bound block position:
`informationera:terminal/<kind>/<dimension>/<x>/<y>/<z>`. The dimension segment is
length-prefixed (`<namespace length>_<namespace>_<path>`) so dimensions such as
`a:b_c` and `a_b:c` cannot collide. The id is never derived from an inventory slot,
display name, aim target or client-supplied value. The bound component is re-read
from the currently carried `ItemStack` on every scan, mount, read and write. Removing the terminal, changing its link, forging an id or losing
network compatibility makes the disk unavailable immediately; it is not
synchronized to an empty disk and its layout is preserved.

Quantity access always uses the terminal's own live storage:

- RS uses the `NetworkItemHelper` context and the network's
  `StorageNetworkComponent` with native long quantities. The context enforces the
  bound `NetworkItemTargetBlockEntity`, its player-range validator, loaded chunks
  and the item's energy; the adapter additionally checks RS `OPEN`/`INSERT`/
  `EXTRACT`, network energy and the same controller/network identity.
- AE2 resolves the bound Wireless Access Point, requires the WAP to be active and
  ticking, the player to be in range and in the same dimension, the grid to be
  booted and powered, and the terminal item to retain enough AE power. All moves
  use AE2's powered item transfer APIs with the player's action source. This AE2
  version exposes no separate console-security permission service in its public
  API, so no invented gate is added.
- Tom uses the real `StorageTerminalBlockEntity` at the bound position. The block
  must be loaded, still in Tom's remote-activate tag and a real terminal, and the
  player must pass Tom's own `canInteractWith` beacon/dimension rules plus the
  advanced terminal range. Reads enumerate the live merged handler built from the
  terminal's own network access; inserts and withdrawals use the terminal's real
  `pushStack`/`pullStack` paths. Tom has no terminal item energy.

Multiple carried terminals pointing at the same physical network produce one disk
with a stable selection rule: available terminals are grouped by a stable network
key (controller, grid or Tom cable network), then the earliest bound position wins.
Networks already exposed by a storage generator are excluded by storage identities.
Cross-drive transfers also compare the same network identities, so two views of the
same real storage cannot exchange items.

Terminal disks are transient: they are not added to path-rule automatic filing and
cannot be bound to the sharing system. Offline or shared resolution fails closed;
no snapshot, second inventory or shadow quantity is kept. The normal server-side
transfer tickets, real-quantity checks and partial-acceptance rules still apply.

```text
# Development-only optional dependencies; none is bundled.
toms-storage            compileOnly + runtimeOnly
refined-storage 2.0.9   compileOnly + runtimeOnly
ae2 19.2.20             compileOnly + runtimeOnly (+ GuideME for dev runtime)
```



### Same real storage, multiple anchors

Two Inventory Connectors or generators can end up on the same cable network, and a
Tom connector can touch storage that a Sophisticated Storage controller also
exposes. Duplicate disks are prevented by comparing actual member sets (network
nodes and inventory positions), not just generator or anchor UUIDs:

- the first claimed generator wins; a later generator whose current members
  intersect an earlier generator's proven baseline is not exposed;
- an anchor that is already covered by another generator's proven network is
  rejected at placement, while a network that merges later keeps both blocks and
  hides the later disk;
- an earlier generator whose baseline is missing is resolved live before the
  comparison, so old worlds and newly placed generators cannot silently mount the
  same storage twice;
- the hidden disk's layout is never deleted. Once the overlap disappears the disk
  can resolve again from its preserved layout;
- cross-drive transfer tickets additionally compare the disk storage identities,
  so a transient overlap cannot copy or move items between two views of the same
  real storage.
- Refined Storage is compared by the live `Network` object: a later generator whose
  controller resolves to the same network is hidden. Independent RS networks are
  ordinary disks for cross-drive transfers and still go through the normal storage
  identity, real-quantity and ticket checks; no network-type blanket rejection is
  applied.

## Access boundaries

- `getPlayerDisks`, `findDisk` and `withDisk` only expose the disk to its owner.
  Other players receive no disk and no handler. The block entity and world index
  remain authoritative while the owner is offline, but access is only resolved for
  an online owner because the existing API is per-`ServerPlayer`; no snapshot or
  second inventory is created for offline access.
- The disk cannot be bound to the sharing system; shared entries never resolve to a
  generator disk.
- The generator does **not** add an owner check to the anchor itself. Other players,
  hoppers, pipes, terminals and the anchor GUI still use the storage mod's own
  rules. The owner UUID only controls this mod's disk listing and access.
- Breaking the generator or the anchor removes the registration and releases the
  ticket. A later generator gets a new UUID; an existing layout is not guessed onto
  a new anchor. The real storage blocks are never modified by this lifecycle.

## Optional dependencies and limits

- Sophisticated Storage `1.21.1-1.6.24.2256` and Sophisticated Core
  `1.21.1-1.5.44.2506` are `compileOnly` plus development `runtimeOnly`.
- Tom's Simple Storage `WQAMoIMC` (2.4.2, NeoForge 1.21.1) is `compileOnly` plus
  development `runtimeOnly`.
- Refined Storage `2.0.9` (Modrinth version `lHHiI26k`, NeoForge 1.21.1) is
  `compileOnly` plus development `runtimeOnly`.
- None of these mods is bundled or required. Without them the client and server
  still start; unsupported anchors are simply unavailable. With only one of them
  installed, that path works without the others.
- Tom networks whose merged handler contains a cable connector, wireless link or
  any other connector type that cannot expose its connected inventory positions
  are rejected. This is deliberate: the integration cannot prove the full member
  set, so it fails closed instead of showing a partial network.
- A Tom network is first usable when its boundary can be proven (all scanned faces
  loaded). A network that is already cut by unloaded chunks stays unavailable
  until the player loads those chunks by other means; the generator never
  force-loads the whole network.
- Tom's filters, priority and remaining semantics are not bypassed or reimplemented;
  the disk uses the real merged handler exactly as Tom builds it.
