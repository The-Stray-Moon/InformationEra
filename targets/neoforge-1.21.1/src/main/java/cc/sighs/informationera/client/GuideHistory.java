package cc.sighs.informationera.client;

import java.util.ArrayList;
import java.util.List;

/**
 * 使用手册的页 + 小节历史。只保存页索引和稳定小节 ID，不依赖 AUI 元素或当前布局。
 *
 * <p>打开同一页同一小节不会新增记录；后退/前进恢复对应小节；清除后重新打开时由控制器
 * 先写入首页，再写入目标页，因此从目标页后退会自然回到首页。
 */
final class GuideHistory {

    record Entry(int pageIndex, String sectionId) {
        Entry {
            sectionId = sectionId == null ? "" : sectionId;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private int cursor = -1;

    void clear() {
        entries.clear();
        cursor = -1;
    }

    Entry current() {
        return cursor >= 0 && cursor < entries.size() ? entries.get(cursor) : null;
    }

    /** 记录一次真实导航；与当前记录相同则不动历史。 */
    boolean visit(int pageIndex, String sectionId) {
        Entry entry = new Entry(pageIndex, sectionId);
        if (entry.equals(current())) {
            return false;
        }
        while (entries.size() > cursor + 1) {
            entries.remove(entries.size() - 1);
        }
        entries.add(entry);
        cursor = entries.size() - 1;
        return true;
    }

    Entry back() {
        if (cursor <= 0) {
            return null;
        }
        cursor--;
        return current();
    }

    Entry forward() {
        if (cursor < 0 || cursor >= entries.size() - 1) {
            return null;
        }
        cursor++;
        return current();
    }

    boolean canGoBack() {
        return cursor > 0;
    }

    boolean canGoForward() {
        return cursor >= 0 && cursor < entries.size() - 1;
    }

    int size() {
        return entries.size();
    }
}
