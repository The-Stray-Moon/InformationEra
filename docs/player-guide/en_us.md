# Information Era In-Game User Guide (Draft)

For Minecraft 1.21.1, NeoForge, and Information Era 1.0.3. Each second-level heading represents one in-game guide page; the page order is the reading order. This guide only describes features that are currently implemented.

## 01 Guide and Version

Welcome to Information Era. This mod organizes item inventories into information disks that you can browse, search, automatically sort, and share, with a desktop-style interface powered by ApricityUI.

Using this guide:

- Open any chapter from the contents panel on the left.
- Use “Previous page” and “Next page” to read in order.
- Enter a name, action, keyboard shortcut, or problem keyword in the search box. Search supports both consecutive text and fuzzy queries whose characters appear in order.
- Search for terms such as “quick start,” “deposit,” “sharing,” or “power” to quickly find related pages.

Many windows put help inside the relevant menu: sorting, grouping, views, columns, and filters in File Explorer; disk and file context menus; and related entries in Sharing, Settings, and the Start menu all open the matching section of this guide. Only windows without a suitable menu show a help button in the title bar. A help item never changes sorting, grouping, or file operations; it only opens the guide.

The storage generator is an exception: it uses a separate native screen and cannot host the desktop guide directly. The footer help first leaves the generator panel for the inventory screen, then opens the guide. Closing the guide leaves you in the inventory screen.

Complete gameplay is currently available on NeoForge 1.21.1. The required dependencies are ApricityUI 1.2.7 or later and Curios 9.0.0 or later. Other storage-network integrations are optional and only appear when the corresponding mods are installed.

## 02 Five-Minute Quick Start

Goal: create your first personal disk, then deposit and withdraw your first item.

1. Craft one Quantum Collapse Reactor and at least one Quantum Self-Trapping Memory Card. See “Core Items and Recipes” for the recipes.
2. Keep the reactor in your inventory or equip it in the Curios `trinkets` slot. It authorizes conversion between items and information and does not require power itself.
3. Press `E` to open your inventory. When the mod taskbar appears at the bottom, open the Start menu.
4. Click a memory-card slot in the Start menu, then click a memory card in your inventory to install it. A card receives its own disk identity the first time it is inserted into the device.
5. Open File Explorer from the taskbar. You can also press `K` while the desktop is visible.
6. Press `Alt + left-click` on a real slot in your inventory or a chest to deposit its items into the current disk. If a File Explorer folder is focused, the items go into that folder; otherwise, they go into the current disk's root directory.
7. Press `Alt + left-click` on an item file in File Explorer to withdraw items into your inventory.

If the taskbar does not appear, make sure you have opened a vanilla container screen such as the inventory, a chest, or a crafting table rather than simply looking at the world.

## 03 Desktop, Taskbar, and Device

The mod desktop and taskbar only appear on vanilla container screens, such as the inventory, chests, and crafting tables. They do not appear during normal world view, on other ordinary screens, or on native ApricityUI container screens.

Taskbar apps:

- Start menu: visible while you carry or equip a Quantum Collapse Reactor. Use it to install memory cards, path-rule chips, and the Quantum Entanglement Locator Anchor.
- File Explorer: visible when at least one disk is available. This is the main window for browsing and organizing items, with support for multiple windows and tabs.
- Built-in Workbench: visible when at least one disk is available. Use it to craft in batches with items from disks.
- Path Rules: opens only after a rule chip is installed. The taskbar entry is visible when a rule chip or disk is available; use it to edit automatic-sorting rules. Multiple windows are supported. Clicking it without a chip asks you to install one first.
- User Guide: visible while you are in a world; this is the guide app.
- Settings: visible while you are in a world. Use it to adjust client preferences and the desktop appearance.
- Disk Settings: normally opened from a disk context menu in File Explorer. After a window has been opened, the taskbar displays it as its own group.
- Sharing: opened from a disk or folder context menu in File Explorer via Share…. Sharing has no taskbar button of its own; its window (including when minimized) belongs to the File Explorer button, and the badge shows the combined count of File Explorer and sharing windows.

