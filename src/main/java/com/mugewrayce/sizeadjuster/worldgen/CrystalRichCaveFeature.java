package com.mugewrayce.sizeadjuster.worldgen;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.registry.BlockRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * 魔法水晶富集洞穴的区块特征（W25）。
 *
 * <p>只在 {@code mugewrayce-mod:crystal_rich_cave} biome 的区块执行（由 biome 的
 * {@code features} 引用，每个区块跑一次）：</p>
 *
 * <ul>
 *   <li><b>暴露簇</b>：80% 概率生成 1 簇、12~16 个水晶块；放置点是可替换矿石方块，
 *       且上方或四个水平邻居至少一个是空气；</li>
 *   <li><b>埋藏簇</b>：65% 概率生成 1 簇、8~12 个水晶块；不要求空气；</li>
 *   <li><b>感知水晶</b>：每个区块恰好 1 个（有地面点就放）；先找“空气 + 底面固体”的点，
 *       若四个水平邻居都不是空气，随机把一个水平固体邻居挖成空气再放；连地面点都没有
 *       （极端情况）才记日志跳过，不做大面积破坏。</li>
 * </ul>
 *
 * <p>两簇独立判定，可以同时出现也可以都没有；不替换空气 / 水 / 岩浆；只用 feature 的
 * {@link RandomSource}，不用全局随机。</p>
 */
public class CrystalRichCaveFeature extends Feature<NoneFeatureConfiguration> {

    /** 富集洞穴 biome 的注册键（探测器 / 特征 / mixin 共用）。 */
    public static final ResourceKey<Biome> CRYSTAL_RICH_CAVE = ResourceKey.create(
            net.minecraft.core.registries.Registries.BIOME,
            Identifier.fromNamespaceAndPath(SizeAdjusterMod.MOD_ID, "crystal_rich_cave"));

    private static final float EXPOSED_CHANCE = 0.80F;
    private static final float BURIED_CHANCE = 0.65F;
    private static final int EXPOSED_MIN = 12;
    private static final int EXPOSED_MAX = 16;
    private static final int BURIED_MIN = 8;
    private static final int BURIED_MAX = 12;
    /** 感知水晶的地面候选数上限。 */
    private static final int GROUND_SAMPLES = 48;

