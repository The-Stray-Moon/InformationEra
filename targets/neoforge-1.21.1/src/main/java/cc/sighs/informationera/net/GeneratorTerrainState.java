package cc.sighs.informationera.net;

import cc.sighs.informationera.server.disk.GeneratorChunkPlan;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.zip.InflaterInputStream;

/**
 * 管理面板地形底图的跨端数据。
 *
 * <p>服务端只下发已加载区块的稀疏地表样本；未加载区块的索引为 0，由客户端显示暗色
 * 网纹。样本矩阵按行存储，索引为 {@code category * 4 + shade}，0 专用于“没有地形”。
 * 调色板由服务端用 Minecraft {@code MapColor} 生成，客户端不保存任何方块或地图数据。
 * 传输使用 Deflate + Base64，避免提高采样密度后状态包过大。
 */
public record GeneratorTerrainState(int samplesPerChunk, int originChunkX, int originChunkZ,
                                    int[] palette, byte[] samples) {

    public static final int MAX_SAMPLES_PER_CHUNK = 32;
    private static final int PALETTE_ENTRY_CHARS = 6;

    public GeneratorTerrainState {
        palette = palette == null ? new int[0] : palette.clone();
        samples = samples == null ? new byte[0] : samples.clone();
    }

    public int width() {
        return samplesPerChunk * GeneratorChunkPlan.MAP_SIZE_CHUNKS;
    }

    /** 区块范围内是否存在任何非 0 样本。 */
    public boolean hasChunk(int chunkX, int chunkZ) {
        int gx = chunkX - originChunkX;
        int gz = chunkZ - originChunkZ;
        if (samplesPerChunk < 1 || gx < 0 || gz < 0
                || gx >= GeneratorChunkPlan.MAP_SIZE_CHUNKS
                || gz >= GeneratorChunkPlan.MAP_SIZE_CHUNKS) {
            return false;
        }
        int width = width();
        int startX = gx * samplesPerChunk;
        int startZ = gz * samplesPerChunk;
        for (int z = 0; z < samplesPerChunk; z++) {
            int row = (startZ + z) * width + startX;
            for (int x = 0; x < samplesPerChunk; x++) {
                if (samples[row + x] != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    /** @return 调色板索引；0 表示未加载/未知，越界返回 0。 */
    public int indexAt(int localX, int localZ) {
        int width = width();
        if (localX < 0 || localZ < 0 || localX >= width || localZ >= width) {
            return 0;
        }
        return samples[localZ * width + localX] & 0xFF;
    }

    /** @return {@code 0xRRGGBB}，或 -1 表示该区块/样本没有地形数据。 */
    public int colorAt(int chunkX, int chunkZ, int sampleX, int sampleZ) {
        if (sampleX < 0 || sampleZ < 0 || sampleX >= samplesPerChunk
                || sampleZ >= samplesPerChunk) {
            return -1;
        }
        int localX = (chunkX - originChunkX) * samplesPerChunk + sampleX;
        int localZ = (chunkZ - originChunkZ) * samplesPerChunk + sampleZ;
        int index = indexAt(localX, localZ);
        return index <= 0 || index >= palette.length ? -1 : palette[index];
    }

    /**
     * @return 解析失败时返回 {@code null}；缺省地形不是错误，调用方保留已有底图。
     */
    public static GeneratorTerrainState parse(String sampleCountLine, String originXLine,
                                              String originZLine, String paletteLine,
                                              String compressedLine) {
        if (sampleCountLine == null || originXLine == null || originZLine == null
                || paletteLine == null || compressedLine == null || compressedLine.isBlank()) {
            return null;
        }
        int samplesPerChunk;
        int originChunkX;
        int originChunkZ;
        try {
            samplesPerChunk = Integer.parseInt(sampleCountLine.trim());
            originChunkX = Integer.parseInt(originXLine.trim());
            originChunkZ = Integer.parseInt(originZLine.trim());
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
        int width = samplesPerChunk * GeneratorChunkPlan.MAP_SIZE_CHUNKS;
        int expected = width * width;
        byte[] samples = inflate(compressedLine, expected);
        if (samples == null) {
            return null;
        }
        for (byte sample : samples) {
            if ((sample & 0xFF) >= palette.length) {
                return null;
            }
        }
        return new GeneratorTerrainState(samplesPerChunk, originChunkX, originChunkZ,
                palette, samples);
    }

    private static byte[] inflate(String encoded, int expected) {
        try {
            byte[] compressed = Base64.getDecoder().decode(encoded.trim());
            try (InflaterInputStream input = new InflaterInputStream(
                    new ByteArrayInputStream(compressed))) {
                ByteArrayOutputStream output = new ByteArrayOutputStream(expected);
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) > 0) {
                    if (output.size() + read > expected) {
                        return null;
                    }
                    output.write(buffer, 0, read);
                }
                byte[] result = output.toByteArray();
                return result.length == expected ? result : null;
            }
        } catch (RuntimeException | IOException invalid) {
            return null;
        }
    }
}