Windows support title-bar dragging, minimizing, maximizing, and resizing from their edges. Their positions and sizes are saved in the client configuration. All desktop windows close when you leave the world.

Each window puts help at the bottom of the most relevant menu first. The help button in the Start menu title bar opens this page, and the no-card hint can open the core-items page. The storage generator does not show the desktop: its footer help leaves the panel for the inventory screen, then opens the generator chapter; closing the guide leaves you in the inventory screen.

To exchange items with a device slot, click the device slot and then click an inventory slot. The locator anchor has only one slot; multiple memory cards and path-rule chips can be installed. The reserved function-module slots currently have no installable modules or corresponding interface.

## 04 Core Items and Recipes

All of the following are shaped crafting-table recipes. Each line represents one row of the crafting grid, and a space represents an empty slot.

### Quantum Self-Trapping Memory Card

Purpose: provides a personal disk and binds it to the disk identity stored on the card. Insert it from the Start Menu card slot; the first insert creates its own disk. The memory card no longer limits the disk's item quantity; it only determines which disk you access. A card has a maximum stack size of 1. Right-click while holding it to cycle through its appearance colors; this does not change its disk identity or contents.

```text
I I
RGR
I I
```

- `I`: Iron Ingot
- `R`: Redstone Dust
- `G`: Glass

### Orbital Quantization Chip

Purpose: edits and stores path rules. The chip itself never sorts items; rules must be saved to a disk and Auto Sort enabled there. A chip has a maximum stack size of 1. Right-click to cycle through its appearance colors.

```text
RPR
PQP
RPR
```

- `R`: Redstone Dust
- `P`: Paper
- `Q`: Nether Quartz

### Quantum Collapse Reactor

Purpose: authorizes conversion between items and information. It is required for personal memory-card disks, automatic sorting, and related features.

By default crafting produces only the reactor; if the server enables `reactor.comesWithMemoryCard` in `config/informationera-common.toml`, crafting also grants one unbound memory card, which receives its disk identity on first insertion.

```text
ODO
DND
ODO
```

- `O`: Obsidian
- `D`: Diamond
- `N`: Nether Star

### Quantum Entanglement Locator Anchor

Purpose: allows access to shared disks and network disks exposed by storage generators. Only one can be installed in the device.

```text
 A
RER
 I
```

- `A`: Amethyst Shard
- `R`: Redstone Dust
- `E`: Eye of Ender
- `I`: Iron Ingot

### Quantum Coherence Generator

Purpose: place it above a supported storage-network anchor to expose that network's inventory as a disk and optionally force-load related chunks. Accessing its network disks requires a Locator Anchor; crafting consumes a Reactor and an Anchor, so keep a Reactor for personal-disk access.

```text
OQO
ALA
OIO
```

- `O`: Obsidian
- `Q`: Quantum Collapse Reactor
- `A`: Quantum Entanglement Locator Anchor
- `L`: Eye of Ender
- `I`: Block of Iron

## 05 Disks and the File Model

An Information Disk has no total item-quantity limit. Inventory and UI totals are counted with 64-bit integers (long), so they can go far beyond 2.1 billion items; when a total would pass the long maximum it stays at the maximum instead of wrapping negative. Slots, real containers, and storage providers still follow their own stacking, filtering, and capacity rules.

Multiple memory cards correspond to separate, independent disks. They are not merged into one disk, and their files are not synchronized automatically. Disk data follows the identity assigned when a card is first inserted into the device. Removing a card makes its disk temporarily unavailable; reinstalling the same card restores access.

A new disk contains a root directory, the four preset folders “Blocks,” “Food,” “Tools,” and “Weapons,” and a Recycle Bin. Disk names can contain up to 64 characters and cannot contain `/ \ : * ? " < > |`. Folders can be nested up to 64 levels deep.

Important concept: a “file” on a disk is an alias for item inventory, not an independent copy of that item stack.

