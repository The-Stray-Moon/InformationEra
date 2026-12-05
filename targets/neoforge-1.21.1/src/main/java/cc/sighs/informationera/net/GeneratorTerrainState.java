package cc.sighs.informationera.net;

import cc.sighs.informationera.server.disk.GeneratorChunkPlan;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 管理面板地形底图的跨端数据。
 *
 * <p>服务端只下发已加载区块的稀疏样本；未出现在 {@link #samples()} 中的区块由客户端
 * 显示为未加载网纹。每个样本是 6 位索引：低 2 位明暗、高 4 位材质分类。调色板由服务端
 * 用 Minecraft {@code MapColor} 生成，客户端不保存任何方块或地图数据。
 */
public record GeneratorTerrainState(int samplesPerChunk, int[] palette,
                                    Map<Long, String> samples) {

    public static final int MAX_SAMPLES_PER_CHUNK = 16;
    private static final String ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    private static final int PALETTE_ENTRY_CHARS = 6;

    public GeneratorTerrainState {
        palette = palette == null ? new int[0] : palette.clone();
        samples = samples == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(samples));
    }

    public boolean hasChunk(int chunkX, int chunkZ) {
        return samples.containsKey(GeneratorChunkPlan.chunkKey(chunkX, chunkZ));
    }

    /** @return {@code 0xRRGGBB}，或 -1 表示该区块/样本没有地形数据。 */
    public int colorAt(int chunkX, int chunkZ, int sampleX, int sampleZ) {
        if (sampleX < 0 || sampleZ < 0 || sampleX >= samplesPerChunk
                || sampleZ >= samplesPerChunk) {
            return -1;
        }
        String row = samples.get(GeneratorChunkPlan.chunkKey(chunkX, chunkZ));
        if (row == null || row.length() != samplesPerChunk * samplesPerChunk) {
            return -1;
        }
        int index = ALPHABET.indexOf(row.charAt(sampleZ * samplesPerChunk + sampleX));
        return index < 0 || index >= palette.length ? -1 : palette[index];
    }

    /**
     * @return 解析失败时返回 {@code null}；缺省地形不是错误，调用方保留已有底图。
     */
    public static GeneratorTerrainState parse(String sampleCountLine, String paletteLine,
                                              Iterable<String> rows) {
        if (sampleCountLine == null || paletteLine == null) {
            return null;
        }
        int samplesPerChunk;
        try {
            samplesPerChunk = Integer.parseInt(sampleCountLine.trim());
        } catch (NumberFormatException invalid) {
            return null;
        }
        if (samplesPerChunk < 1 || samplesPerChunk > MAX_SAMPLES_PER_CHUNK) {
            return null;
        }
        if (paletteLine.length() < PALETTE_ENTRY_CHARS
                || paletteLine.length() % PALETTE_ENTRY_CHARS != 0) {
            return null;
        }
        int[] palette = new int[paletteLine.length() / PALETTE_ENTRY_CHARS];
        for (int i = 0; i < palette.length; i++) {
            try {
                palette[i] = Integer.parseInt(paletteLine.substring(
                        i * PALETTE_ENTRY_CHARS, (i + 1) * PALETTE_ENTRY_CHARS), 16);
            } catch (NumberFormatException invalid) {
                return null;
            }
        }
        int expectedSamples = samplesPerChunk * samplesPerChunk;
        Map<Long, String> samples = new LinkedHashMap<>();
        if (rows != null) {
            for (String row : rows) {
                if (row == null) {
                    continue;
                }
                int first = row.indexOf(',');
                int second = first < 0 ? -1 : row.indexOf(',', first + 1);
                if (first <= 0 || second <= first + 1 || second >= row.length() - 1) {
                    return null;
                }
                int chunkX;
                int chunkZ;
                try {
                    chunkX = Integer.parseInt(row.substring(0, first));
                    chunkZ = Integer.parseInt(row.substring(first + 1, second));
                } catch (NumberFormatException invalid) {
                    return null;
                }
                String sampleRow = row.substring(second + 1);
                if (sampleRow.length() != expectedSamples) {
                    return null;
                }
                for (int i = 0; i < sampleRow.length(); i++) {
                    int index = ALPHABET.indexOf(sampleRow.charAt(i));
                    if (index < 0 || index >= palette.length) {
                        return null;
                    }
                }
                samples.put(GeneratorChunkPlan.chunkKey(chunkX, chunkZ), sampleRow);
            }
        }
        return new GeneratorTerrainState(samplesPerChunk, palette, samples);
    }
}
