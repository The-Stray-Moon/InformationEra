package cc.sighs.informationera.disk;

import cc.sighs.informationera.share.ShareAccess;
import cc.sighs.informationera.share.ShareAcl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 把一个真实 {@link PlayerDisk} 投影成接收者可见的只读子树。
 *
 * <p>这是共享的**唯一**下发形态：服务端从不把整块盘发给接收者再让客户端隐藏。
 * 投影遵循以下约束：
 * <ul>
 *   <li>只包含有效权限不为 {@link ShareAccess#NONE} 的节点；</li>
 *   <li>根不可见时不泄露祖先名：可见的最上层节点直接挂到一块合成根下；</li>
 *   <li>不包含回收站、回收站条目或任何隐藏别名；</li>
 *   <li>库存只包含至少有一个可见文件引用的物品；隐藏物品种类不出现在投影里；</li>
 *   <li>同名节点在合成层重名时加编号，避免两个分支同名节点在界面上互相覆盖。</li>
 * </ul>
 *
 * <p>投影节点保留真实节点 id，服务端后续操作必须重新按真实树和 ACL 校验，不能
 * 把客户端提交的 id 直接当成已授权。
 */
public final class DiskProjection {

    /** 投影结果。 */
    public static final class Result {
        private final PlayerDisk disk;
        private final Set<String> visibleFolders;
        private final Set<String> visibleFiles;
        private final boolean rootVisible;

        private Result(PlayerDisk disk, Set<String> visibleFolders, Set<String> visibleFiles,
                       boolean rootVisible) {
            this.disk = disk;
            this.visibleFolders = Set.copyOf(visibleFolders);
            this.visibleFiles = Set.copyOf(visibleFiles);
            this.rootVisible = rootVisible;
        }

        public PlayerDisk disk() {
            return disk;
        }

        public boolean rootVisible() {
            return rootVisible;
        }

        public boolean folderVisible(String folderId) {
            return visibleFolders.contains(folderId);
        }

        public boolean nodeVisible(String nodeId) {
            return visibleFolders.contains(nodeId) || visibleFiles.contains(nodeId);
        }

        public Set<String> visibleFolders() {
            return visibleFolders;
        }
    }

    private DiskProjection() {
    }

    /**
     * @param source      真实磁盘
     * @param acl         共享 ACL
     * @param viewer      接收者（所有者不应调用投影）
     * @param teams       接收者当前队伍
     * @param displayName 合成根/共享盘显示名
     */
    public static Result build(PlayerDisk source, ShareAcl acl, UUID viewer, Set<String> teams,
                               String displayName) {
        if (source == null || acl == null) {
            return new Result(PlayerDisk.blank(displayName), Set.of(), Set.of(), false);
        }
        String name = displayName == null || displayName.isBlank()
                ? source.diskName() : displayName;
        PlayerDisk view = PlayerDisk.blank(name);
        Set<String> visibleFolders = new HashSet<>();
        Set<String> visibleFiles = new HashSet<>();
        Map<String, String> projectedParents = new HashMap<>();
        Map<String, List<String>> projectedNames = new LinkedHashMap<>();

        // 第一遍只求值，不建结构；避免隐藏祖先下的可见子目录被当成普通子节点。
        Map<String, ShareAccess> levels = new HashMap<>();
        for (DiskFolder folder : source.allFolders()) {
            if (DiskFolder.RECYCLE_ID.equals(folder.id()) || folder.isRecycleBin()
                    || source.isUnderRecycleBin(folder.id())) {
                continue;
            }
            levels.put(folder.id(), acl.evaluateFolder(folder.id(), source::parentOf,
                    viewer, teams));
        }
        boolean rootVisible = levels.getOrDefault(DiskFolder.ROOT_ID, ShareAccess.NONE).canRead();
        if (rootVisible) {
            visibleFolders.add(DiskFolder.ROOT_ID);
            projectedParents.put(DiskFolder.ROOT_ID, null);
            projectedNames.put(DiskFolder.ROOT_ID, new ArrayList<>());
            view.renameRootRaw(source.diskName());
        } else {
            view.renameRootRaw(name);
        }

        addChildren(source, view, DiskFolder.ROOT_ID,
                rootVisible ? DiskFolder.ROOT_ID : null, rootVisible, levels, visibleFolders,
                visibleFiles, projectedParents, projectedNames);

        view.setIdCounterRaw(source.idCounterRaw());
        return new Result(view, visibleFolders, visibleFiles, rootVisible);
    }

    /**
     * 按真实树的顺序递归建立投影。
     *
     * @param visibleAncestor 最近一个可见祖先；根不可见时为 null，可见的最上层节点挂到合成根
     */
    private static void addChildren(PlayerDisk source, PlayerDisk view, String folderId,
                                    String visibleAncestor, boolean includeFiles,
                                    Map<String, ShareAccess> levels,
                                    Set<String> visibleFolders, Set<String> visibleFiles,
                                    Map<String, String> projectedParents,
                                    Map<String, List<String>> projectedNames) {
        for (String childId : source.childrenOf(folderId)) {
            if (DiskFolder.RECYCLE_ID.equals(childId) || source.isUnderRecycleBin(childId)) {
                continue;
            }
            DiskFolder folder = source.folder(childId);
            if (folder != null) {
                if (DiskFolder.RECYCLE_ID.equals(folder.id()) || folder.isRecycleBin()) {
                    continue;
                }
                ShareAccess level = levels.getOrDefault(folder.id(), ShareAccess.NONE);
                if (!level.canRead()) {
                    // 隐藏这一层，但继续向下寻找被单独授权的子目录；不泄露隐藏层名称，
                    // 隐藏目录里的文件也不会因为祖先可见就被带出来。
                    addChildren(source, view, folder.id(), visibleAncestor, false, levels,
                            visibleFolders, visibleFiles, projectedParents, projectedNames);
                    continue;
                }
                String projectedParent = visibleAncestor == null
                        ? DiskFolder.ROOT_ID : visibleAncestor;
                String projectedName = uniqueName(projectedNames, projectedParent, folder.name());
                DiskFolder copy = new DiskFolder(folder.id(), projectedName, projectedParent,
                        folder.createdAt(), folder.updatedAt());
                view.putFolderRaw(copy);
                view.putChildRaw(projectedParent, folder.id());
                visibleFolders.add(folder.id());
                projectedParents.put(folder.id(), projectedParent);
                addChildren(source, view, folder.id(), folder.id(), true, levels, visibleFolders,
                        visibleFiles, projectedParents, projectedNames);
                continue;
            }
            DiskFile file = source.file(childId);
            if (file == null || visibleAncestor == null || !includeFiles) {
                // 文件没有自己的规则，父目录不可见时整条别名都不下发。
                continue;
            }
            String projectedName = uniqueName(projectedNames, visibleAncestor, file.name());
            DiskFile copy = new DiskFile(file.id(), file.key(), projectedName,
                    file.createdAt(), file.updatedAt());
            view.putFileRaw(copy);
            view.putChildRaw(visibleAncestor, file.id());
            visibleFiles.add(file.id());
            long quantity = source.quantityOf(file.key());
            if (quantity > 0L) {
                view.putInventoryRaw(file.key(), quantity);
            }
        }
    }

    private static String uniqueName(Map<String, List<String>> used, String parent, String name) {
        List<String> names = used.computeIfAbsent(parent, key -> new ArrayList<>());
        String base = name == null || name.isBlank() ? "Item" : name;
        String candidate = base;
        int suffix = 2;
        while (containsIgnoreCase(names, candidate)) {
            candidate = base + " (" + suffix++ + ")";
        }
        names.add(candidate);
        return candidate;
    }

    private static boolean containsIgnoreCase(List<String> names, String value) {
        for (String name : names) {
            if (name.equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }
}