- The same kind of item can have multiple file aliases in different folders.
- All of these aliases display quantities from the same underlying inventory.
- Copying a file normally adds an alias; it does not duplicate the item quantity.
- When the last available alias is removed or the inventory is emptied, whether zero-stock aliases remain depends on disk settings and permissions.

The “Allow items with 0 stock” option in Disk Settings controls whether zero-stock aliases are retained. Enable it when you want to keep category entries available over the long term.

## 06 Depositing and Withdrawing Items

### Deposit from a real slot

On a vanilla container screen such as your inventory or a chest, press `Alt + left-click` on a real item slot. The items go directly into a disk without passing through the mouse cursor.

Hold `Alt + left-click` and sweep the mouse across other real item slots in the same container screen to deposit every item along the way. Each slot is handled at most once per gesture; empty slots and slots that cannot be deposited are skipped. Releasing the left button or `Alt` ends the gesture, and the next sweep must start with a new press.

You can also hold the left button on a real slot and drag onto a folder row, an address breadcrumb, or empty space in the File Explorer content area, then release to deposit into that folder. Releasing on a file row does not deposit.

The destination is determined in this order:

1. A destination explicitly specified by the current operation.
2. The currently focused File Explorer folder.
3. The current disk's root directory.

If File Explorer is not open, items go to the current disk's root directory by default. There is no default folder named “Downloads.”

### Deposit carried items

Pick items up onto the cursor using the normal vanilla controls, then click a destination folder row, an address breadcrumb, or empty space in the File Explorer content area to deposit the carried items into that folder.

### Withdraw into your inventory

Press `Alt + left-click` on an item file in File Explorer. If your inventory does not have enough room, only part of the stack is withdrawn; the remainder stays in the disk inventory. You can also drag an item file directly onto an inventory slot.

### Withdraw into a specific slot

Drag an item file from File Explorer onto a real container slot outside the window to withdraw items directly into that slot.

### Personal disks versus network disks

Personal memory-card disks require a Quantum Collapse Reactor to authorize conversion. Access to AE2, Refined Storage, and other network disks is also subject to the original network's online state, power, and permissions. This mod handles items only, not fluids or energy.

## 07 Organizing Files, Copying, and the Recycle Bin

### Organizing within one disk

- Left-drag: move files or folders.
- `Ctrl + left-drag`: copy file aliases without increasing the real item quantity.
- `Alt + left-drag`: also copy file aliases.
- Right-drag: open an action menu at the drop target.
- `F2`: rename a single selected entry.
- `Delete`: move selected entries to the Recycle Bin.
- `Shift + Delete`: permanently delete selected entries; use with caution.

File Explorer provides common file actions such as copy, cut, and paste, but its current Undo and Redo actions do not revert these file operations. Undo and Redo do work in the Path Rules editor; do not confuse the two.

### Operations across disks

Dragging across disks is not a simple alias copy. It performs a real item transfer that requires confirmation. Transfer tickets expire after 45 seconds. Batch operations have selection limits, and dangerous operations are rejected when the source and destination actually refer to the same inventory.

### Recycle Bin

The Recycle Bin supports restoring entries, permanently deleting them, and emptying the bin. The default retention period is 30 days, but automatic cleanup currently runs only when the primary memory-card disk changes. Other disks are not cleaned automatically at the same time.

Shared disks do not include a Recycle Bin. Before deleting shared content, confirm that you have write access and understand that the operation directly affects the owner's real inventory.

## 08 Search, Filters, Sorting, and Views

### Search by file name

The File Explorer search box performs case-insensitive substring matching against file display names and supports the `*` and `?` wildcards. With Just Enough Characters installed, ordinary text queries can also use pinyin matching; wildcard queries still match the original file name.

If the current folder has no results, the interface may offer “Search in subfolders.” Use it to navigate to the first matching entry.

### Search for the current item

Press `Alt + F` to search every folder on the current disk for the complete item identity, excluding the Recycle Bin. This mode matches the item itself, including its component data; it is not a fuzzy file-name search. It prefers the item hovered in JEI/EMI, then falls back to the selected item in File Explorer. Editing the search box manually exits this mode.

