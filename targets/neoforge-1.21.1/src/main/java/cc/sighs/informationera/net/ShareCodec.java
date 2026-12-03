package cc.sighs.informationera.net;

import cc.sighs.informationera.server.share.SharedDiskService;
import cc.sighs.informationera.server.share.SharedEntry;
import cc.sighs.informationera.share.ShareAccess;
import cc.sighs.informationera.share.ShareRule;
import cc.sighs.informationera.share.ShareSubject;

import java.util.ArrayList;
import java.util.List;

/**
 * 共享窗口的文本协议。
 *
 * <p>所有字段都做反斜杠转义；规则按行发送（等级、主体数、主体列表），主体只使用
 * UUID / 队伍名，不使用显示名。文本经 {@link DiskPayload#encodeOpaque} 压缩与限长，
 * 解码失败返回 null，客户端保留上一份有效状态。
 */
public final class ShareCodec {

    private static final String HEADER = "H\t1\n";
    private static final int MAX_RULES = 64;
    private static final int MAX_SUBJECTS = 64;
    private static final int MAX_ITEMS = 256;

    private ShareCodec() {
    }

    public record EntryView(String entryId, String driveId, String ownerName, String diskName,
                     boolean available, ShareAccess access, boolean owner) {
    }

    public static final class State {
        public String driveId = "";
        public String editDriveId = "";
        public String entryId = "";
        public String folderId = "";
        public List<String> folderPath = List.of();
        public String diskName = "";
        public String ownerName = "";
        public String ownerId = "";
        public int revision;
        public ShareAccess access = ShareAccess.NONE;
        public boolean owner;
        public boolean available;
        public boolean editable;
        public List<ShareRule> rules = List.of();
        public List<ShareRule> inherited = List.of();
        public List<EntryView> mine = List.of();
        public List<EntryView> shared = List.of();
        public List<SharedDiskService.SubjectOption> players = List.of();
        public List<SharedDiskService.SubjectOption> teams = List.of();
    }

