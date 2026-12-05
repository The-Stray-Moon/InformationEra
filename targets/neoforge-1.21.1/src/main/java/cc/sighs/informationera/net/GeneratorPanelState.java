package cc.sighs.informationera.net;

import cc.sighs.informationera.server.disk.GeneratorChunkPlan;
import cc.sighs.informationera.server.disk.GeneratorTerrainMap;
import cc.sighs.informationera.server.disk.StorageGeneratorPanel;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 发生器面板的跨端行式载荷。只包含服务端已经校验过的数据；客户端解析后仍以服务端
 * revision 为准，不做任何补全或猜测。
 */
public record GeneratorPanelState(UUID generatorId, String dimension,
                                  int blockX, int blockY, int blockZ,
                                  int anchorX, int anchorY, int anchorZ,
                                  UUID owner, String ownerName, String anchorKindKey,
                                  boolean valid, String reasonKey, int revision,
                                  boolean active, int forcedChunks, boolean editable,
                                  int baseChunkX, int baseChunkZ, Set<Long> selection,
                                  GeneratorTerrainState terrain) {

    public GeneratorPanelState {
        selection = selection == null ? Set.of() : Set.copyOf(selection);
        dimension = dimension == null ? "" : dimension;
        ownerName = ownerName == null ? "" : ownerName;
        anchorKindKey = anchorKindKey == null ? "" : anchorKindKey;
        reasonKey = reasonKey == null ? "" : reasonKey;
    }

    public static String encode(StorageGeneratorPanel.Status status) {
        if (status == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        out.append(status.generatorId()).append('\n');
        out.append(clean(status.dimension())).append('\n');
        out.append(status.pos().getX()).append('\n');
        out.append(status.pos().getY()).append('\n');
        out.append(status.pos().getZ()).append('\n');
        out.append(status.anchorPos().getX()).append('\n');
        out.append(status.anchorPos().getY()).append('\n');
        out.append(status.anchorPos().getZ()).append('\n');
        out.append(status.owner()).append('\n');
        out.append(clean(status.ownerName())).append('\n');
        out.append(clean(status.anchorKindKey())).append('\n');
        out.append(status.valid() ? '1' : '0').append('\n');
        out.append(clean(status.reasonKey())).append('\n');
        out.append(status.revision()).append('\n');
        out.append(status.active() ? '1' : '0').append('\n');
        out.append(status.forcedChunks()).append('\n');
        out.append(status.editable() ? '1' : '0').append('\n');
        int baseX = status.pos().getX() >> 4;
        int baseZ = status.pos().getZ() >> 4;
        out.append(baseX).append('\n');
        out.append(baseZ).append('\n');
        for (Long chunk : status.selection()) {
            out.append(GeneratorChunkPlan.chunkX(chunk)).append(',')
                    .append(GeneratorChunkPlan.chunkZ(chunk)).append('\n');
        }
        GeneratorTerrainMap.Result terrain = status.terrain();
        if (terrain != null) {
            out.append("@terrain\n");
            out.append(terrain.samplesPerChunk()).append('\n');
            for (int color : terrain.palette()) {
                appendHex6(out, color);
            }
            out.append('\n');
            for (Map.Entry<Long, String> row : terrain.chunks().entrySet()) {
                out.append(GeneratorChunkPlan.chunkX(row.getKey())).append(',')
                        .append(GeneratorChunkPlan.chunkZ(row.getKey())).append(',')
                        .append(row.getValue()).append('\n');
            }
        }
        return out.toString();
    }

    public static GeneratorPanelState parse(String payload) {
        if (payload == null || payload.isBlank()) {
            return null;
        }
        String[] lines = payload.split("\\n", -1);
        if (lines.length < 19) {
            return null;
        }
        try {
            UUID generatorId = UUID.fromString(lines[0]);
            String dimension = lines[1];
            int x = Integer.parseInt(lines[2]);
            int y = Integer.parseInt(lines[3]);
            int z = Integer.parseInt(lines[4]);
            int anchorX = Integer.parseInt(lines[5]);
            int anchorY = Integer.parseInt(lines[6]);
            int anchorZ = Integer.parseInt(lines[7]);
            UUID owner = UUID.fromString(lines[8]);
            String ownerName = lines[9];
            String anchorKind = lines[10];
            boolean valid = "1".equals(lines[11]);
            String reason = lines[12];
            int revision = Integer.parseInt(lines[13]);
            boolean active = "1".equals(lines[14]);
            int forced = Integer.parseInt(lines[15]);
            boolean editable = "1".equals(lines[16]);
            int baseX = Integer.parseInt(lines[17]);
            int baseZ = Integer.parseInt(lines[18]);
            LinkedHashSet<Long> selection = new LinkedHashSet<>();
            int lineIndex = 19;
            for (; lineIndex < lines.length; lineIndex++) {
                String line = lines[lineIndex];
                if ("@terrain".equals(line)) {
                    break;
                }
                int comma = line.indexOf(',');
                if (comma <= 0) {
                    continue;
                }
                int cx = Integer.parseInt(line.substring(0, comma));
                int cz = Integer.parseInt(line.substring(comma + 1));
                selection.add(GeneratorChunkPlan.chunkKey(cx, cz));
            }
            GeneratorTerrainState terrain = null;
            if (lineIndex < lines.length && lineIndex + 2 < lines.length) {
                List<String> rows = new ArrayList<>();
                for (int i = lineIndex + 3; i < lines.length; i++) {
                    if (!lines[i].isBlank()) {
                        rows.add(lines[i]);
                    }
                }
                terrain = GeneratorTerrainState.parse(lines[lineIndex + 1],
                        lines[lineIndex + 2], rows);
            }
            return new GeneratorPanelState(generatorId, dimension, x, y, z, anchorX, anchorY,
                    anchorZ, owner, ownerName, anchorKind, valid, reason, revision, active,
                    forced, editable, baseX, baseZ, selection, terrain);
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static String clean(String value) {
        return value == null ? "" : value.replace('\n', ' ').replace('\r', ' ');
    }

    private static void appendHex6(StringBuilder out, int rgb) {
        int value = rgb & 0xFFFFFF;
        if (value < 0x100000) {
            out.append('0');
        }
        if (value < 0x10000) {
            out.append('0');
        }
        if (value < 0x1000) {
            out.append('0');
        }
        if (value < 0x100) {
            out.append('0');
        }
        if (value < 0x10) {
            out.append('0');
        }
        out.append(Integer.toHexString(value));
    }
}
