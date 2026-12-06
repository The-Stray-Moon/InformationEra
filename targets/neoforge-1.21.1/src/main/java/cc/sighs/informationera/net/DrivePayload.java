package cc.sighs.informationera.net;

import cc.sighs.informationera.disk.DiskCodec;
import cc.sighs.informationera.disk.ItemKey;
import cc.sighs.informationera.disk.PlayerDisk;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 多块非储存卡磁盘的复合载荷（精妙背包或第三方槽位型磁盘）。
 *
 * <p>每块盘一行：稳定身份、图标物品（含组件）、显示名、共享所有者身份/显示名/共享标记，
 * 以及磁盘布局（文件夹、文件引用、数量镜像）。布局文本先 base64 再随整个载荷压缩，因此行格式不会被内容里的制表符/换行破坏。
 * 解码端对行数、单行大小和解压上限都有硬限制；损坏的载荷返回 {@code null}，调用方保留上一份
 * 有效镜像而不是清空。
 */
final class DrivePayload {

    private static final String HEADER = "V\t3\n";
    private static final String HEADER_V2 = "V\t2\n";
    private static final String HEADER_V1 = "V\t1\n";
    private static final char SEP = '\t';
    private static final int MAX_LINE_CHARS = 2 * 1024 * 1024;
    private static final int MAX_DISK_BYTES = 2 * 1024 * 1024;

    private DrivePayload() {
    }

    record Drive(String driveId, ItemKey iconKey, String displayName, PlayerDisk disk,
                 String ownerId, String ownerName, boolean shared, String storageKey) {

        Drive {
            ownerId = ownerId == null ? "" : ownerId;
            ownerName = ownerName == null ? "" : ownerName;
            storageKey = storageKey == null ? "" : storageKey;
        }

        Drive(String driveId, ItemKey iconKey, String displayName, PlayerDisk disk) {
            this(driveId, iconKey, displayName, disk, "", "", false, "");
        }

        Drive(String driveId, ItemKey iconKey, String displayName, PlayerDisk disk,
              String ownerId, String ownerName, boolean shared) {
            this(driveId, iconKey, displayName, disk, ownerId, ownerName, shared, "");
        }
    }

    static String encode(List<Drive> drives) {
        if (drives == null || drives.isEmpty()) {
            return DiskPayload.encodeOpaque(HEADER);
        }
        StringBuilder sb = new StringBuilder(HEADER);
        for (Drive drive : drives) {
            if (drive == null || drive.disk() == null || drive.iconKey() == null
                    || drive.driveId() == null || drive.driveId().isEmpty()) {
                return null;
            }
            String packed = packDisk(DiskCodec.encode(drive.disk()));
            if (packed == null) {
                return null;
            }
            sb.append('B');
            appendField(sb, drive.driveId());
            appendField(sb, drive.iconKey().itemId());
            appendField(sb, drive.iconKey().nbt());
            appendField(sb, drive.displayName());
            appendField(sb, drive.ownerId());
            appendField(sb, drive.ownerName());
            appendField(sb, drive.shared() ? "1" : "0");
            appendField(sb, drive.storageKey());
            sb.append(SEP).append(packed).append('\n');
        }
        return DiskPayload.encodeOpaque(sb.toString());
    }

    static List<Drive> decode(String payload) {
        String raw = DiskPayload.decodeOpaque(payload);
        if (raw == null) {
            return null;
        }
        if (raw.isEmpty()) {
            return List.of();
        }
        boolean v3;
        boolean v2;
        int start;
        if (raw.startsWith(HEADER)) {
            v3 = true;
            v2 = true;
            start = HEADER.length();
        } else if (raw.startsWith(HEADER_V2)) {
            v3 = false;
            v2 = true;
            start = HEADER_V2.length();
        } else if (raw.startsWith(HEADER_V1)) {
            v3 = false;
            v2 = false;
            start = HEADER_V1.length();
        } else {
            return null;
        }
        List<Drive> drives = new ArrayList<>();
        while (start < raw.length()) {
            int end = raw.indexOf('\n', start);
            if (end < 0) {
                end = raw.length();
            }
            String line = raw.substring(start, end);
            start = end + 1;
            if (line.isEmpty()) {
                continue;
            }
            if (line.length() > MAX_LINE_CHARS) {
                return null;
            }
            String[] parts = split(line);
            if (!"B".equals(parts[0])) {
                return null;
            }
            String diskText;
            String ownerId;
            String ownerName;
            String storageKey;
            boolean shared;
            if (v3) {
                if (parts.length < 10) {
                    return null;
                }
                ownerId = parts[5];
                ownerName = parts[6];
                shared = "1".equals(parts[7]);
                storageKey = parts[8];
                diskText = unpackDisk(parts[9]);
            } else if (v2) {
                if (parts.length < 9) {
                    return null;
                }
                ownerId = parts[5];
                ownerName = parts[6];
                shared = "1".equals(parts[7]);
                storageKey = "";
                diskText = unpackDisk(parts[8]);
            } else {
                if (parts.length < 6) {
                    return null;
                }
                ownerId = "";
                ownerName = "";
                shared = false;
                storageKey = "";
                diskText = unpackDisk(parts[5]);
            }
            if (diskText == null) {
                return null;
            }
            PlayerDisk disk = DiskCodec.decode(diskText);
            if (disk == null) {
                return null;
            }
            ItemKey icon;
            try {
                icon = new ItemKey(parts[2], parts[3]);
            } catch (IllegalArgumentException invalid) {
                return null;
            }
            drives.add(new Drive(parts[1], icon, parts[4], disk, ownerId, ownerName, shared,
                    storageKey));
        }
        return drives;
    }

    private static void appendField(StringBuilder sb, String value) {
        sb.append(SEP).append(escape(value));
    }

    private static String[] split(String line) {
        List<String> fields = new ArrayList<>(8);
        int start = 0;
        while (true) {
            int index = line.indexOf(SEP, start);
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
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                default:
                    sb.append(c);
                    break;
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
                case 't':
                    sb.append('\t');
                    break;
                case 'n':
                    sb.append('\n');
                    break;
                case 'r':
                    sb.append('\r');
                    break;
                case '\\':
                    sb.append('\\');
                    break;
                default:
                    sb.append(next);
                    break;
            }
        }
        return sb.toString();
    }

    private static String packDisk(String text) {
        if (text == null) {
            return null;
        }
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > MAX_DISK_BYTES) {
            return null;
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
                gzip.write(utf8);
            }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
        } catch (IOException failure) {
            return null;
        }
    }

    private static String unpackDisk(String packed) {
        if (packed == null || packed.isEmpty()) {
            return null;
        }
        try {
            byte[] compressed = Base64.getUrlDecoder().decode(packed);
            if (compressed.length > MAX_DISK_BYTES) {
                return null;
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.min(8192, compressed.length));
            int total = 0;
            try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = gzip.read(buffer)) >= 0) {
                    total += read;
                    if (total > MAX_DISK_BYTES) {
                        return null;
                    }
                    bytes.write(buffer, 0, read);
                }
            }
            return bytes.toString(StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }
}