### Filters

Filters are divided into four categories: item tags, source mods, creative-mode tabs, and keywords. Conditions within one category are combined with OR, while different categories are combined with AND. For example, if you select two mods and one tag, a result may come from either mod but must still satisfy the tag condition.

“Expand all subfolders” and “Deduplicate items” only change the browsing scope or presentation; they do not modify inventory. Frequently used conditions can be saved as client-side filter templates.

### Sorting, grouping, and views

Sorting, grouping, views, and columns each use a separate menu. Every menu ends with a help item that closes the menu and opens the matching section of this page.

#### Sorting

Click column headers to sort, or use the sorting menu in the toolbar. The menu can sort by name, date, type, size, author, source mod, rarity, durability, stack size, enchantment state, containing folder, and other columns, and can toggle folders-first ordering and ascending/descending order. The “Sorting help” item at the bottom does not change the sort order.

#### Grouping

Grouping options include name, date, type, size, author, source mod, rarity, durability, stack size, enchantment state, and containing folder. The grouping menu can also reverse group order, expand or collapse all groups, and open “More grouping options.” The “Grouping help” item at the bottom does not change the grouping.

#### Views

File Explorer provides details, content, list, tiles, slots, and several icon-size views. View settings can be saved separately for each folder, used as a default template, or restored to their defaults. The help link at the bottom of the view menu returns to this section.

#### Column configuration

The column-header context menu can fit this column or all columns, show or hide common columns, reset column widths, and group by that column. The “Column help” item at the bottom returns to this section.

## 09 Path Rules and Automatic Sorting

Path rules automatically transfer items that newly enter your main inventory into matching disks and folders.

The most important distinction: a rule chip is an editing workspace. Automatic sorting is performed by a disk that contains the saved rules and has “Auto Sort” enabled. Saving rules only to a chip does not make a disk sort items.

### Basic setup

1. Craft an Orbital Quantization Chip and install it in the device.
2. Open Path Rules from the taskbar.
3. Create or edit a rule, including its matching conditions, destination path, priority, and enabled state.
4. Save the rules to the destination memory-card disk or another disk container that supports automation.
5. Enable “Auto Sort” on that disk.
6. Keep a Quantum Collapse Reactor in your inventory and allow new items to enter main-inventory slots 9–35.

Each container supports up to 16 user rules, plus a special rule and a root fallback rule. User priorities range from `-10000` to `10000`. The root fallback always runs last. It cannot be deleted, copied, or reprioritized, but its destination can be changed.

### Trigger scope and failure behavior

The system checks every 10 ticks and only processes quantities newly added to main-inventory slots 9–35. Existing items, new items in the hotbar, and movement between inventory slots do not trigger transfers.

If a destination folder is missing, access is denied, or the destination cannot accept the items, the system tries other matching rules or disks. If every attempt fails, the items remain in your inventory. When automatic directory creation is disabled, a missing path makes the rule fail safely. If the root fallback destination is unavailable, the executing disk's root directory is used instead.

### Special categorization

The special rule supports four categorization methods:

- Tag: generates directories from the item-tag hierarchy.
- Mod: groups items by their registry namespace.
- Creative tab: uses the creative tab that contains the fewest items among those associated with the item.
- Initial: groups by the first character of the item name. Chinese names can use the pinyin initial; if no letter is available, the default destination is used.

The category tree can be placed in the disk root or under a common `Auto Categorization` folder. That folder name remains in English so that changing languages does not invalidate existing paths.

The editor supports creating, copying, deleting, reordering, enabling and disabling, undo, redo, reload, save, and save as. Rule previews are client-side estimates; registry or language differences on dedicated servers can cause minor differences.

## 10 Quantum Coherence Generator and Chunk Loading

The Quantum Coherence Generator exposes a supported third-party storage network as a personal network disk.

### Placement

The generator must be placed directly above a supported anchor by clicking the anchor's top face. You must sneak while placing it on AE2, Refined Storage, Storage Drawers, or Beyond Dimensions anchors to avoid triggering the original block's right-click interaction.

