package cc.sighs.informationera.share;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 一个文件夹内的一条共享规则：同一条规则里的多个主体是 OR 关系。
 *
 * <p>空主体列表按需求表示「所有玩家」；显式 {@link ShareSubject#ALL} 也等价。
 * 同一文件夹内规则按列表顺序从上到下生效，最后命中的规则覆盖前面的规则（包括 NONE）。
 */
public final class ShareRule {

    public static final int MAX_SUBJECTS = 64;

    private final List<ShareSubject> subjects;
    private final ShareAccess access;

    public ShareRule(List<ShareSubject> subjects, ShareAccess access) {
        List<ShareSubject> clean = new ArrayList<>();
        if (subjects != null) {
            Set<ShareSubject> seen = new LinkedHashSet<>();
            for (ShareSubject subject : subjects) {
                if (subject != null && seen.add(subject) && clean.size() < MAX_SUBJECTS) {
                    clean.add(subject);
                }
            }
        }
        this.subjects = List.copyOf(clean);
        this.access = access == null ? ShareAccess.NONE : access;
    }

    public static ShareRule all(ShareAccess access) {
        return new ShareRule(List.of(), access);
    }

    public List<ShareSubject> subjects() {
        return subjects;
    }

    /** 空主体表示所有玩家。 */
    public boolean appliesToAll() {
        return subjects.isEmpty() || subjects.stream().anyMatch(ShareSubject::isAll);
    }

    public ShareAccess access() {
        return access;
    }

    public boolean matches(UUID viewer, Set<String> teams) {
        if (appliesToAll()) {
            return true;
        }
        for (ShareSubject subject : subjects) {
            if (subject.matches(viewer, teams)) {
                return true;
            }
        }
        return false;
    }

    /** 线上格式：{@code level<TAB>subject,subject...}；空主体编码为空字段。 */
    public String encodeBody() {
        StringBuilder sb = new StringBuilder(access.wire());
        sb.append('\t');
        for (int i = 0; i < subjects.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(subjects.get(i).wire());
        }
        return sb.toString();
    }
}
