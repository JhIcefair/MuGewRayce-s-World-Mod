package com.mugewrayce.sizeadjuster.worldgen;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.magic.mana.ChunkManaMax;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 魔法水晶富集洞穴的区块特征（W25；W26 重做落点）。
 *
 * <p>只在 {@code mugewrayce-mod:crystal_rich_cave} biome 的区块执行（由 biome 的
 * {@code features} 引用，每个区块跑一次）。W26 起先把<b>洞腔</b>扫一遍（见 {@link CaveScan}），
 * 再让水晶真正长在洞壁上：</p>
 *
 * <ul>
 *   <li><b>暴露簇</b>：80% 概率生成 1 簇、目标 24~40 块。从“空气旁边的石头”种子做 BFS，
 *       只沿洞壁 / 洞底表面扩展，每块都要求<b>至少一个面贴空气</b>，且该空气格本身是
 *       开阔洞腔（上方 + 四个水平邻居至少 2 个空气）。放不到 10 块视为失败并整簇跳过，
 *       不退回“随机石头凑数”；W27 起目标从 12~16 提高到 24~40，让洞穴表面成片覆盖；</li>
 *   <li><b>埋藏簇</b>：65% 概率生成 1 簇、8~12 块；允许完全埋在石头里，只在可替换的
 *       石 / 深板岩上放；</li>
 *   <li><b>感知水晶</b>：按区块最大魔力值掷一次骰 —— {@code >= 50000} 为 <b>20%</b>，
 *       否则 <b>1%</b>；每区块最多 1 个。只在“水平有空气”的洞底点生成，因此只要生成就
 *       至少一面暴露；不再为了“露出来”去挖掉侧方块（W25 的 {@code openOneSide} 已删除）。</li>
 * </ul>
 *
 * <p>两簇独立判定，可以同时出现也可以都没有；不替换空气 / 水 / 岩浆，不破坏洞穴结构；
 * 只用 feature 的 {@link RandomSource}，不用全局随机。</p>
 */
public class CrystalRichCaveFeature extends Feature<NoneFeatureConfiguration> {

    /** 富集洞穴 biome 的注册键（探测器 / 特征 / mixin 共用）。 */
    public static final ResourceKey<Biome> CRYSTAL_RICH_CAVE = ResourceKey.create(
            net.minecraft.core.registries.Registries.BIOME,
            Identifier.fromNamespaceAndPath(SizeAdjusterMod.MOD_ID, "crystal_rich_cave"));

    private static final float EXPOSED_CHANCE = 0.80F;
    private static final float BURIED_CHANCE = 0.65F;
    /** W27：暴露簇改为“覆盖洞壁 / 洞底”的大片，单簇目标 24~40 块。 */
    private static final int EXPOSED_MIN = 24;
    private static final int EXPOSED_MAX = 40;
    private static final int BURIED_MIN = 8;
    private static final int BURIED_MAX = 12;
    /** 暴露簇的最小成功块数：BFS 放不到这么多就整簇跳过。 */
    private static final int EXPOSED_MIN_SUCCESS = 10;
    /** 一次洞穴扫描最多收集多少个洞底点 / 洞壁种子。 */
    private static final int MAX_SCAN_POINTS = 128;
    /** 区块内扫描的洞穴层高度上限（相对 minY）。 */
    private static final int SCAN_HEIGHT = 192;
    /** 感知水晶：区块最大魔力值阈值。 */
    private static final int MANA_THRESHOLD = 50000;
    /** 感知水晶：>= 阈值时的概率（W27 从 10% 提到 20%）。 */
    private static final float MANA_HIGH_CHANCE = 0.20F;
    /** 感知水晶：< 阈值时的概率。 */
    private static final float MANA_LOW_CHANCE = 0.01F;

    private static final Direction[] HORIZONTAL = {
            Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    private static final Direction[] ALL_DIRECTIONS = Direction.values();

    public CrystalRichCaveFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        RandomSource random = context.random();
        BlockPos origin = context.origin();
        ChunkPos chunk = ChunkPos.containing(origin);
        // W26：每个区块只扫一次洞腔，两簇 + 感知水晶共用
        CaveScan scan = scanCave(level, chunk);
        boolean placed = false;
        if (random.nextFloat() < EXPOSED_CHANCE) {
            placed |= placeExposedCluster(level, random, scan, chunk);
        }
        if (random.nextFloat() < BURIED_CHANCE) {
            placed |= placeBuriedCluster(level, random, chunk);
        }
        placed |= placePerceptionCrystal(level, random, chunk, scan);
        return placed;
    }

