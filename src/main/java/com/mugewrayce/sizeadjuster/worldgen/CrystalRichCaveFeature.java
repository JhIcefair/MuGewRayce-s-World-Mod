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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 魔法水晶富集洞穴的区块特征（W25；W26 洞壁落点；W27 表面壳；W28 高覆盖）。
 *
 * <p>只在 {@code mugewrayce-mod:crystal_rich_cave} biome 的区块执行（由 biome 的
 * {@code features} 引用，每个区块跑一次）。W28 起：</p>
 *
 * <ul>
 *   <li><b>表面覆盖</b>：扫描洞腔时直接收集“贴着开阔空气的石头 / 深板岩”，不再只从洞壁种子做
 *       BFS。一个区块里所有合格的洞穴表面都会参与覆盖，目标约 <b>90%</b> 的表面方块变成水晶；
 *       用 2×2×2 的“空洞单元”制造成片缺口，再叠少量单块斑点，看起来像深暗之域的幽匿斑块 /
 *       冰封洞穴的浮冰，而不是零散几簇；</li>
 *   <li><b>埋藏簇</b>：65% 概率生成 1 簇、8~12 块；允许完全埋在石头里，作为挖矿时的补充；</li>
 *   <li><b>感知水晶</b>：每个富集区区块 <b>100%</b> 概率（20% × 5）；每区块最多 1 个。只长在
 *       “脚下是魔法水晶块、且水平有空气”的洞底点，因此生成出来必然至少一面暴露，
 *       不会长在石头 / 深板岩 / 其他方块上。</li>
 * </ul>
 *
 * <p>W29 起低魔力区由 {@code CrystalCaveZoneField} + {@code WorldGenManaGate} 在群系层直接排除，
 * 富集区只会在 {@code >= 50000} 的区块出现；特征内部不再做低魔力概率判断。</p>
 *
 * <p>不替换空气 / 水 / 岩浆，不破坏洞穴结构；只用 feature 的 {@link RandomSource}，不用全局随机。
 * 写方块严格限制在本区块内，避免世界生成期触发邻居区块级联。</p>
 */
public class CrystalRichCaveFeature extends Feature<NoneFeatureConfiguration> {

    /** 富集洞穴 biome 的注册键（探测器 / 特征 / mixin 共用）。 */
    public static final ResourceKey<Biome> CRYSTAL_RICH_CAVE = ResourceKey.create(
            net.minecraft.core.registries.Registries.BIOME,
            Identifier.fromNamespaceAndPath(SizeAdjusterMod.MOD_ID, "crystal_rich_cave"));

    /** 埋藏簇：每区块的生成概率与块数（表面覆盖不设概率，见类注释）。 */
    private static final float BURIED_CHANCE = 0.65F;
    private static final int BURIED_MIN = 8;
    private static final int BURIED_MAX = 12;

    /** 一次洞穴扫描最多收集多少个洞底点 / 表面方块。 */
    private static final int MAX_FLOOR_POINTS = 128;
    private static final int MAX_SURFACE_POINTS = 2048;

    /** 区块内扫描的洞穴层高度上限（相对 minY）。 */
    private static final int SCAN_HEIGHT = 192;

    /** 表面覆盖：低于这么多暴露面就认为这个区块没有像样的洞腔，跳过。 */
    private static final int MIN_SURFACE = 12;
    /** 表面覆盖的最小成功块数：实际放不到这么多就跳过。 */
    private static final int SURFACE_MIN_SUCCESS = 8;
    /** 2×2×2 空洞单元被整格跳过的概率（制造成片缺口）。 */
    private static final float HOLE_CELL_CHANCE = 0.10F;
    /** 单块斑点跳过的概率（让边缘不整齐）。 */
    private static final float SPECKLE_CHANCE = 0.03F;

