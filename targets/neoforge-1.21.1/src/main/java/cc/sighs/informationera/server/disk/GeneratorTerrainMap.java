package cc.sighs.informationera.server.disk;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 管理面板地图的服务端只读地表采样。
 *
 * <p>地图视野固定为 {@link GeneratorChunkPlan#MAP_SIZE_CHUNKS}×{@link GeneratorChunkPlan#MAP_SIZE_CHUNKS}
 * 个区块，每区块稀疏抽取 {@link #SAMPLES_PER_CHUNK}×{@link #SAMPLES_PER_CHUNK} 个地表柱，
 * 不做逐方块全量扫描。区块只通过 {@code getChunkNow} 读取；未加载区块不会被生成或加载，
 * 也不会返回任何地形数据，由客户端显示暗色网纹。
 *
 * <p>每个样本是一个 6 位索引：低 2 位为坡面明暗，高 4 位为材质分类。分类颜色来自
 * Minecraft 自己的 {@link MapColor}，因此客户端不需要内置方块/地图数据。样本按区块
 * 打包成 64 个 URL-safe Base64 字符，状态包体积很小。
 */
public final class GeneratorTerrainMap {

    /** 每区块的地表采样数（每轴）；2 格一个样本。 */
    public static final int SAMPLES_PER_CHUNK = 8;
    private static final int SAMPLE_STRIDE = 16 / SAMPLES_PER_CHUNK;
    private static final int CHUNK_WINDOW = GeneratorChunkPlan.MAP_SIZE_CHUNKS;
    private static final int SAMPLE_WINDOW = CHUNK_WINDOW * SAMPLES_PER_CHUNK;

    private static final char[] ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();
    private static final MapColor.Brightness[] SHADES = {
            MapColor.Brightness.LOWEST,
            MapColor.Brightness.LOW,
            MapColor.Brightness.NORMAL,
            MapColor.Brightness.HIGH
    };

    private static final int[] PALETTE = buildPalette();

    private GeneratorTerrainMap() {
    }

    /**
     * 采样结果。只有实际已加载的区块出现在 {@code chunks} 中；调色板是固定的
     * {@code category * 4 + shade} 索引表，颜色值形如 {@code 0xRRGGBB}。
     */
    public record Result(int samplesPerChunk, int[] palette, Map<Long, String> chunks) {
        public Result {
            palette = palette == null ? new int[0] : palette.clone();
            chunks = chunks == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(chunks));
        }
    }

    private enum Category {
        UNKNOWN,
        WATER,
        GRASS,
        FOLIAGE,
        SAND,
        DIRT,
        STONE,
        DEEPSLATE,
        WOOD,
        SNOW,
        ICE,
        PLANT,
        LAVA,
        METAL,
        BUILT,
        DARK
    }

    /** 只读采样；绝不触发区块加载或世界写入。 */
    public static Result sample(ServerLevel level, int baseChunkX, int baseChunkZ) {
        if (level == null) {
            return new Result(SAMPLES_PER_CHUNK, PALETTE, Map.of());
        }
        int originX = baseChunkX - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        int originZ = baseChunkZ - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        int minY = level.getMinBuildHeight();
        int maxY = level.getMaxBuildHeight() - 1;

        LevelChunk[] chunks = new LevelChunk[CHUNK_WINDOW * CHUNK_WINDOW];
        short[] heights = new short[SAMPLE_WINDOW * SAMPLE_WINDOW];
        boolean[] sampled = new boolean[SAMPLE_WINDOW * SAMPLE_WINDOW];

        for (int gz = 0; gz < CHUNK_WINDOW; gz++) {
            for (int gx = 0; gx < CHUNK_WINDOW; gx++) {
                LevelChunk chunk = level.getChunkSource()
                        .getChunkNow(originX + gx, originZ + gz);
                if (chunk == null) {
                    continue;
                }
                chunks[gz * CHUNK_WINDOW + gx] = chunk;
                for (int sz = 0; sz < SAMPLES_PER_CHUNK; sz++) {
                    for (int sx = 0; sx < SAMPLES_PER_CHUNK; sx++) {
                        int localX = sx * SAMPLE_STRIDE;
                        int localZ = sz * SAMPLE_STRIDE;
                        int height = chunk.getHeight(Heightmap.Types.WORLD_SURFACE,
                                localX, localZ);
                        int index = sampleIndex(gx, gz, sx, sz);
                        heights[index] = (short) clamp(height, minY, maxY);
                        sampled[index] = true;
                    }
                }
            }
        }

        Map<Long, String> rows = new LinkedHashMap<>();
        char[] row = new char[SAMPLES_PER_CHUNK * SAMPLES_PER_CHUNK];
        for (int gz = 0; gz < CHUNK_WINDOW; gz++) {
            for (int gx = 0; gx < CHUNK_WINDOW; gx++) {
                LevelChunk chunk = chunks[gz * CHUNK_WINDOW + gx];
                if (chunk == null) {
                    continue;
                }
                int chunkX = originX + gx;
                int chunkZ = originZ + gz;
                for (int sz = 0; sz < SAMPLES_PER_CHUNK; sz++) {
                    for (int sx = 0; sx < SAMPLES_PER_CHUNK; sx++) {
                        int localX = sx * SAMPLE_STRIDE;
                        int localZ = sz * SAMPLE_STRIDE;
                        int index = sampleIndex(gx, gz, sx, sz);
                        BlockState state = chunk.getBlockState(
                                new BlockPos(localX, heights[index], localZ));
                        BlockPos world = new BlockPos(
                                chunkX * 16 + localX, heights[index], chunkZ * 16 + localZ);
                        Category category = classify(level, world, state);
                        int shade = shade(category, heights, sampled, index, gx, gz, sx, sz);
                        row[sz * SAMPLES_PER_CHUNK + sx] =
                                ALPHABET[category.ordinal() * SHADES.length + shade];
                    }
                }
                rows.put(GeneratorChunkPlan.chunkKey(chunkX, chunkZ), new String(row));
            }
        }
        return new Result(SAMPLES_PER_CHUNK, PALETTE, rows);
    }

    private static int sampleIndex(int gx, int gz, int sx, int sz) {
        return (gz * SAMPLES_PER_CHUNK + sz) * SAMPLE_WINDOW
                + gx * SAMPLES_PER_CHUNK + sx;
    }

    private static int shade(Category category, short[] heights, boolean[] sampled,
                             int index, int gx, int gz, int sx, int sz) {
        if (category == Category.WATER) {
            // 水面用固定的细微波纹，不伪造地形；交替明暗让水域更容易辨认。
            return ((gx * SAMPLES_PER_CHUNK + sx) + (gz * SAMPLES_PER_CHUNK + sz)) % 5 == 0 ? 3 : 2;
        }
        int height = heights[index];
        int globalX = gx * SAMPLES_PER_CHUNK + sx;
        int globalZ = gz * SAMPLES_PER_CHUNK + sz;
        int west = globalX > 0 && sampled[index - 1] ? heights[index - 1] : height;
        int north = globalZ > 0 && sampled[index - SAMPLE_WINDOW]
                ? heights[index - SAMPLE_WINDOW] : height;
        int slope = (height - north) + (height - west);
        if (slope >= 2) {
            return 3;
        }
        if (slope >= 0) {
            return 2;
        }
        return slope == -1 ? 1 : 0;
    }

    private static Category classify(ServerLevel level, BlockPos pos, BlockState state) {
        if (state.isAir()) {
            return Category.DARK;
        }
        if (state.getFluidState().is(FluidTags.WATER)) {
            return Category.WATER;
        }
        if (state.getFluidState().is(FluidTags.LAVA)) {
            return Category.LAVA;
        }
        if (state.is(Blocks.ICE) || state.is(Blocks.PACKED_ICE)
                || state.is(Blocks.BLUE_ICE) || state.is(Blocks.FROSTED_ICE)) {
            return Category.ICE;
        }
        if (state.is(Blocks.SNOW) || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.POWDER_SNOW)) {
            return Category.SNOW;
        }
        if (state.is(BlockTags.LEAVES)) {
            return Category.FOLIAGE;
        }
        if (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.PODZOL)
                || state.is(Blocks.MYCELIUM)) {
            return Category.GRASS;
        }
        if (state.is(Blocks.SAND) || state.is(Blocks.RED_SAND)
                || state.is(Blocks.GRAVEL)) {
            return Category.SAND;
        }
        if (state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.FARMLAND)
                || state.is(Blocks.MUD) || state.is(Blocks.CLAY)) {
            return Category.DIRT;
        }
        if (state.is(Blocks.DEEPSLATE) || state.is(Blocks.TUFF)) {
            return Category.DEEPSLATE;
        }
        if (state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(Blocks.STONE_BRICKS)) {
            return Category.STONE;
        }
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.PLANKS)) {
            return Category.WOOD;
        }
        if (state.is(BlockTags.FLOWERS) || state.is(BlockTags.CROPS)
                || state.is(BlockTags.SAPLINGS)
                || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)) {
            return Category.PLANT;
        }
        if (state.is(Blocks.IRON_BLOCK) || state.is(Blocks.GOLD_BLOCK)
                || state.is(Blocks.COPPER_BLOCK) || state.is(Blocks.NETHERITE_BLOCK)) {
            return Category.METAL;
        }
        return fromMapColor(state.getMapColor(level, pos));
    }

    private static Category fromMapColor(MapColor color) {
        if (color == MapColor.WATER) {
            return Category.WATER;
        }
        if (color == MapColor.GRASS || color == MapColor.PODZOL) {
            return Category.GRASS;
        }
        if (color == MapColor.PLANT) {
            return Category.FOLIAGE;
        }
        if (color == MapColor.SAND || color == MapColor.QUARTZ || color == MapColor.CLAY) {
            return Category.SAND;
        }
        if (color == MapColor.DIRT) {
            return Category.DIRT;
        }
        if (color == MapColor.STONE || color == MapColor.COLOR_GRAY
                || color == MapColor.COLOR_LIGHT_GRAY) {
            return Category.STONE;
        }
        if (color == MapColor.DEEPSLATE) {
            return Category.DEEPSLATE;
        }
        if (color == MapColor.WOOD || color == MapColor.CRIMSON_STEM
                || color == MapColor.WARPED_STEM || color == MapColor.CRIMSON_HYPHAE
                || color == MapColor.WARPED_HYPHAE) {
            return Category.WOOD;
        }
        if (color == MapColor.SNOW) {
            return Category.SNOW;
        }
        if (color == MapColor.ICE) {
            return Category.ICE;
        }
        if (color == MapColor.FIRE) {
            return Category.LAVA;
        }
        if (color == MapColor.METAL || color == MapColor.GOLD
                || color == MapColor.DIAMOND || color == MapColor.LAPIS
                || color == MapColor.EMERALD || color == MapColor.RAW_IRON) {
            return Category.METAL;
        }
        if (color == MapColor.NONE || color == MapColor.COLOR_BLACK) {
            return Category.DARK;
        }
        return Category.BUILT;
    }

    private static int[] buildPalette() {
        Category[] categories = Category.values();
        int[] palette = new int[categories.length * SHADES.length];
        for (Category category : categories) {
            for (int shade = 0; shade < SHADES.length; shade++) {
                palette[category.ordinal() * SHADES.length + shade] = category == Category.UNKNOWN
                        ? 0x1B2024 : rgb(categoryMapColor(category), SHADES[shade]);
            }
        }
        return palette;
    }

    private static MapColor categoryMapColor(Category category) {
        return switch (category) {
            case UNKNOWN -> MapColor.NONE;
            case WATER -> MapColor.WATER;
            case GRASS -> MapColor.GRASS;
            case FOLIAGE -> MapColor.PLANT;
            case SAND -> MapColor.SAND;
            case DIRT -> MapColor.DIRT;
            case STONE -> MapColor.STONE;
            case DEEPSLATE -> MapColor.DEEPSLATE;
            case WOOD -> MapColor.WOOD;
            case SNOW -> MapColor.SNOW;
            case ICE -> MapColor.ICE;
            case PLANT -> MapColor.COLOR_LIGHT_GREEN;
            case LAVA -> MapColor.FIRE;
            case METAL -> MapColor.METAL;
            case BUILT -> MapColor.COLOR_LIGHT_GRAY;
            case DARK -> MapColor.COLOR_BLACK;
        };
    }

    /** {@link MapColor#calculateRGBColor} 返回 BGR 打包值，这里转换成 CSS 使用的 RGB。 */
    private static int rgb(MapColor color, MapColor.Brightness brightness) {
        int packed = color.calculateRGBColor(brightness);
        return ((packed & 0xFF) << 16) | (packed & 0xFF00) | ((packed >> 16) & 0xFF);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
