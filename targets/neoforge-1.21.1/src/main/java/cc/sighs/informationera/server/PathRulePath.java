package cc.sighs.informationera.server;

import cc.sighs.informationera.disk.DiskFolder;
import cc.sighs.informationera.disk.PlayerDisk;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * 规则目标文件夹的可恢复路径。
 *
 * <p>规则同时保存文件夹 id 和「从根到目标的显示名链」：id 让重命名/移动后的目标继续有效，
 * 名称链只在 id 失效（文件夹被删除）且自动建目录开启时用于逐层重建。路径只接受磁盘里
 * 合法的普通文件夹名，显式拒绝 {@code .}、{@code ..}、控制字符、路径分隔符、回收站同名项，
 * 并限制段数/长度，避免把规则数据变成任意路径写入。
 */
public final class PathRulePath {

    public static final int MAX_SEGMENTS = DiskFolder.MAX_DEPTH;
    public static final int MAX_SEGMENT_LENGTH = 80;
    public static final int MAX_ENCODED_LENGTH = 8192;
    private static final char SEPARATOR = '\n';

    private PathRulePath() {
    }

    /** 一个校验后的目标：文件夹 id 可以为空，此时只能靠名称链重建。 */
    public record Target(String folderId, List<String> path) { }

    /** 校验并规范化路径；任何一段非法就整条拒绝，不做“尽量修正”。 */
    public static List<String> sanitize(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        if (raw.size() > MAX_SEGMENTS) {
            return null;
        }
        List<String> out = new ArrayList<>(raw.size());
        for (String value : raw) {
            String segment = sanitizeSegment(value);
            if (segment == null) {
                return null;
            }
            out.add(segment);
        }
        return List.copyOf(out);
    }

    /** 单段文件夹名；空串表示没有段，但路径中间不允许空段。 */
    public static String sanitizeSegment(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty() || value.length() > MAX_SEGMENT_LENGTH) {
            return null;
        }
        if (value.equals(".") || value.equals("..")) {
            return null;
        }
        if (isRecycleName(value)) {
            return null;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < ' ' || c == '/' || c == '\\' || c == ':' || c == '*' || c == '?'
                    || c == '"' || c == '<' || c == '>' || c == '|') {
                return null;
            }
        }
        return value;
    }

    /** 回收站本身不是合法目标，同名目录也不作为自动创建目标，避免把物品放进回收站。 */
    private static boolean isRecycleName(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.equals("recycle bin") || lower.equals("recyclebin");
    }

    /**
     * 从磁盘读取某个文件夹的显示名链（不含根）。文件夹不存在、位于回收站树里或链断掉返回 null。
     */
    public static List<String> pathOf(PlayerDisk disk, String folderId) {
        if (disk == null || folderId == null || folderId.isBlank()) {
            return null;
        }
        if (DiskFolder.ROOT_ID.equals(folderId)) {
            return List.of();
        }
        if (!disk.isFolder(folderId) || disk.isUnderRecycleBin(folderId)) {
            return null;
        }
        List<String> names = new ArrayList<>();
        String cursor = folderId;
        for (int depth = 0; depth <= DiskFolder.MAX_DEPTH + 1; depth++) {
            if (DiskFolder.RECYCLE_ID.equals(cursor) || disk.isUnderRecycleBin(cursor)) {
                return null;
            }
            DiskFolder folder = disk.folder(cursor);
            if (folder == null) {
                return null;
            }
            if (DiskFolder.ROOT_ID.equals(folder.id())) {
                return List.copyOf(names);
            }
            names.add(0, folder.name());
            if (names.size() > MAX_SEGMENTS) {
                return null;
            }
            cursor = folder.parentId();
            if (cursor == null) {
                return null;
            }
        }
        return null;
    }

    public static String encode(List<String> path) {
        List<String> safe = sanitize(path);
        if (safe == null) {
            safe = List.of();
        }
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(String.join(String.valueOf(SEPARATOR), safe).getBytes(StandardCharsets.UTF_8));
    }

    /** 解码网络/存档里的路径；非法编码返回空列表（由调用方决定是否拒绝规则）。 */
    public static List<String> decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return List.of();
        }
        if (encoded.length() > MAX_ENCODED_LENGTH) {
            return null;
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
            if (raw.isEmpty()) {
                return List.of();
            }
            List<String> parts = new ArrayList<>();
            for (String part : raw.split(String.valueOf(SEPARATOR), -1)) {
                parts.add(part);
            }
            return sanitize(parts);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    public static String joinForDisplay(List<String> path) {
        return path == null ? "" : String.join(" / ", path);
    }

    /** 可移植的规范路径：根为 {@code /}，其余为 {@code /名称/名称}。 */
    public static String canonical(List<String> path) {
        List<String> safe = sanitize(path);
        if (safe == null || safe.isEmpty()) {
            return "/";
        }
        return "/" + String.join("/", safe);
    }

    /**
     * 解析可移植路径；必须是规范形式或带前导斜杠的相对名称链。
     * 空串/根返回空列表，非法分段、尾随斜杠、重复斜杠或超深返回 null。
     */
    public static List<String> parseCanonical(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty() || "/".equals(value)) {
            return List.of();
        }
        if (value.startsWith("/")) {
            value = value.substring(1);
        }
        if (value.isEmpty() || value.endsWith("/") || value.contains("//")) {
            return null;
        }
        String[] parts = value.split("/", -1);
        if (parts.length > MAX_SEGMENTS) {
            return null;
        }
        List<String> out = new ArrayList<>(parts.length);
        for (String part : parts) {
            String segment = sanitizeSegment(part);
            if (segment == null) {
                return null;
            }
            out.add(segment);
        }
        return List.copyOf(out);
    }
}
