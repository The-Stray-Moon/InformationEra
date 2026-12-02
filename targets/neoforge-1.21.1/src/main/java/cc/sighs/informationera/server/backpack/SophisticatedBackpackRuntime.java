package cc.sighs.informationera.server.backpack;

import cc.sighs.informationera.disk.DriveKey;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.BackpackWrapper;
import net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.IBackpackWrapper;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.LinkedHashSet;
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

    /** 目标背包自己的真实库存是否包含任一身份。 */
    static BackpackInventory.Nesting containsAny(ItemStack target, Set<String> targetIdentities) {
        if (!BackpackDrives.isBackpackItem(target)) {
            return BackpackInventory.Nesting.UNKNOWN;
        }
        try {
            IBackpackWrapper wrapper = wrapperOf(target);
            if (wrapper == null) {
                return BackpackInventory.Nesting.UNKNOWN;
            }
            String own = ensureDriveId(target);
            return new LiveInventory(own, target, wrapper).containsAny(targetIdentities);
        } catch (RuntimeException | LinkageError failure) {
            return BackpackInventory.Nesting.UNKNOWN;
        }
    }

    /** 背包的完整真实库存 handler；不是标准能力暴露的过滤视图。 */
    static IItemHandler itemHandlerForStack(ItemStack stack) {
        if (!BackpackDrives.isBackpackItem(stack)) {
            return null;
        }
        IBackpackWrapper wrapper = wrapperOf(stack);
        return wrapper == null ? null : wrapper.getInventoryHandler();
    }

    /** 修改背包物品的自定义名并保存。 */
    static boolean renameStack(ItemStack stack, String name) {
        if (name == null || !BackpackDrives.isBackpackItem(stack)) {
            return false;
        }
        String clean = name.trim();
        if (clean.isEmpty()) {
            stack.remove(DataComponents.CUSTOM_NAME);
        } else {
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(clean));
        }
        saveStack(stack);
        return true;
    }

    /** 把背包 handler 的变更写回物品数据。 */
    static void saveStack(ItemStack stack) {
        IBackpackWrapper wrapper = wrapperOf(stack);
        if (wrapper == null) {
            return;
        }
        try {
            wrapper.getInventoryHandler().saveInventory();
            wrapper.markBackpackContentsChanged();
        } catch (RuntimeException | LinkageError ignored) {
            // 背包自身数据异常时不让调用方以为操作失败；下一次扫描会重新读真实状态。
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

    // ---------------------------------------------------------------- 官方 API 访问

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
     * 绑定到某只背包物品栈的嵌套安全视图。
     *
     * <p>真实库存读写由通用磁盘后端直接调用完整 ItemHandler；本类只负责身份集合与递归嵌套检查，
     * 不复制物品数量，也不保存第二份库存。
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
        public String toString() {
            return "LiveBackpackInventory{" + driveId + "}";
        }
    }
}
