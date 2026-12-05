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

/**
 * 管理面板地图的服务端只读地表采样。
 *
 * <p>地图视野固定为 {@link GeneratorChunkPlan#MAP_SIZE_CHUNKS}×{@link GeneratorChunkPlan#MAP_SIZE_CHUNKS}
 * 个区块，每区块取 {@link #SAMPLES_PER_CHUNK}×{@link #SAMPLES_PER_CHUNK} 个地表柱（约
 * 1.33 格一个样本），不做逐方块三维扫描。区块只通过 {@code getChunkNow} 读取；未加载区块不会
 * 被生成或加载，样本保持 0，由客户端显示暗色网纹。
 *
 * <p>每个样本是一个 8 位索引：高 4 位为材质分类，低 2 位为明暗。水域的明暗来自真实的
 * 海床深度（{@link Heightmap.Types#OCEAN_FLOOR}），陆地来自坡面高度差，因此水域和地形
 * 都会显示真实起伏，而不是单一色块。陆地/材质颜色来自 Minecraft 自己的 {@link MapColor}，
 * 水域使用由真实深度决定的蓝色阶；客户端不需要内置方块或地图数据。
 *
 * <p>整张样本矩阵由状态编码层做 Deflate + Base64 压缩，289 个区块的完整地图仍能放进
 * 一个普通状态包；面板保存额外区块时不会重新采样。
 */
public final class GeneratorTerrainMap {

    /** 每区块的地表采样数（每轴）；12 约 1.33 格一个样本。 */
    public static final int SAMPLES_PER_CHUNK = 12;
    private static final int CHUNK_WINDOW = GeneratorChunkPlan.MAP_SIZE_CHUNKS;
    private static final int SAMPLE_WINDOW = CHUNK_WINDOW * SAMPLES_PER_CHUNK;

    private static final MapColor.Brightness[] SHADES = {
            MapColor.Brightness.LOWEST,
            MapColor.Brightness.LOW,
            MapColor.Brightness.NORMAL,
            MapColor.Brightness.HIGH
    };

    /** 水深着色：浅水到深水，仍然只由真实海床深度决定。 */
    private static final int[] WATER_RAMP = {
            0x163E68,
            0x245F96,
            0x2F86BE,
            0x4FB6DD
    };

    private static final int[] PALETTE = buildPalette();

    private GeneratorTerrainMap() {
    }

    /**
     * 采样结果。{@code samples} 是按行存储的调色板索引；0 表示未加载/未知，其余为
     * {@code category * 4 + shade}。{@code originChunkX/Z} 是 17×17 窗口左上角区块。
     */
    public record Result(int samplesPerChunk, int originChunkX, int originChunkZ,
                         int[] palette, byte[] samples) {
        public Result {
            palette = palette == null ? new int[0] : palette.clone();
            samples = samples == null ? new byte[0] : samples.clone();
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
        int originX = baseChunkX - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        int originZ = baseChunkZ - GeneratorChunkPlan.MAP_RADIUS_CHUNKS;
        if (level == null) {
            return new Result(SAMPLES_PER_CHUNK, originX, originZ, PALETTE,
                    new byte[0]);
        }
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
                        int localX = localSample(sx);
                        int localZ = localSample(sz);
                        int height = chunk.getHeight(Heightmap.Types.WORLD_SURFACE,
                                localX, localZ);
                        int index = sampleIndex(gx, gz, sx, sz);
                        heights[index] = (short) clamp(height, minY, maxY);
                        sampled[index] = true;
                    }
                }
            }
        }

        byte[] samples = new byte[SAMPLE_WINDOW * SAMPLE_WINDOW];
        BlockPos.MutableBlockPos localPos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos worldPos = new BlockPos.MutableBlockPos();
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
                        int localX = localSample(sx);
                        int localZ = localSample(sz);
                        int index = sampleIndex(gx, gz, sx, sz);
                        int height = heights[index];
                        localPos.set(localX, height, localZ);
                        worldPos.set(chunkX * 16 + localX, height, chunkZ * 16 + localZ);
                        BlockState state = chunk.getBlockState(localPos);
                        Category category = classify(level, worldPos, state);
                        int shade = category == Category.WATER
                                ? waterShade(chunk, localX, localZ, height)
                                : shade(category, heights, sampled, index, gx, gz, sx, sz);
                        samples[index] = (byte) (category.ordinal() * SHADES.length + shade);
                    }
                }
            }
        }
        return new Result(SAMPLES_PER_CHUNK, originX, originZ, PALETTE, samples);
    }

    private static int sampleIndex(int gx, int gz, int sx, int sz) {
        return (gz * SAMPLES_PER_CHUNK + sz) * SAMPLE_WINDOW
                + gx * SAMPLES_PER_CHUNK + sx;
    }

    private static int localSample(int sample) {
        return Math.min(15, sample * 16 / SAMPLES_PER_CHUNK);
    }

    /** 用真实海床深度区分浅滩、近海和深海；不改变水的材质分类。 */
    private static int waterShade(LevelChunk chunk, int localX, int localZ, int surface) {
        int floor = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, localX, localZ);
        int depth = Math.max(0, surface - floor);
        if (depth <= 1) {
            return 3;
        }
        if (depth <= 4) {
            return 2;
        }
        return depth <= 10 ? 1 : 0;
    }

    private static int shade(Category category, short[] heights, boolean[] sampled,
                             int index, int gx, int gz, int sx, int sz) {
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
                        ? 0x1B2024
                        : category == Category.WATER
                        ? WATER_RAMP[shade]
                        : rgb(categoryMapColor(category), SHADES[shade]);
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