Supported anchors:

- Sophisticated Storage: Controller.
- Tom's Simple Storage: Inventory Connector; terminals and cable proxies do not represent the complete network.
- Storage Drawers: Controller or Framed Controller; the Controller IO is not an anchor.
- Refined Storage: normal, colored, or creative Controller.
- Applied Energistics 2: ME Controller.
- Beyond Dimensions: Network Interface or Network Terminal block; the Network Control block has no persistent network identity suitable for this purpose.

One physical network can be exposed by at most one generator. A duplicate generator reports a network conflict. Removing the anchor drops the generator and releases its chunk-loading tickets.

### Opening and access

Right-click the generator to open its status panel. The maximum interaction distance is 16 blocks, and only the player who placed it can operate it. Its disk is visible only to the owner, and the device must contain a Quantum Entanglement Locator Anchor. Generator disks cannot be shared.

### Force-loading chunks

The chunk map is centered on the generator's chunk and displays a 17×17 area with a radius of 8 chunks. The generator's own chunk is always force-loaded. You can select up to 24 additional chunks, for a maximum total of 25.

Additional chunks must connect to the current force-loaded region through their four cardinal edges. Diagonal contact and disconnected islands are not allowed. If saving fails, the plan rolls back to only the generator's own chunk.

The generator does not power the network. AE2 and Refined Storage networks must still be online and satisfy their own power and permission requirements. If a network is not fully loaded, the generator does not misreport it as an empty inventory.

## 11 Storage Networks and Wireless Terminals

With supported mods installed, their networks or carried terminals can appear in the disk list. A physical network is shown as only one disk. If a generator already exposes that network, a carried terminal does not provide a duplicate disk.

Supported carried terminals:

- AE2: Wireless Terminal and Wireless Crafting Terminal. These require a valid network link, network power, and terminal charge.
- Refined Storage: Wireless Grid and Creative Wireless Grid. These require an online, powered network and the relevant permissions.
- Tom's Simple Storage: Advanced Wireless Terminal only.
- Beyond Dimensions: Network Terminal item.

Network access continues to follow the original mods' rules:

- AE2 / Refined Storage: the network must be online and powered. RS also checks viewing, inserting, and extracting permissions separately.
- Beyond Dimensions: block-network access requires the viewer to be a network member; item-terminal availability follows the current integration implementation.
- Storage Drawers, Sophisticated Storage, and Tom's Simple Storage: only the real item inventories supported by each integration are exposed.

This mod does not read or write fluids or energy in these networks, and it does not bypass their filtering, priority, or security settings.

Sophisticated Backpacks integration is enabled by default. A server can disable it with `backpackIntegration.enabled` in `config/informationera-common.toml`. When disabled, the mod no longer scans backpacks, creates layouts, or moves backpack items.

## 12 Built-in Workbench and Batch Crafting

The Built-in Workbench uses the real vanilla crafting system while drawing ingredients from disks and crafting in batches.

### Basic operation

1. Open Workbench from the taskbar.
2. Arrange a recipe template in the 3×3 crafting grid.
3. Select one supply disk or enable “Read all disks.”
4. Choose whether the output goes to your inventory or a disk.
5. Adjust the batch count and start crafting.

Items in the crafting grid are templates and are not consumed by batch crafting. Each batch withdraws one corresponding ingredient for every non-empty grid slot from the supply source and handles container items returned by the recipe.

A single request performs at most 1,024 actual batches. The available count shown by the interface is also limited by the real ingredient quantities. If execution fails partway through, only completed batches are committed, and ingredients already withdrawn for the unfinished batch are rolled back.

Supplying ingredients from a personal memory-card disk requires a Quantum Collapse Reactor. Real slot-based or network inventories do not require that reactor, but their own network conditions still apply. Shared disks cannot supply the Built-in Workbench and are not used as supplies by “Read all disks.”

## 13 Shared Disks and Access Permissions

Sharing requires a Quantum Entanglement Locator Anchor. It does not copy inventory; instead, it gives other players a controlled view of the same real disk.