    public CrystalRichCaveFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        RandomSource random = context.random();
        BlockPos origin = context.origin();
        ChunkPos chunk = ChunkPos.containing(origin);
        boolean placed = false;
        if (random.nextFloat() < EXPOSED_CHANCE) {
            placed |= placeCluster(level, random, chunk, true, EXPOSED_MIN, EXPOSED_MAX);
        }
        if (random.nextFloat() < BURIED_CHANCE) {
            placed |= placeCluster(level, random, chunk, false, BURIED_MIN, BURIED_MAX);
        }
        placed |= placePerceptionCrystal(level, random, chunk);
        return placed;
    }

    /** 生成一簇水晶块；暴露簇要求上方或水平方向有空气。 */
    private boolean placeCluster(WorldGenLevel level, RandomSource random, ChunkPos chunk,
                                 boolean exposed, int min, int max) {
        int target = min + random.nextInt(max - min + 1);
        int placed = 0;
        int minY = level.getMinY() + 8;
        int maxY = level.getMaxY() - 8;
        int span = Math.max(1, maxY - minY);
        for (int attempt = 0; attempt < target * 6 && placed < target; attempt++) {
            BlockPos pos = chunkPos(random, chunk, minY, span);
            if (!isRichBiome(level, pos)) {
                continue;
            }
            if (!isOreReplaceable(level.getBlockState(pos))) {
                continue;
            }
            if (exposed && !hasAirNeighbor(level, pos)) {
                continue;
            }
            level.setBlock(pos, BlockRegistry.CRYSTAL_BLOCK.defaultBlockState(), 2);
            placed++;
        }
        return placed > 0;
    }

    /**
     * 感知水晶：每区块 1 个。
     *
     * <p>先收集“空气 + 底面固体”的地面点；没有一侧空气时随机破坏一个水平固体邻居；
     * 连地面点都没有才跳过。</p>
     */
    private boolean placePerceptionCrystal(WorldGenLevel level, RandomSource random, ChunkPos chunk) {
        int minY = level.getMinY() + 8;
        // 洞穴层通常不会高过这个范围；留 192 格避免扫到地表以上的大量空气。
        int maxY = Math.min(level.getMaxY() - 8, minY + 192);
        List<BlockPos> grounds = new ArrayList<>();
        // 系统扫描而不是随机抽样：优先保证“有洞穴地面就必放 1 个”。
        for (int x = chunk.getMinBlockX() + 1; x <= chunk.getMaxBlockX() - 1; x++) {
            for (int z = chunk.getMinBlockZ() + 1; z <= chunk.getMaxBlockZ() - 1; z++) {
                for (int y = minY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.getBlockState(pos).isAir()) {
                        continue;
                    }
                    if (!isGround(level.getBlockState(pos.below()))) {
                        continue;
                    }
                    if (!isRichBiome(level, pos)) {
                        continue;
                    }
                    grounds.add(pos);
                    if (grounds.size() >= GROUND_SAMPLES) {
                        break;
                    }
                }
                if (grounds.size() >= GROUND_SAMPLES) {
                    break;
                }
            }
            if (grounds.size() >= GROUND_SAMPLES) {
                break;
            }
        }
        if (grounds.isEmpty()) {
            SizeAdjusterMod.LOGGER.debug("富集洞穴区块 {} 没有可用的地面点，跳过感知水晶",
                    chunk.toString());
            return false;
        }
        BlockPos pos = null;
        for (BlockPos candidate : grounds) {
            if (hasHorizontalAir(level, candidate)) {
                pos = candidate;
                break;
            }
        }
        if (pos == null) {
            pos = grounds.get(random.nextInt(grounds.size()));
            openOneSide(level, random, pos);
        }
        if (!hasHorizontalAir(level, pos)) {
            SizeAdjusterMod.LOGGER.debug("富集洞穴区块 {} 的感知水晶候选点无法暴露侧面，跳过",
                    chunk.toString());
            return false;
        }
        level.setBlock(pos, BlockRegistry.PERCEPTION_CRYSTAL.defaultBlockState(), 2);
        return true;
    }

    /** 随机把一个水平固体邻居挖成空气（兜底，只在世界生成阶段使用）。 */
    private void openOneSide(WorldGenLevel level, RandomSource random, BlockPos pos) {
        Direction[] directions = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
        int start = random.nextInt(directions.length);
        for (int i = 0; i < directions.length; i++) {
            BlockPos side = pos.relative(directions[(start + i) % directions.length]);
            BlockState state = level.getBlockState(side);
            if (!state.isAir() && !state.is(Blocks.BEDROCK)) {
                level.setBlock(side, Blocks.AIR.defaultBlockState(), 2);
                return;
            }
        }
    }

    /** 区块内随机点；x/z 留 1 格边距，避免读邻居区块触发级联生成。 */
    private BlockPos chunkPos(RandomSource random, ChunkPos chunk, int minY, int span) {
        int x = chunk.getMinBlockX() + 1 + random.nextInt(14);
        int z = chunk.getMinBlockZ() + 1 + random.nextInt(14);
        int y = minY + random.nextInt(span);
        return new BlockPos(x, y, z);
    }

    /** 候选点必须真的在富集洞穴 biome 内，避免在区块边缘 / 地表误放。 */
    private static boolean isRichBiome(WorldGenLevel level, BlockPos pos) {
        return level.getBiome(pos).is(CRYSTAL_RICH_CAVE);
    }

    /** 可被矿团替换的方块（石 / 深板岩）。 */
    private static boolean isOreReplaceable(BlockState state) {
        return state.is(BlockTags.STONE_ORE_REPLACEABLES)
                || state.is(BlockTags.DEEPSLATE_ORE_REPLACEABLES);
    }

    /** 底面固体：非空气、非水、非岩浆。 */
    private static boolean isGround(BlockState state) {
        return !state.isAir() && !state.liquid();
    }

    /** 上方或四个水平邻居至少一个是空气（暴露簇）。 */
    private static boolean hasAirNeighbor(WorldGenLevel level, BlockPos pos) {
        if (level.getBlockState(pos.above()).isAir()) {
            return true;
        }
        return hasHorizontalAir(level, pos);
    }

    /** 四个水平邻居至少一个是空气。 */
    private static boolean hasHorizontalAir(WorldGenLevel level, BlockPos pos) {
        return level.getBlockState(pos.north()).isAir()
                || level.getBlockState(pos.south()).isAir()
                || level.getBlockState(pos.east()).isAir()
                || level.getBlockState(pos.west()).isAir();
    }
}