    /**
     * W26：扫一次区块内的洞穴层，收集两类点。
     *
     * @param floorPoints 洞底点（空气、下方固体、且是开阔洞腔）
     * @param wallSeeds   洞壁种子（可替换石头，且紧挨着开阔洞腔的空气格）
     */
    private record CaveScan(List<BlockPos> floorPoints, List<BlockPos> wallSeeds) {
        private static final CaveScan EMPTY = new CaveScan(List.of(), List.of());
    }

    /** 扫描区块洞穴层（只读，不改方块）。 */
    private CaveScan scanCave(WorldGenLevel level, ChunkPos chunk) {
        int minY = level.getMinY() + 8;
        int maxY = Math.min(level.getMaxY() - 8, minY + SCAN_HEIGHT);
        if (maxY <= minY) {
            return CaveScan.EMPTY;
        }
        List<BlockPos> floors = new ArrayList<>();
        Set<BlockPos> seeds = new HashSet<>();
        for (int x = chunk.getMinBlockX() + 1; x <= chunk.getMaxBlockX() - 1; x++) {
            for (int z = chunk.getMinBlockZ() + 1; z <= chunk.getMaxBlockZ() - 1; z++) {
                for (int y = minY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.getBlockState(pos).isAir()) {
                        continue;
                    }
                    // 排除 1 格噪声缝：上方 + 四个水平邻居至少 2 个是空气
                    if (!isOpenAir(level, pos)) {
                        continue;
                    }
                    if (!isRichBiome(level, pos)) {
                        continue;
                    }
                    if (isGround(level.getBlockState(pos.below()))) {
                        floors.add(pos);
                    }
                    for (Direction direction : HORIZONTAL) {
                        BlockPos side = pos.relative(direction);
                        if (isOreReplaceable(level.getBlockState(side))) {
                            seeds.add(side);
                        }
                    }
                    if (floors.size() >= MAX_SCAN_POINTS && seeds.size() >= MAX_SCAN_POINTS) {
                        return new CaveScan(List.copyOf(floors), List.copyOf(seeds));
                    }
                }
            }
        }
        return new CaveScan(List.copyOf(floors), List.copyOf(seeds));
    }

    /**
     * W26：暴露簇 —— 从洞壁种子做 BFS，只放在“至少一面贴开阔空气”的石头上。
     *
     * @return 是否放成功（少于 {@link #EXPOSED_MIN_SUCCESS} 块时整簇跳过）
     */
    private boolean placeExposedCluster(WorldGenLevel level, RandomSource random,
                                        CaveScan scan, ChunkPos chunk) {
        if (scan.wallSeeds().isEmpty()) {
            return false;
        }
        int target = EXPOSED_MIN + random.nextInt(EXPOSED_MAX - EXPOSED_MIN + 1);
        BlockPos seed = scan.wallSeeds().get(random.nextInt(scan.wallSeeds().size()));
        Set<BlockPos> visited = new HashSet<>();
        Deque<BlockPos> queue = new ArrayDeque<>();
        List<BlockPos> crystals = new ArrayList<>();
        queue.add(seed);
        int maxVisits = target * 6;
        while (!queue.isEmpty() && visited.size() < maxVisits && crystals.size() < target) {
            BlockPos current = queue.poll();
            if (current == null || !visited.add(current)) {
                continue;
            }
            BlockState state = level.getBlockState(current);
            if (!isOreReplaceable(state) || !isRichBiome(level, current)) {
                continue;
            }
            boolean exposed = isExposed(level, current);
            if (exposed) {
                crystals.add(current);
            } else {
                // W27：只沿洞壁 / 洞底表面扩展，不再往岩石深处 BFS —— 让水晶“铺”在洞穴表面
                continue;
            }
            for (Direction direction : ALL_DIRECTIONS) {
                BlockPos next = current.relative(direction);
                // 不写出本区块：避免世界生成期触发邻居区块级联
                if (!isInsideChunk(next, chunk)) {
                    continue;
                }
                if (!visited.contains(next)) {
                    queue.add(next);
                }
            }
        }
        if (crystals.size() < EXPOSED_MIN_SUCCESS) {
            SizeAdjusterMod.LOGGER.debug("富集洞穴暴露簇只找到 {} 块可用洞壁，跳过",
                    crystals.size());
            return false;
        }
        for (BlockPos pos : crystals) {
            level.setBlock(pos, BlockRegistry.CRYSTAL_BLOCK.defaultBlockState(), 2);
        }
        return true;
    }

    /** 埋藏簇：区块内随机石头点，8~12 块，允许完全在岩石里。 */
    private boolean placeBuriedCluster(WorldGenLevel level, RandomSource random, ChunkPos chunk) {
        int target = BURIED_MIN + random.nextInt(BURIED_MAX - BURIED_MIN + 1);
        int placed = 0;
        int minY = level.getMinY() + 8;
        int maxY = Math.min(level.getMaxY() - 8, minY + SCAN_HEIGHT);
        int span = Math.max(1, maxY - minY);
        for (int attempt = 0; attempt < target * 6 && placed < target; attempt++) {
            BlockPos pos = chunkPos(random, chunk, minY, span);
            if (!isRichBiome(level, pos)) {
                continue;
            }
            if (!isOreReplaceable(level.getBlockState(pos))) {
                continue;
            }
            level.setBlock(pos, BlockRegistry.CRYSTAL_BLOCK.defaultBlockState(), 2);
            placed++;
        }
        return placed > 0;
    }

    /**
     * W27：感知水晶 —— 按区块最大魔力值 {@code >= 50000 ? 20% : 1%} 掷骰，每区块最多 1 个。
     *
     * <p>用 {@link ChunkManaMax#maxForSeed} 这个纯函数（世界生成可能跑在 worker 线程，
     * 不能走 {@code maxFor} 的 HashMap 缓存）。**只在“水平有空气”的洞底点生成**：只要该区块
     * 掷中，生成出来的那个必然至少一面暴露在空气中；没有这样的点就跳过，不挖侧方块。</p>
     */
    private boolean placePerceptionCrystal(WorldGenLevel level, RandomSource random,
                                           ChunkPos chunk, CaveScan scan) {
        int mana = ChunkManaMax.maxForSeed(level.getSeed(),
                level.getLevel().dimension(), chunk.x(), chunk.z());
        float chance = mana >= MANA_THRESHOLD ? MANA_HIGH_CHANCE : MANA_LOW_CHANCE;
        if (random.nextFloat() >= chance) {
            return false;
        }
        List<BlockPos> exposed = new ArrayList<>();
        for (BlockPos candidate : scan.floorPoints()) {
            if (hasHorizontalAir(level, candidate)) {
                exposed.add(candidate);
            }
        }
        if (exposed.isEmpty()) {
            SizeAdjusterMod.LOGGER.debug("富集洞穴区块 {} 没有暴露的洞底点，跳过感知水晶",
                    chunk.toString());
            return false;
        }
        BlockPos pos = exposed.get(random.nextInt(exposed.size()));
        // 前面的水晶簇可能刚好替换掉脚下的方块；确认仍“踩在固体上”，否则跳过，避免悬空
        if (!isGround(level.getBlockState(pos.below()))) {
            return false;
        }
        level.setBlock(pos, BlockRegistry.PERCEPTION_CRYSTAL.defaultBlockState(), 2);
        return true;
    }

    /** 区块内随机点；x/z 留 1 格边距，避免读邻居区块触发级联生成。 */
    private BlockPos chunkPos(RandomSource random, ChunkPos chunk, int minY, int span) {
        int x = chunk.getMinBlockX() + 1 + random.nextInt(14);
        int z = chunk.getMinBlockZ() + 1 + random.nextInt(14);
        int y = minY + random.nextInt(span);
        return new BlockPos(x, y, z);
    }

    /** 只允许在特征所属区块内写方块，避免 setBlock 触发邻居区块生成。 */
    private static boolean isInsideChunk(BlockPos pos, ChunkPos chunk) {
        return pos.getX() >= chunk.getMinBlockX() && pos.getX() <= chunk.getMaxBlockX()
                && pos.getZ() >= chunk.getMinBlockZ() && pos.getZ() <= chunk.getMaxBlockZ();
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

    /** 开阔空气格：上方 + 四个水平邻居里至少 2 个是空气（排除 1 格噪声缝）。 */
    private static boolean isOpenAir(WorldGenLevel level, BlockPos air) {
        int open = level.getBlockState(air.above()).isAir() ? 1 : 0;
        for (Direction direction : HORIZONTAL) {
            if (level.getBlockState(air.relative(direction)).isAir()) {
                open++;
            }
        }
        return open >= 2;
    }

    /** 六个面至少一面对着开阔空气格（暴露簇的每一块都要满足）。 */
    private static boolean isExposed(WorldGenLevel level, BlockPos pos) {
        for (Direction direction : ALL_DIRECTIONS) {
            BlockPos neighbor = pos.relative(direction);
            if (level.getBlockState(neighbor).isAir() && isOpenAir(level, neighbor)) {
                return true;
            }
        }
        return false;
    }

    /** 四个水平邻居至少一个是空气。 */
    private static boolean hasHorizontalAir(WorldGenLevel level, BlockPos pos) {
        for (Direction direction : HORIZONTAL) {
            if (level.getBlockState(pos.relative(direction)).isAir()) {
                return true;
            }
        }
        return false;
    }
}
