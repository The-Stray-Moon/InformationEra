package cc.sighs.informationera.client;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * 当前渲染条目列表的 id -> 下标/条目索引。
 *
 * <p>渲染表格行、网格图标与物品图标绑定时都要按节点 id 反查条目。列表可达数百项，
 * 每行都线性扫描会退化成 O(N²)；这里在 {@link #rebuild(List)} 时一次建好索引，
 * 查不到时返回 -1/null。下标索引按对象身份记录，与原来的 {@code List.indexOf} 完全一致；
 * id 索引保留第一个同 id 条目。
 */
final class RenderedEntryIndex {

    private final Map<VirtualFileSystem.Entry, Integer> indexByEntry = new IdentityHashMap<>();
    private final Map<String, VirtualFileSystem.Entry> entryById = new HashMap<>();

    void rebuild(List<VirtualFileSystem.Entry> entries) {
        indexByEntry.clear();
        entryById.clear();
        if (entries == null) {
            return;
        }
        for (int i = 0; i < entries.size(); i++) {
            VirtualFileSystem.Entry entry = entries.get(i);
            if (entry == null) {
                continue;
            }
            indexByEntry.put(entry, i);
            if (entry.id != null) {
                entryById.putIfAbsent(entry.id, entry);
            }
        }
    }

    void clear() {
        indexByEntry.clear();
        entryById.clear();
    }

    int indexOf(VirtualFileSystem.Entry entry) {
        Integer index = indexByEntry.get(entry);
        return index == null ? -1 : index;
    }

    VirtualFileSystem.Entry entryById(String id) {
        return id == null ? null : entryById.get(id);
    }
}