Open the sharing window from the Share… item in the File Explorer context menu for a disk or folder. The left side lists shares available to you; the right side edits access rules for the current folder. Rules are edited in a local draft and submitted together by Apply or OK, while the effective-access preview is evaluated locally from inherited rules and the draft. The sharing window shares the File Explorer taskbar button; minimizing, restoring, and closing are handled by the File Explorer group.

### Share subjects and permissions

You can create rules for:

- All players.
- A specific player.
- A vanilla scoreboard team, whose membership is read in real time.

Permission levels are No Access, Read Only, Read/Write, and Manage. The disk owner always has Manage permission.

### Folder rules and inheritance

Access control is stored per folder and evaluated from the root toward the target. Within each level, rules are checked from top to bottom, and the last matching rule overrides the inherited value. You can therefore allow reading in a parent folder while explicitly denying it in a child folder.

Recipients only see nodes to which they have read access. Names of inaccessible ancestors are not disclosed, and neither the Recycle Bin nor hidden aliases appear in the shared projection.

A folder manager can manage its child folders but cannot manage the root directory. Only the disk owner can stop sharing the entire disk. When a memory card or shared entity changes hands, the old access-control entries become invalid, and the new holder does not inherit the old management rights.

### Limits and offline access

- Generator disks and carried terminals cannot be shared.
- Shared disks have no Recycle Bin.
- Shared disks do not participate in automatic sorting and cannot supply the Built-in Workbench.
- While the owner is offline, memory-card disks can be read from the saved world. Other third-party disks are available only if their integration supports persistent offline access.
- An unavailable offline disk is explicitly marked unavailable rather than being displayed as an empty disk.

Shared write operations modify the real inventory. Before granting Read/Write or Manage access, protect important folders with stricter child-directory rules.

## 14 Settings, Configuration, and Saved Data

Client preferences are stored in `config/informationera-client.toml`, and window geometry is stored in `config/informationera-window.json`. Common client options include:

- Double-clicking an item to view its recipes, and whether File Explorer minimizes after opening a recipe.
- Whether item tooltips show disk quantities.
- Cross-disk copy quantities, alias policies, and batch confirmations.
- Same-disk conflicts, emptied aliases, template overwrites, and chip-initialization prompt policies.
- Whether the workbench reads all disks, the output destination, and the last supply disk.
- Quick access, per-folder views, filter history, filter templates, and taskbar position.

Disk Settings can change the name and color, control whether zero-stock items are allowed, and show the owner and source. Only the owner of a local disk or the root manager of a shared disk can make these changes.

The common server configuration is located at `config/informationera-common.toml` and controls Sophisticated Backpacks integration (`backpackIntegration.enabled`) and whether crafting a reactor also grants a memory card (`reactor.comesWithMemoryCard`).

The world save stores disk layouts and device slots, path rules, disk settings, and shared access control separately. Back up the entire save directory rather than only a memory-card item.

## 15 Keyboard Shortcut Reference

### Global and item actions

- `K`: open File Explorer while the desktop is visible.
- `Alt + left-click`: deposit from a real slot; hold and sweep across multiple real slots to deposit continuously; withdraw from a File Explorer item file into your inventory.
- `Alt + R`: view recipes for the single selected item; requires JEI or EMI.
- `Alt + U`: view uses for the single selected item; requires JEI or EMI.
- `Alt + F`: search the entire disk for the current item identity.

### File Explorer

- `Ctrl + T`: open a new tab.
- `Ctrl + W`: close the current tab.
- `Ctrl + Tab` / `Ctrl + Shift + Tab`: switch to the next or previous tab.
- `Ctrl + 1` through `Ctrl + 9`: switch to a specific tab.
- `Ctrl + N`: open the current folder in a new window.
- `Ctrl + A / C / X / V`: select all, copy, cut, and paste.
- `Ctrl + F` or `Ctrl + E`: focus the search box.
- `F4`: focus the address bar.
- `F5` or `Ctrl + R`: refresh.
- `Backspace`: go back.
- `Alt + Left Arrow` / `Alt + Right Arrow`: go back or forward.
- `Alt + Up Arrow`: go to the parent folder.
- `Alt + Enter`: view properties.
- `F2`: rename.
- `Delete` / `Shift + Delete`: move to the Recycle Bin or permanently delete.
- `Shift + F10`: open the context menu.