    public static String encodeRules(List<ShareRule> rules) {
        if (rules == null || rules.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int count = Math.min(rules.size(), MAX_RULES);
        for (int i = 0; i < count; i++) {
            appendRule(sb, rules.get(i));
        }
        return DiskPayload.encodeOpaque(sb.toString());
    }

    private static void appendRule(StringBuilder sb, ShareRule rule) {
        if (rule == null) {
            return;
        }
        ShareAccess access = rule.access();
        List<ShareSubject> subjects = rule.subjects();
        sb.append(access.wire()).append('\t')
                .append(Math.min(subjects.size(), MAX_SUBJECTS));
        for (int i = 0; i < subjects.size() && i < MAX_SUBJECTS; i++) {
            sb.append('\t').append(escape(subjects.get(i).wire()));
        }
        sb.append('\n');
    }

    static List<ShareRule> decodeRules(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<ShareRule> rules = new ArrayList<>();
        for (String line : raw.split("\n")) {
            if (line.isBlank() || rules.size() >= MAX_RULES) {
                continue;
            }
            String[] parts = line.split("\t", -1);
            if (parts.length < 2) {
                continue;
            }
            ShareAccess access = ShareAccess.parse(unescape(parts[0]));
            int count;
            try {
                count = Integer.parseInt(parts[1]);
            } catch (NumberFormatException invalid) {
                continue;
            }
            List<ShareSubject> subjects = new ArrayList<>();
            for (int i = 0; i < count && i + 2 < parts.length
                    && subjects.size() < MAX_SUBJECTS; i++) {
                ShareSubject subject = ShareSubject.parse(unescape(parts[i + 2]));
                if (subject != null) {
                    subjects.add(subject);
                }
            }
            rules.add(new ShareRule(subjects, access));
        }
        return List.copyOf(rules);
    }

    static String encode(SharedDiskService.Target target, List<SharedEntry> mine,
                         List<SharedEntry> shared, SharedDiskService.SubjectCatalog catalog,
                         net.minecraft.server.level.ServerPlayer viewer) {
        StringBuilder sb = new StringBuilder(HEADER);
        if (target != null) {
            SharedEntry entry = target.entry();
            sb.append("T");
            field(sb, target.entry().entryId().toString());
            field(sb, target.driveId());
            field(sb, target.editDriveId());
            field(sb, target.folderId());
            field(sb, String.valueOf(target.folderPath().size()));
            for (String name : target.folderPath()) {
                field(sb, name);
            }
            field(sb, target.diskName());
            field(sb, target.ownerName());
            field(sb, target.ownerId() == null ? "" : target.ownerId().toString());
            field(sb, String.valueOf(target.revision()));
            field(sb, target.access().wire());
            field(sb, target.owner() ? "1" : "0");
            field(sb, target.available() ? "1" : "0");
            field(sb, target.editable() ? "1" : "0");
            sb.append('\n');
            for (ShareRule rule : target.rules()) {
                sb.append("R");
                field(sb, rule.access().wire());
                field(sb, String.valueOf(rule.subjects().size()));
                for (ShareSubject subject : rule.subjects()) {
                    field(sb, subject.wire());
                }
                sb.append('\n');
            }
            for (ShareRule rule : target.inheritedRules()) {
                sb.append("I");
                field(sb, rule.access().wire());
                field(sb, String.valueOf(rule.subjects().size()));
                for (ShareSubject subject : rule.subjects()) {
                    field(sb, subject.wire());
                }
                sb.append('\n');
            }
            if (entry == null) {
                // unreachable, keeps static analysis honest
                return sb.toString();
            }
        }
        for (SharedEntry entry : mine == null ? List.<SharedEntry>of() : mine) {
            appendEntry(sb, "M", entry, true, viewer);
        }
        for (SharedEntry entry : shared == null ? List.<SharedEntry>of() : shared) {
            appendEntry(sb, "E", entry, false, viewer);
        }
        if (catalog != null) {
            for (SharedDiskService.SubjectOption player : catalog.players()) {
                appendSubject(sb, player);
            }
            for (SharedDiskService.SubjectOption team : catalog.teams()) {
                appendSubject(sb, team);
            }
        }
        return sb.toString();
    }

    private static void appendEntry(StringBuilder sb, String tag, SharedEntry entry,
                                    boolean owner,
                                    net.minecraft.server.level.ServerPlayer viewer) {
        if (entry == null) {
            return;
        }
        ShareAccess access = owner ? ShareAccess.MANAGE
                : SharedDiskService.accessOf(entry, viewer);
        sb.append(tag);
        field(sb, entry.entryId().toString());
        field(sb, entry.driveId());
        field(sb, entry.ownerName());
        field(sb, entry.diskName());
        field(sb, SharedDiskService.isAvailable(entry) ? "1" : "0");
        field(sb, access.wire());
        field(sb, owner ? "1" : "0");
        sb.append('\n');
    }

    private static void appendSubject(StringBuilder sb, SharedDiskService.SubjectOption option) {
        if (option == null) {
            return;
        }
        sb.append("S");
        field(sb, option.kind());
        field(sb, option.value());
        field(sb, option.displayName());
        field(sb, option.online() ? "1" : "0");
        sb.append('\n');
    }

    /** 解码网络载荷；损坏/超限返回 null。 */
    public static State decodePayload(String payload) {
        String raw = DiskPayload.decodeOpaque(payload);
        return raw == null ? null : decode(raw);
    }

    public static State decode(String raw) {
        if (raw == null || raw.isEmpty() || !raw.startsWith(HEADER)) {
            return null;
        }
        State state = new State();
        List<ShareRule> rules = new ArrayList<>();
        List<ShareRule> inherited = new ArrayList<>();
        List<EntryView> mine = new ArrayList<>();
        List<EntryView> shared = new ArrayList<>();
        List<SharedDiskService.SubjectOption> players = new ArrayList<>();
        List<SharedDiskService.SubjectOption> teams = new ArrayList<>();
        int start = HEADER.length();
        int lines = 0;
        while (start < raw.length() && lines++ < MAX_ITEMS) {
            int end = raw.indexOf('\n', start);
            if (end < 0) {
                end = raw.length();
            }
            String line = raw.substring(start, end);
            start = end + 1;
            if (line.isEmpty()) {
                continue;
            }
            String[] parts = split(line);
            if (parts.length == 0) {
                continue;
            }
            switch (parts[0]) {
                case "T" -> decodeTarget(state, parts);
                case "R" -> {
                    ShareRule rule = decodeRule(parts);
                    if (rule != null && rules.size() < MAX_RULES) {
                        rules.add(rule);
                    }
                }
                case "I" -> {
                    ShareRule rule = decodeRule(parts);
                    if (rule != null && inherited.size() < MAX_RULES) {
                        inherited.add(rule);
                    }
                }
                case "M", "E" -> {
                    EntryView view = decodeEntry(parts);
                    if (view != null) {
                        (("M".equals(parts[0])) ? mine : shared).add(view);
                    }
                }
                case "S" -> {
                    SharedDiskService.SubjectOption option = decodeSubject(parts);
                    if (option != null) {
                        (SharedDiskService.SubjectOption.TEAM.equals(option.kind())
                                ? teams : players).add(option);
                    }
                }
                default -> {
                }
            }
        }
        state.rules = List.copyOf(rules);
        state.inherited = List.copyOf(inherited);
        state.mine = List.copyOf(mine);
        state.shared = List.copyOf(shared);
        state.players = List.copyOf(players);
        state.teams = List.copyOf(teams);
        return state;
    }

    private static void decodeTarget(State state, String[] parts) {
        int index = 1;
        if (parts.length < index + 12) {
            return;
        }
        state.entryId = unescape(parts[index++]);
        state.driveId = unescape(parts[index++]);
        state.editDriveId = unescape(parts[index++]);
        state.folderId = unescape(parts[index++]);
        int pathCount;
        try {
            pathCount = Integer.parseInt(unescape(parts[index++]));
        } catch (NumberFormatException invalid) {
            pathCount = 0;
        }
        List<String> path = new ArrayList<>();
        for (int i = 0; i < pathCount && index < parts.length && i < 32; i++) {
            path.add(unescape(parts[index++]));
        }
        state.folderPath = List.copyOf(path);
        if (index >= parts.length) {
            return;
        }
        state.diskName = unescape(parts[index++]);
        state.ownerName = unescape(parts[index++]);
        String ownerId = index < parts.length ? unescape(parts[index++]) : "";
        state.ownerId = ownerId;
        try {
            state.revision = index < parts.length ? Integer.parseInt(unescape(parts[index++])) : 0;
        } catch (NumberFormatException invalid) {
            state.revision = 0;
        }
        state.access = ShareAccess.parse(index < parts.length ? unescape(parts[index++]) : "none");
        state.owner = index < parts.length && "1".equals(unescape(parts[index++]));
        state.available = index < parts.length && "1".equals(unescape(parts[index++]));
        state.editable = index < parts.length && "1".equals(unescape(parts[index++]));
    }

    private static ShareRule decodeRule(String[] parts) {
        if (parts.length < 3) {
            return null;
        }
        ShareAccess access = ShareAccess.parse(unescape(parts[1]));
        int count;
        try {
            count = Integer.parseInt(unescape(parts[2]));
        } catch (NumberFormatException invalid) {
            return null;
        }
        List<ShareSubject> subjects = new ArrayList<>();
        for (int i = 0; i < count && i + 3 < parts.length && subjects.size() < MAX_SUBJECTS; i++) {
            ShareSubject subject = ShareSubject.parse(unescape(parts[i + 3]));
            if (subject != null) {
                subjects.add(subject);
            }
        }
        return new ShareRule(subjects, access);
    }

    private static EntryView decodeEntry(String[] parts) {
        if (parts.length < 8) {
            return null;
        }
        return new EntryView(unescape(parts[1]), unescape(parts[2]), unescape(parts[3]),
                unescape(parts[4]), "1".equals(unescape(parts[5])),
                ShareAccess.parse(unescape(parts[6])), "1".equals(unescape(parts[7])));
    }

    private static SharedDiskService.SubjectOption decodeSubject(String[] parts) {
        if (parts.length < 5) {
            return null;
        }
        return new SharedDiskService.SubjectOption(unescape(parts[1]), unescape(parts[2]),
                unescape(parts[3]), "1".equals(unescape(parts[4])));
    }

    private static void field(StringBuilder sb, String value) {
        sb.append('\t').append(escape(value));
    }

    private static String[] split(String line) {
        List<String> fields = new ArrayList<>(8);
        int start = 0;
        while (true) {
            int index = line.indexOf('\t', start);
            if (index < 0) {
                fields.add(unescape(line.substring(start)));
                break;
            }
            fields.add(unescape(line.substring(start, index)));
            start = index + 1;
        }
        return fields.toArray(new String[0]);
    }

    private static String escape(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\t' -> sb.append("\\t");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String unescape(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '\\' || i + 1 >= value.length()) {
                sb.append(c);
                continue;
            }
            char next = value.charAt(++i);
            switch (next) {
                case 't' -> sb.append('\t');
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case '\\' -> sb.append('\\');
                default -> sb.append(next);
            }
        }
        return sb.toString();
    }
}