    /** 感知水晶：每个富集区区块的生成概率（20% × 5 = 100%）。 */
    private static final float PERCEPTION_CHANCE = 1.0F;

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
        // W28：每个区块只扫一次洞腔，表面覆盖 + 感知水晶共用
        CaveScan scan = scanCave(level, chunk);
        boolean placed = false;
        // 表面覆盖不掷概率：有洞腔就尽量铺满
        placed |= placeSurfaceCrystals(level, random, scan, chunk);
        if (random.nextFloat() < BURIED_CHANCE) {
            placed |= placeBuriedCluster(level, random, chunk);
        }
        placed |= placePerceptionCrystal(level, random, chunk, scan);
        return placed;
    }

    /**
     * 扫一次区块内的洞穴层，收集两类点。
     *
     * @param floorPoints   洞底点（空气、下方固体、且是开阔洞腔），给感知水晶用
     * @param surfaceBlocks 洞穴表面方块（可替换石头，且至少一面贴着开阔空气），给表面覆盖用
     */
    private record CaveScan(List<BlockPos> floorPoints, List<BlockPos> surfaceBlocks) {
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
        Set<BlockPos> surface = new LinkedHashSet<>();
        // 扫满 16×16，包含区块边缘：否则每条区块边界都会留下 1 格宽的无水晶缝
        for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
            for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
                for (int y = minY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.getBlockState(pos).isAir()) {
                        continue;
                    }
                    // 排除 1 格噪声缝：上方 + 四个水平邻居至少 2 个是空气；
                    // 区块外的邻居按“非空气”算，避免读邻居区块触发级联生成
                    if (!isOpenAirInside(level, pos, chunk)) {
                        continue;
                    }
                    if (!isRichBiome(level, pos)) {
                        continue;
                    }
                    if (floors.size() < MAX_FLOOR_POINTS && isGround(level.getBlockState(pos.below()))) {
                        floors.add(pos);
                    }
                    // 六个方向里挨着开阔空气的石头 / 深板岩，都是“洞穴表面”
                    for (Direction direction : ALL_DIRECTIONS) {
                        BlockPos solid = pos.relative(direction);
                        if (!isInsideChunk(solid, chunk)) {
                            continue;
                        }
                        if (!isOreReplaceable(level.getBlockState(solid))) {
                            continue;
                        }
                        if (!isRichBiome(level, solid)) {
                            continue;
                        }
                        surface.add(solid);
                        if (surface.size() >= MAX_SURFACE_POINTS) {
                            return new CaveScan(List.copyOf(floors), List.copyOf(surface));
                        }
                    }
                }
            }
        }
        return new CaveScan(List.copyOf(floors), List.copyOf(surface));
    }

    /**
     * W28：表面覆盖 —— 把本区块洞腔表面约 90% 的石头换成水晶。
     *
     * <p>用 2×2×2 的单元决定“空洞”（10% 的单元整格跳过），再叠 3% 的单块斑点；
     * 因此覆盖率约 {@code (1-0.10)*(1-0.03) ≈ 87%}，缺口是成片的，不会像随机噪声那样碎。</p>
     *
     * @return 是否放成功（少于 {@link #SURFACE_MIN_SUCCESS} 块时跳过）
     */
    private boolean placeSurfaceCrystals(WorldGenLevel level, RandomSource random,
                                         CaveScan scan, ChunkPos chunk) {
        List<BlockPos> surface = scan.surfaceBlocks();
        if (surface.size() < MIN_SURFACE) {
            return false;
        }
        Map<Long, Boolean> holeCells = new HashMap<>();
        List<BlockPos> crystals = new ArrayList<>(surface.size());
        for (BlockPos pos : surface) {
            long cell = BlockPos.asLong(pos.getX() >> 1, pos.getY() >> 1, pos.getZ() >> 1);
            boolean hole = holeCells.computeIfAbsent(cell,
                    key -> random.nextFloat() < HOLE_CELL_CHANCE);
            if (hole) {
                continue;
            }
            if (random.nextFloat() < SPECKLE_CHANCE) {
                continue;
            }
            crystals.add(pos);
        }
        if (crystals.size() < SURFACE_MIN_SUCCESS) {
            SizeAdjusterMod.LOGGER.debug("富集洞穴区块 {} 表面方块只有 {} 块，跳过",
                    chunk.toString(), crystals.size());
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
     * W31：感知水晶 —— 每个富集区区块 100% 概率（20% × 5），每区块最多 1 个。
     *
     * <p>只从“脚下是魔法水晶块、且水平有空气”的洞底点里选；生成出来必然至少一面暴露，
     * 并且只长在魔法水晶块上，不会长在石头 / 深板岩 / 其他方块上。没有这样的点就跳过，
     * 不挖侧方块、也不退回其他方块。</p>
     */
    private boolean placePerceptionCrystal(WorldGenLevel level, RandomSource random,
                                           ChunkPos chunk, CaveScan scan) {
        if (random.nextFloat() >= PERCEPTION_CHANCE) {
            return false;
        }
        List<BlockPos> crystalFloors = new ArrayList<>();
        for (BlockPos candidate : scan.floorPoints()) {
            if (!hasHorizontalAir(level, candidate, chunk)) {
                continue;
            }
            if (!level.getBlockState(candidate.below()).is(BlockRegistry.CRYSTAL_BLOCK)) {
                continue;
            }
            crystalFloors.add(candidate);
        }
        if (crystalFloors.isEmpty()) {
            SizeAdjusterMod.LOGGER.debug(
                    "富集洞穴区块 {} 没有“脚下是魔法水晶块”的暴露洞底点，跳过感知水晶",
                    chunk.toString());
            return false;
        }
        BlockPos pos = crystalFloors.get(random.nextInt(crystalFloors.size()));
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

    /**
     * 开阔空气格：上方 + 四个水平邻居里至少 2 个是空气（排除 1 格噪声缝）。
     *
     * <p>区块外的邻居按“非空气”处理：既避免读邻居区块，又保证区块边缘的洞面也能参与覆盖。</p>
     */
    private static boolean isOpenAirInside(WorldGenLevel level, BlockPos air, ChunkPos chunk) {
        int open = level.getBlockState(air.above()).isAir() ? 1 : 0;
        for (Direction direction : HORIZONTAL) {
            BlockPos side = air.relative(direction);
            if (isInsideChunk(side, chunk) && level.getBlockState(side).isAir()) {
                open++;
            }
        }
        return open >= 2;
    }

    /** 四个水平邻居至少一个是空气；区块外的邻居不算，避免读邻居区块。 */
    private static boolean hasHorizontalAir(WorldGenLevel level, BlockPos pos, ChunkPos chunk) {
        for (Direction direction : HORIZONTAL) {
            BlockPos side = pos.relative(direction);
            if (isInsideChunk(side, chunk) && level.getBlockState(side).isAir()) {
                return true;
            }
        }
        return false;
    }
}