### Path Rules editor

- `Ctrl + O`: open rules.
- `Ctrl + S`: save.
- `Ctrl + Shift + S`: save as.
- `Ctrl + Z`: undo.
- `Ctrl + Y` or `Ctrl + Shift + Z`: redo.
- `Ctrl + D`: duplicate a rule.
- `Delete`: delete a rule.

## 16 Troubleshooting

### The taskbar does not appear

Press `E` to open your inventory, or open a vanilla container screen such as a chest or crafting table. The mod taskbar does not appear during normal world view. Also confirm that you are using NeoForge 1.21.1 and have installed ApricityUI and Curios.

### Pressing K does nothing

`K` only works while the desktop is visible. Open a vanilla container screen first and confirm that at least one disk is available. Otherwise, install a memory card through the Start menu first.

### The Start menu or disk entry does not appear

The Start menu requires a Quantum Collapse Reactor in your inventory or Curios slots. File Explorer requires at least one available disk. Check that the memory card is installed in the device and that the reactor is still on your person.

### You cannot deposit into or withdraw from a personal disk

Confirm that the Quantum Collapse Reactor is still in your inventory or a Curios slot, the destination disk is available, your inventory has enough room, and the destination folder is writable. For network disks, also check the original network's power, range, permissions, and terminal state.

### Automatic sorting does not work

Check the following in order:

1. Is a Quantum Collapse Reactor on your person?
2. Are the rules saved to the executing disk rather than only to the chip?
3. Is “Auto Sort” enabled on that disk?
4. Is the rule enabled, and are its conditions and priority correct?
5. Did the items newly enter main-inventory slots 9–35 rather than the hotbar or an existing slot through internal movement?
6. Does the destination path exist, allow writes, and accept the items?
7. Is the disk a shared or terminal disk that does not support this automation?

### The generator reports offline, conflict, or unavailable

Check that the anchor is still a supported block, the generator is directly above it, you are the owner, and a locator anchor is installed in the device. Confirm that no other generator exposes the same physical network, then check AE2/RS power, online state, and permissions. If the network is not fully loaded, wait for the relevant chunks to load rather than treating an empty list as evidence of item loss.

### The force-loaded region cannot be saved

Additional chunks must connect to the current region through cardinal edges, and the total including the generator's chunk cannot exceed 25. Remove diagonal or disconnected selections and try again.

### The workbench has no ingredients or cannot craft

Confirm that the correct supply disk is selected, template items exactly match the real items' components, and the disks contain enough ingredients. A personal disk also requires the reactor for conversion. Shared disks cannot provide supplies, and one request performs at most 1,024 batches.

### You cannot see or modify a shared disk

Confirm that a locator anchor is installed in the device, the share is still active, and you have read or write permission for the relevant folder. Check every rule from the root to the target, because a later child-directory rule can override a parent allow rule. Some third-party network disks cannot be read while their owner is offline.

## 17 Current Limits and Notes

- Complete gameplay currently targets NeoForge 1.21.1. Other development targets do not imply that the same gameplay content is available.
- The mod has no independent energy system, upgrade items, or operational function-module interface. Energy for AE2, RS, and other networks remains managed by their original mods.
- Copying a file normally copies an alias, not the real item quantity.
- File operations in File Explorer currently have no functional undo/redo history.
- “Open with > Notepad” is not a functional text editor.
- “Create shortcut” currently copies a file alias.
- Only items are handled, not fluids or energy.
- Shared, terminal, and generator disks each have their own automation, supply, Recycle Bin, or sharing restrictions; see the corresponding chapters.
- Use the confirmation prompts for permanent deletion, cross-disk transfers, and shared writes, and back up the save before important operations.
