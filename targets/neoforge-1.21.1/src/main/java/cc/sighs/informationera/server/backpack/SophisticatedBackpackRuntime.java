package cc.sighs.informationera.server.backpack;

import cc.sighs.informationera.disk.DriveKey;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.util.ItemStacks;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.BackpackWrapper;
import net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.IBackpackWrapper;
import net.neoforged.neoforge.items.IItemHandler;
import top.theillusivec4.curios.api.CuriosApi;
import top.theillusivec4.curios.api.type.inventory.IDynamicStackHandler;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 直接使用精妙背包官方 API 的运行时实现。
 *
 * <p>只在 {@link BackpackDrives#available()} 为 true 后被解析；未安装精妙背包时这个类不会被
 * 加载，因此不会影响既有功能。
 *
 * <p>库存始终是背包自己的真实 ItemHandler：插入/取出/丢弃都直接调用它的槽位，
 * 不复制、不缓存物品数量作为第二份库存。磁盘布局由 {@code PlayerDisk} 独立保存。
 * 该 Handler 不是标准 capability 暴露的 Input/Output 过滤视图，而是完整库存本体。
 */
final class SophisticatedBackpackRuntime {

    /** 我们的稳定身份存在物品自定义数据里，而不是名称或槽位。 */
    private static final String DRIVE_TAG = "informationera:backpack_drive";
    /** 嵌套检查用的命名空间：自定义 drive id 与真实精妙背包 contents UUID 分开。 */
    private static final String DRIVE_IDENTITY_PREFIX = "drive:";
    private static final String CONTENTS_IDENTITY_PREFIX = "contents:";
    /** 递归检查自套/循环时允许的最大深度。 */
    private static final int MAX_NESTING = 8;

    private SophisticatedBackpackRuntime() {
    }

    static List<BackpackDriveInfo> drives(ServerPlayer player) {
        HolderLookup.Provider registries = player.registryAccess();
        List<ItemStack> stacks = carriedStacks(player);
        Set<String> used = new LinkedHashSet<>();
        List<BackpackDriveInfo> result = new ArrayList<>();
        for (ItemStack stack : stacks) {
            try {
                if (!BackpackDrives.isBackpackItem(stack)) {
                    continue;
                }
                IBackpackWrapper wrapper = wrapperOf(stack);
                if (wrapper == null) {
                    continue;
                }
                String id = ensureDriveId(stack);
                if (!used.add(id)) {
                    // 复制/指令造出同身份背包：给后出现的那只重新分配，避免两块盘共用布局。
                    id = assignNewDriveId(stack);
                    used.add(id);
                }
                ItemKey icon = ItemStacks.keyOf(stack, registries);
                if (icon == null) {
                    continue;
                }
                result.add(new BackpackDriveInfo(id, icon, stack.getHoverName().getString(),
                        new LiveInventory(id, stack, wrapper)));
            } catch (RuntimeException | LinkageError broken) {
                // 单只坏包只跳过它自己；不刷日志，不影响其余背包和储存卡。
            }
        }
        return result;
    }

    static BackpackDriveInfo find(ServerPlayer player, String driveId) {
        for (BackpackDriveInfo drive : drives(player)) {
            if (drive.id().equals(driveId)) {
                return drive;
            }
        }
        return null;
    }

    static String driveIdForStack(ItemStack stack) {
        if (!BackpackDrives.isBackpackItem(stack)) {
            return null;
        }
        // 先确认精妙 API 能创建 wrapper，再写我们的身份，避免版本不兼容时留下半截状态。
        if (wrapperOf(stack) == null) {
            return null;
        }
        return ensureDriveId(stack);
    }

    /** 物品栈的真实身份集合；读不出来返回 null（调用方必须拒绝嵌套）。 */
    static Set<String> identitiesForStack(ItemStack stack) {
        if (!BackpackDrives.isBackpackItem(stack)) {
            return Set.of();
        }
        try {
            IBackpackWrapper wrapper = wrapperOf(stack);
            if (wrapper == null) {
                return null;
            }
            String own = ensureDriveId(stack);
            return new LiveInventory(own, stack, wrapper).identities();
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    /** 源背包库存（递归）是否包含目标身份；无法证明安全时返回 UNKNOWN。 */
    static BackpackInventory.Nesting contentsContainAny(ItemStack stack, Set<String> targetIdentities) {
        if (!BackpackDrives.isBackpackItem(stack)) {
            return BackpackInventory.Nesting.ABSENT;
        }
        try {
            IBackpackWrapper wrapper = wrapperOf(stack);
            if (wrapper == null) {
                return BackpackInventory.Nesting.UNKNOWN;
            }
            String own = ensureDriveId(stack);
            return new LiveInventory(own, stack, wrapper).containsAny(targetIdentities);
        } catch (RuntimeException | LinkageError failure) {
            return BackpackInventory.Nesting.UNKNOWN;
        }
    }

    // ---------------------------------------------------------------- 身份

    private static String ensureDriveId(ItemStack stack) {
        String existing = readDriveId(stack);
        return existing != null ? existing : assignNewDriveId(stack);
    }

    private static String readDriveId(ItemStack stack) {
        CustomData data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        CompoundTag tag = data.copyTag();
        String raw = tag.getString(DRIVE_TAG);
        if (raw.isEmpty()) {
            return null;
        }
        try {
            return DriveKey.backpack(UUID.fromString(raw));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String assignNewDriveId(ItemStack stack) {
        UUID id = UUID.randomUUID();
        CustomData data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        CompoundTag tag = data.copyTag();
        tag.putString(DRIVE_TAG, id.toString());
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return DriveKey.backpack(id);
    }

    // ---------------------------------------------------------------- 槽位扫描

    private static List<ItemStack> carriedStacks(ServerPlayer player) {
        Set<ItemStack> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<ItemStack> result = new ArrayList<>();
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty() && seen.add(stack)) {
                result.add(stack);
            }
        }
        // 饰品栏不在玩家 Inventory 容器里，单独问 Curios；按同一份官方数据扫描。
        CuriosApi.getCuriosInventory(player).ifPresent(curios -> {
            for (var handler : curios.getCurios().values()) {
                IDynamicStackHandler stacks = handler.getStacks();
                for (int i = 0; i < stacks.getSlots(); i++) {
                    ItemStack stack = stacks.getStackInSlot(i);
                    if (!stack.isEmpty() && seen.add(stack)) {
                        result.add(stack);
                    }
                }
            }
        });
        return result;
    }

    private static IBackpackWrapper wrapperOf(ItemStack stack) {
        if (!BackpackDrives.isBackpackItem(stack)) {
            return null;
        }
        try {
            return BackpackWrapper.fromStack(stack);
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    // ---------------------------------------------------------------- 真实库存

    /**
     * 直接绑定到某只背包物品栈的真实库存。
     *
     * <p>没有第二份物品清单：读数量、插入、取出、丢弃全部落到真实 ItemHandler 的槽位。
     * 插入/取出只使用真实槽位接口，因此容量、组件（{@link ItemKey} 已携带完整组件）、
     * 堆叠上限和部分接受都由背包自己决定。
     */
    private static final class LiveInventory implements BackpackInventory {
        private final String driveId;
        private final ItemStack stack;
        private final IBackpackWrapper wrapper;

        private LiveInventory(String driveId, ItemStack stack, IBackpackWrapper wrapper) {
            this.driveId = driveId;
            this.stack = stack;
            this.wrapper = wrapper;
        }

        private IItemHandler handler() {
            return wrapper.getInventoryHandler();
        }

        @Override
        public Contents contents(HolderLookup.Provider registries) {
            Map<ItemKey, Long> counts = new LinkedHashMap<>();
            Map<ItemKey, String> names = new LinkedHashMap<>();
            try {
                IItemHandler handler = handler();
                for (int i = 0; i < handler.getSlots(); i++) {
                    ItemStack item = handler.getStackInSlot(i);
                    if (item.isEmpty()) {
                        continue;
                    }
                    ItemKey key = ItemStacks.keyOf(item, registries);
                    if (key == null) {
                        continue;
                    }
                    counts.merge(key, (long) item.getCount(), Long::sum);
                    names.putIfAbsent(key, item.getHoverName().getString());
                }
            } catch (RuntimeException | LinkageError failure) {
                // 不把读失败当成空库存；调用方会保持旧布局并拒绝操作。
                return Contents.failed();
            }
            return new Contents(counts, names, true);
        }

        @Override
        public long insert(ItemKey key, long amount, HolderLookup.Provider registries) {
            if (key == null || amount <= 0L) {
                return 0L;
            }
            IItemHandler handler;
            try {
                handler = handler();
            } catch (RuntimeException | LinkageError failure) {
                return 0L;
            }
            long remaining = amount;
            long accepted = 0L;
            boolean progress = true;
            while (remaining > 0L && progress) {
                progress = false;
                for (int slot = 0; slot < handler.getSlots() && remaining > 0L; slot++) {
                    try {
                        ItemStack input = ItemStacks.stackOf(key, remaining, registries);
                        if (input.isEmpty()) {
                            remaining = 0L;
                            break;
                        }
                        ItemStack current = handler.getStackInSlot(slot);
                        if (!current.isEmpty()
                                && !ItemStack.isSameItemSameComponents(current, input)) {
                            continue;
                        }
                        int limit = Math.min(handler.getSlotLimit(slot), input.getMaxStackSize());
                        int room = limit - current.getCount();
                        if (room <= 0) {
                            continue;
                        }
                        ItemStack attempt = input.copyWithCount(Math.min(room, input.getCount()));
                        ItemStack rest = handler.insertItem(slot, attempt, false);
                        int moved = attempt.getCount() - rest.getCount();
                        if (moved > 0) {
                            accepted += moved;
                            remaining -= moved;
                            progress = true;
                        }
                    } catch (RuntimeException | LinkageError failure) {
                        // 不重试已经产生副作用的槽位；已接收数量照实返回。
                        remaining = 0L;
                        progress = false;
                        break;
                    }
                }
            }
            if (accepted > 0L) {
                save();
            }
            return accepted;
        }

        @Override
        public ItemStack extract(ItemKey key, long amount, HolderLookup.Provider registries) {
            if (key == null || amount <= 0L) {
                return ItemStack.EMPTY;
            }
            IItemHandler handler;
            try {
                handler = handler();
            } catch (RuntimeException | LinkageError failure) {
                return ItemStack.EMPTY;
            }
            long remaining = amount;
            ItemStack result = ItemStack.EMPTY;
            for (int i = 0; i < handler.getSlots() && remaining > 0L; i++) {
                try {
                    ItemStack item = handler.getStackInSlot(i);
                    if (item.isEmpty()) {
                        continue;
                    }
                    ItemKey slotKey = ItemStacks.keyOf(item, registries);
                    if (!key.equals(slotKey)) {
                        continue;
                    }
                    int want = (int) Math.min(remaining, item.getCount());
                    ItemStack taken = handler.extractItem(i, want, false);
                    if (taken.isEmpty()) {
                        continue;
                    }
                    if (result.isEmpty()) {
                        result = taken.copy();
                    } else {
                        result.grow(taken.getCount());
                    }
                    remaining -= taken.getCount();
                } catch (RuntimeException | LinkageError failure) {
                    // 不重试已产生副作用的取出；返回已经实际拿到的部分。
                    break;
                }
            }
            if (!result.isEmpty()) {
                save();
            }
            return result;
        }

        @Override
        public long discard(ItemKey key, long amount, HolderLookup.Provider registries) {
            return extract(key, amount, registries).getCount();
        }

        @Override
        public long count(ItemKey key, HolderLookup.Provider registries) {
            if (key == null) {
                return 0L;
            }
            try {
                IItemHandler handler = handler();
                long total = 0L;
                for (int i = 0; i < handler.getSlots(); i++) {
                    ItemStack item = handler.getStackInSlot(i);
                    if (!item.isEmpty() && key.equals(ItemStacks.keyOf(item, registries))) {
                        total += item.getCount();
                    }
                }
                return total;
            } catch (RuntimeException | LinkageError failure) {
                // -1 让调用方把“不可读”当作不满足前置条件，而不是 0 库存。
                return -1L;
            }
        }

        @Override
        public Set<String> identities() {
            try {
                // 先拿一次 handler，确保精妙背包自己的 contents UUID 已经建立/迁移。
                handler();
                LinkedHashSet<String> identities = new LinkedHashSet<>();
                identities.add(DRIVE_IDENTITY_PREFIX + driveId);
                wrapper.getContentsUuid()
                        .ifPresent(uuid -> identities.add(CONTENTS_IDENTITY_PREFIX + uuid));
                return Set.copyOf(identities);
            } catch (RuntimeException | LinkageError failure) {
                return null;
            }
        }

        @Override
        public Nesting containsAny(Set<String> targetIdentities) {
            if (targetIdentities == null || targetIdentities.isEmpty()) {
                return Nesting.UNKNOWN;
            }
            Set<String> own = identities();
            if (own == null) {
                return Nesting.UNKNOWN;
            }
            if (intersects(own, targetIdentities)) {
                return Nesting.FOUND;
            }
            return scan(targetIdentities, new LinkedHashSet<>(own), new LinkedHashSet<>());
        }

        /**
         * 递归扫描。{@code path} 是当前递归路径，{@code clean} 是已经完整证明安全的兄弟子树。
         *
         * <p>任何无法证明安全的情况都返回 {@link Nesting#UNKNOWN}：深度超限、子背包 wrapper
         * 读不出来、内容读不到、递归路径上出现重复身份（循环）。只有完整扫描且未命中才返回
         * {@link Nesting#ABSENT}。
         */
        private Nesting scan(Set<String> targets, Set<String> path, Set<String> clean) {
            if (path.size() > MAX_NESTING) {
                return Nesting.UNKNOWN;
            }
            IItemHandler handler;
            try {
                handler = handler();
            } catch (RuntimeException | LinkageError failure) {
                return Nesting.UNKNOWN;
            }
            try {
                for (int i = 0; i < handler.getSlots(); i++) {
                    ItemStack item = handler.getStackInSlot(i);
                    if (item.isEmpty() || !BackpackDrives.isBackpackCandidate(item)) {
                        continue;
                    }
                    if (!BackpackDrives.isBackpackItem(item)) {
                        // 命名空间像背包但标准能力缺失/不兼容：无法证明安全，拒绝。
                        return Nesting.UNKNOWN;
                    }
                    String childDrive;
                    IBackpackWrapper childWrapper;
                    try {
                        childDrive = ensureDriveId(item);
                        childWrapper = wrapperOf(item);
                    } catch (RuntimeException | LinkageError failure) {
                        return Nesting.UNKNOWN;
                    }
                    if (childWrapper == null) {
                        return Nesting.UNKNOWN;
                    }
                    LiveInventory child = new LiveInventory(childDrive, item, childWrapper);
                    Set<String> childIdentities = child.identities();
                    if (childIdentities == null) {
                        return Nesting.UNKNOWN;
                    }
                    if (intersects(childIdentities, targets)) {
                        return Nesting.FOUND;
                    }
                    boolean onPath = false;
                    for (String identity : childIdentities) {
                        if (path.contains(identity)) {
                            onPath = true;
                            break;
                        }
                    }
                    if (onPath) {
                        // 循环不一定包含目标，但无法证明插入安全，拒绝。
                        return Nesting.UNKNOWN;
                    }
                    if (clean.containsAll(childIdentities)) {
                        continue;
                    }
                    if (path.size() >= MAX_NESTING) {
                        return Nesting.UNKNOWN;
                    }
                    Set<String> nextPath = new LinkedHashSet<>(path);
                    nextPath.addAll(childIdentities);
                    Nesting result = child.scan(targets, nextPath, clean);
                    if (result != Nesting.ABSENT) {
                        return result;
                    }
                    clean.addAll(childIdentities);
                }
            } catch (RuntimeException | LinkageError failure) {
                return Nesting.UNKNOWN;
            }
            return Nesting.ABSENT;
        }

        private static boolean intersects(Set<String> first, Set<String> second) {
            for (String value : first) {
                if (second.contains(value)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public String displayName() {
            return stack.getHoverName().getString();
        }

        @Override
        public boolean rename(String displayName) {
            if (displayName == null) {
                return false;
            }
            String clean = displayName.trim();
            if (clean.isEmpty()) {
                stack.remove(DataComponents.CUSTOM_NAME);
            } else {
                stack.set(DataComponents.CUSTOM_NAME, Component.literal(clean));
            }
            save();
            return true;
        }

        @Override
        public void save() {
            try {
                wrapper.getInventoryHandler().saveInventory();
                wrapper.markBackpackContentsChanged();
            } catch (RuntimeException | LinkageError ignored) {
                // 背包数据自身异常时不让整个资源管理器崩掉；下一次同步会重新读真实状态。
            }
        }

        @Override
        public String toString() {
            return "LiveBackpackInventory{" + driveId + "}";
        }
    }
}
