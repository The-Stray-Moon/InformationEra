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

## Management panel and additional chunk loading

Right-clicking the generator itself (not the anchor) opens an owner-only panel.
The block uses `useWithoutItem`, so holding an item still gets the normal item
path and sneaking can still place blocks against it; the client sends an open
request and the server resolves the real generator UUID from the dimension and
block position. Other players receive a denial and no panel state.

The panel is a real Minecraft `Screen` (`GeneratorPanelScreen`, an
`ApricityScreen` subclass) opened with `Minecraft.setScreen`, so ESC, the close
button, screen replacement and world exit all follow vanilla `Screen`
lifecycle. AUI renders its template document and provides the t01-ore
window/card/button/badge components; the document is owned by the Screen and is
destroyed with it. The Screen does not pause the game (`isPauseScreen` is
false), because pausing a singleplayer integrated server would stop the state
packets the panel needs; server-side validation and persistence run
independently of whether the Screen is alive.

While the panel is open, its document has a full-screen hit-testable backdrop,
so clicks outside the panel neither reach the world/container nor the AUI
overlays underneath. Persistent AUI overlays that AUI would otherwise draw on
top of any Screen (explorer windows, the taskbar, settings/path-rule windows)
are temporarily suspended and restored on close; their own state, tabs and
folders are not modified.

It shows the owner, anchor kind, dimension,
live network status (anchor or optional mod missing, incomplete network, duplicate
network, RS/AE power loss or missing permission), the number of forced chunks and
a 17×17 chunk map centred on the generator. Panning and zooming are document-local
AUI pointer/wheel operations; no system mouse, keyboard or window input is used.
Each open/refresh uses a fresh request id; only the reply matching the current
panel is applied, and late replies after close are dropped.

The map is a real top-down terrain layer, not a synthetic 17×17 grid:

- On open/refresh the server reads only chunks that are already loaded
  (`getChunkNow`; it never loads or generates a chunk) and samples a 12×12
  surface grid per chunk (about 1.33 blocks per sample) with the world-surface
  heightmap. The sampling is read-only and still revalidates the owner, generator
  identity, dimension, distance and current network first.
- Each sample is classified as water, grass, foliage, sand, dirt, stone, deepslate,
  wood, snow, ice, plant, lava, metal, built or void. Water brightness comes from
  the real `OCEAN_FLOOR` depth (shallow/deep bathymetry); land uses slope shading.
  Land/material colours come from Minecraft's own `MapColor`, water uses a
  depth-driven blue ramp, so the client stores no block or map data. Unloaded
  chunks carry index 0 and are rendered as dark hatching, never as fake terrain.
- The whole sample matrix is Deflate-compressed and Base64-encoded. A full 17×17
  map (12×12 samples per chunk) is about 17 KB of state payload and the server
  sampling is a few milliseconds once warm. Chunk-edit saves reuse the terrain
  already on screen instead of rescanning the world; only open and refresh
  requests send new terrain.
- The client draws the terrain on an AUI canvas below the transparent chunk hit
  grid, then overlays independent 1px 16-block chunk boundaries, the union outline
  of the forced area, a marker for the generator chunk and chunk coordinates. The
  hit cells have no border or background of their own, so the chunk grid is drawn
  once by the canvas rather than becoming a second per-cell UI grid. Click, hover,
  pan and zoom keep the same face-connectivity semantics because the hit cells are
  still the authoritative interaction layer.

- Additional chunks are mirrored in the generator block entity and the world index
  together with a revision. The block entity copy survives chunk saves even when the
  index is read before all data is available; the higher revision wins and is written
  back to the other copy. They are never inferred from the client and never replace another
  mod's tickets.
- Every save request carries the expected revision and the full desired chunk
  set. The server re-checks the owner, generator UUID/position/dimension, current
  distance, persisted revision, map radius (`8` chunks), total cap (`25` forced
  chunks including the generator chunk) and 4-face connectivity to the generator
  chunk. Diagonal, detached or out-of-range chunks are rejected; they are not
  silently dropped or clamped.
- Chunk edits are allowed only while the current network validation passes. A
  failed runtime check revokes every extra ticket and leaves only the generator
  chunk loaded; the saved selection is kept but marked inactive. Power/network
  recovery re-applies the saved selection after a fresh validation.
- Validity checks are atomic: the desired set is validated before any ticket is
  removed or added, then only the diff is applied through this mod's
  `TicketController`. The generator chunk is always forced.
- Breaking the generator releases the generator chunk and every extra chunk tied
  to that block position. Server startup restores the persisted selection only
  after validating its shape, then re-validates the live network; damaged
  selections are cleared.
- The generator still does not force-load arbitrary storage-network members by
  itself. Extra chunks are an explicit owner choice, bounded by the connected map
  and the total cap; unloaded out-of-range network chunks keep the existing
  fail-closed disk behaviour.

The generator's own chunk is force-loaded through NeoForge's `TicketController`
API. No vanilla `setChunkForced` call is used, so other mods' tickets are
untouched. NeoForge region tickets load the current chunk plus the API's minimal
surrounding radius.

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
