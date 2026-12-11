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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 魔法水晶富集洞穴的区块特征（W25；W26 洞壁落点；W27 表面壳；W28 高覆盖；W35 低魔力档）。
 *
 * <p>只在 {@code mugewrayce-mod:crystal_rich_cave} biome 的区块执行（由 biome 的
 * {@code features} 引用，每个区块跑一次）。W35 起按区块所属 zone 分两套生成：</p>
 *
 * <ul>
 *   <li><b>高魔力 zone</b>（区块最大魔力 {@code >= 50000}）：保持 W28 以来的“大面积表面覆盖”
 *       —— 扫描洞腔，把约 90% 的洞壁石头换成水晶；埋藏簇 65% 概率 8~12 块；感知水晶 50%；</li>
 *   <li><b>低魔力 zone</b>（{@code 10000 ~ 49999}）：不再要求洞穴，也不做大范围覆盖。暴露在
 *       空气中的部分回到 W26 的“一大簇”做法：从贴着空气的石头种子做 BFS，目标 12~16 块，
 *       每块至少一面贴空气；埋藏簇仍是 65% 概率 8~12 块；感知水晶 20%。即使完全没有洞穴，
 *       埋藏簇也会在岩石里生成。</li>
 * </ul>
 *
 * <p>两档的感知水晶条件相同：只长在“脚下是魔法水晶块、且水平有空气”的洞底 / 地面点，
 * 每区块最多 1 个，不会长在石头 / 深板岩 / 其他方块上。</p>
 *
 * <p>不替换空气 / 水 / 岩浆，不破坏洞穴结构；只用 feature 的 {@link RandomSource}，不用全局随机。
 * 写方块严格限制在本区块内，避免世界生成期触发邻居区块级联。</p>
 */
public class CrystalRichCaveFeature extends Feature<NoneFeatureConfiguration> {

    /** 富集洞穴 biome 的注册键（探测器 / 特征 / mixin 共用）。 */
    public static final ResourceKey<Biome> CRYSTAL_RICH_CAVE = ResourceKey.create(
            net.minecraft.core.registries.Registries.BIOME,
            Identifier.fromNamespaceAndPath(SizeAdjusterMod.MOD_ID, "crystal_rich_cave"));

    /** 埋藏簇：每区块的生成概率与块数（两档共用）。 */
    private static final float BURIED_CHANCE = 0.65F;
    private static final int BURIED_MIN = 8;
    private static final int BURIED_MAX = 12;

    /** 高魔力：一次洞穴扫描最多收集多少个洞底点 / 表面方块。 */
    private static final int MAX_FLOOR_POINTS = 128;
    private static final int MAX_SURFACE_POINTS = 2048;

    /** 区块内扫描的洞穴层高度上限（相对 minY，高魔力档沿用）。 */
    private static final int SCAN_HEIGHT = 192;

    /** 高魔力表面覆盖：低于这么多暴露面就认为这个区块没有像样的洞腔，跳过。 */
    private static final int MIN_SURFACE = 12;
    /** 高魔力表面覆盖的最小成功块数。 */
    private static final int SURFACE_MIN_SUCCESS = 8;
    /** 2×2×2 空洞单元被整格跳过的概率（制造成片缺口）。 */
    private static final float HOLE_CELL_CHANCE = 0.10F;
    /** 单块斑点跳过的概率（让边缘不整齐）。 */
    private static final float SPECKLE_CHANCE = 0.03F;

    /** 低魔力暴露簇：W26 旧做法的参数。 */
    private static final float LOW_EXPOSED_CHANCE = 0.80F;
    private static final int LOW_EXPOSED_MIN = 12;
    private static final int LOW_EXPOSED_MAX = 16;
    /** BFS 放不到这么多块就整簇跳过。 */
    private static final int LOW_EXPOSED_MIN_SUCCESS = 6;
    /** 低魔力暴露簇最多收集多少个“贴空气的石头”种子。 */
    private static final int MAX_LOW_SURFACE_POINTS = 2048;
    /** 低魔力感知水晶最多收集多少个候选点。 */
    private static final int MAX_LOW_FLOOR_POINTS = 256;

    /** 感知水晶：高魔力 zone 每区块概率。 */
    private static final float PERCEPTION_HIGH_CHANCE = 0.5F;
    /** 感知水晶：低魔力 zone 每区块概率。 */
    private static final float PERCEPTION_LOW_CHANCE = 0.2F;

    private static final Direction[] HORIZONTAL = {
            Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};
    private static final Direction[] ALL_DIRECTIONS = Direction.values();

    /** W35：低魔力富集区首次生成时打一条日志，便于运行验收。 */
    private static final AtomicBoolean LOW_FIRST = new AtomicBoolean();

    public CrystalRichCaveFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        RandomSource random = context.random();
        BlockPos origin = context.origin();
        ChunkPos chunk = ChunkPos.containing(origin);
        int centerX = chunk.getMiddleBlockX();
        int centerZ = chunk.getMiddleBlockZ();
        CrystalCaveZoneField.Zone zone = zoneForChunk(chunk);
        // 区块中心不在 zone 内（区块边缘）时，退回按区块魔力值判断档位。
        boolean low = zone != null
                ? !zone.high()
                : WorldGenManaGate.maxManaAt(centerX, centerZ) < WorldGenManaGate.THRESHOLD;
        if (low) {
            return placeLowZone(level, random, chunk, zone);
        }
        // W28：每个区块只扫一次洞腔，表面覆盖 + 感知水晶共用
        CaveScan scan = scanCave(level, chunk);
        boolean placed = false;
        // 表面覆盖不掷概率：有洞腔就尽量铺满
        placed |= placeSurfaceCrystals(level, random, scan, chunk);
        if (random.nextFloat() < BURIED_CHANCE) {
            placed |= placeBuriedCluster(level, random, chunk);
        }
        placed |= placePerceptionCrystal(level, random, chunk, scan, PERCEPTION_HIGH_CHANCE);
        return placed;
    }

    /**
     * W35：取本区块内覆盖最多的 zone（4×4 采样），避免区块中心刚好落在 zone 外时用错档位。
     *
     * <p>高 / 低 zone 在区块边缘可能各占一部分；取采样点数多的一档，并返回该档的一个 zone，
     * 用于低魔力档的纵向范围。</p>
     */
    private static CrystalCaveZoneField.Zone zoneForChunk(ChunkPos chunk) {
        int minX = chunk.getMinBlockX();
        int minZ = chunk.getMinBlockZ();
        CrystalCaveZoneField.Zone highZone = null;
        CrystalCaveZoneField.Zone lowZone = null;
        int highCount = 0;
        int lowCount = 0;
        for (int dx = 2; dx <= 14; dx += 4) {
            for (int dz = 2; dz <= 14; dz += 4) {
                CrystalCaveZoneField.Zone zone = CrystalCaveZoneField.zoneAt(minX + dx, minZ + dz);
                if (zone == null) {
                    continue;
                }
                if (zone.high()) {
                    highCount++;
                    if (highZone == null) {
                        highZone = zone;
                    }
                } else {
                    lowCount++;
                    if (lowZone == null) {
                        lowZone = zone;
                    }
                }
            }
        }
        if (highCount == 0 && lowCount == 0) {
            return null;
        }
        return highCount > lowCount ? highZone : lowZone;
    }

    /**
     * W35：低魔力 zone 的生成。
     *
     * <p>没有“必须有洞腔”的前置条件：有暴露面就生成一大簇，没有暴露面就只生成埋藏簇。
     * 顺序与高魔力档一致（暴露 → 埋藏 → 感知），便于两档随机序列对齐。</p>
     */
    private boolean placeLowZone(WorldGenLevel level, RandomSource random, ChunkPos chunk,
                                 CrystalCaveZoneField.Zone zone) {
        int minY = zone != null ? zone.minY() : CrystalCaveZoneField.MIN_Y;
        int maxY = zone != null ? zone.maxY() : CrystalCaveZoneField.MAX_Y;
        minY = Math.max(minY, level.getMinY() + 1);
        maxY = Math.min(maxY, level.getMaxY() - 1);
        if (maxY < minY) {
            return false;
        }
        if (LOW_FIRST.compareAndSet(false, true)) {
            SizeAdjusterMod.LOGGER.info(
                    "低魔力富集区首次生成：区块 {}，zone {}，纵向 {}~{}，区块最大魔力 {}",
                    chunk, zone == null ? "边缘回退" : "直径 " + zone.diameter() + " / 高 " + zone.height(),
                    minY, maxY, WorldGenManaGate.maxManaAt(chunk.getMiddleBlockX(), chunk.getMiddleBlockZ()));
        }
        boolean placed = false;
        if (random.nextFloat() < LOW_EXPOSED_CHANCE) {
            placed |= placeLowExposedCluster(level, random, chunk, minY, maxY);
        }
        if (random.nextFloat() < BURIED_CHANCE) {
            placed |= placeBuriedCluster(level, random, chunk, minY, maxY);
        }
        placed |= placeLowPerceptionCrystal(level, random, chunk, minY, maxY);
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

    /** 扫描区块洞穴层（只读，不改方块；高魔力档用）。 */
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
     * W28：高魔力表面覆盖 —— 把本区块洞腔表面约 90% 的石头换成水晶。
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

    /**
     * W35：低魔力暴露簇 —— 回到 W26 的“从贴空气石头种子做 BFS，一大簇覆盖表面”。
     *
     * <p>不要求洞穴：任何贴着空气的石头 / 深板岩（洞穴壁、地表、悬崖）都能当种子；每块水晶
     * 至少一面贴空气。目标 12~16 块，不足 {@link #LOW_EXPOSED_MIN_SUCCESS} 块整簇跳过。</p>
     */
    private boolean placeLowExposedCluster(WorldGenLevel level, RandomSource random,
                                           ChunkPos chunk, int minY, int maxY) {
        List<BlockPos> seeds = scanLowSurfaceSeeds(level, chunk, minY, maxY);
        if (seeds.isEmpty()) {
            return false;
        }
        int target = LOW_EXPOSED_MIN
                + random.nextInt(LOW_EXPOSED_MAX - LOW_EXPOSED_MIN + 1);
        BlockPos seed = seeds.get(random.nextInt(seeds.size()));
        Set<BlockPos> visited = new HashSet<>();
        Deque<BlockPos> queue = new ArrayDeque<>();
        List<BlockPos> crystals = new ArrayList<>();
        queue.add(seed);
        int maxVisits = target * 4;
        while (!queue.isEmpty() && visited.size() < maxVisits && crystals.size() < target) {
            BlockPos current = queue.poll();
            if (current == null || !visited.add(current)) {
                continue;
            }
            if (!isInsideChunk(current, chunk)) {
                continue;
            }
            BlockState state = level.getBlockState(current);
            if (!isOreReplaceable(state) || !isRichBiome(level, current)) {
                continue;
            }
            if (isExposedInside(level, current, chunk)) {
                crystals.add(current);
            }
            // 从已访问的石头继续向 6 个方向扩展，允许形成 2~3 格厚的簇
            for (Direction direction : ALL_DIRECTIONS) {
                BlockPos next = current.relative(direction);
                if (!isInsideChunk(next, chunk)) {
                    continue;
                }
                if (!visited.contains(next)) {
                    queue.add(next);
                }
            }
        }
        if (crystals.size() < LOW_EXPOSED_MIN_SUCCESS) {
            SizeAdjusterMod.LOGGER.debug("低魔力富集区暴露簇只找到 {} 块可用表面，跳过",
                    crystals.size());
            return false;
        }
        for (BlockPos pos : crystals) {
            level.setBlock(pos, BlockRegistry.CRYSTAL_BLOCK.defaultBlockState(), 2);
        }
        return true;
    }

    /** 低魔力档：扫描“贴着空气的石头 / 深板岩”，不要求洞穴式开阔空气。 */
    private List<BlockPos> scanLowSurfaceSeeds(WorldGenLevel level, ChunkPos chunk,
                                               int minY, int maxY) {
        Set<BlockPos> seeds = new LinkedHashSet<>();
        for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
            for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
                for (int y = minY; y <= maxY; y++) {
                    BlockPos air = new BlockPos(x, y, z);
                    if (!level.getBlockState(air).isAir()) {
                        continue;
                    }
                    for (Direction direction : ALL_DIRECTIONS) {
                        BlockPos solid = air.relative(direction);
                        if (!isInsideChunk(solid, chunk)) {
                            continue;
                        }
                        if (!isOreReplaceable(level.getBlockState(solid))) {
                            continue;
                        }
                        if (!isRichBiome(level, solid)) {
                            continue;
                        }
                        seeds.add(solid);
                        if (seeds.size() >= MAX_LOW_SURFACE_POINTS) {
                            return List.copyOf(seeds);
                        }
                    }
                }
            }
        }
        return List.copyOf(seeds);
    }

    /** 埋藏簇（高魔力档沿用原扫描高度）。 */
    private boolean placeBuriedCluster(WorldGenLevel level, RandomSource random, ChunkPos chunk) {
        int minY = level.getMinY() + 8;
        int maxY = Math.min(level.getMaxY() - 8, minY + SCAN_HEIGHT);
        return placeBuriedCluster(level, random, chunk, minY, maxY);
    }

    /** 埋藏簇：区块内随机石头点，8~12 块，允许完全在岩石里。 */
    private boolean placeBuriedCluster(WorldGenLevel level, RandomSource random, ChunkPos chunk,
                                       int minY, int maxY) {
        if (maxY <= minY) {
            return false;
        }
        int target = BURIED_MIN + random.nextInt(BURIED_MAX - BURIED_MIN + 1);
        int placed = 0;
        int span = maxY - minY;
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
     * 高魔力感知水晶 —— 每区块 {@link #PERCEPTION_HIGH_CHANCE}，最多 1 个。
     */
    private boolean placePerceptionCrystal(WorldGenLevel level, RandomSource random,
                                           ChunkPos chunk, CaveScan scan, float chance) {
        if (random.nextFloat() >= chance) {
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

    /**
     * W35：低魔力感知水晶 —— 每区块 {@link #PERCEPTION_LOW_CHANCE}，条件与高魔力档相同。
     *
     * <p>低魔力档不扫洞穴，因此直接在 zone 高度带里找“空气、下方是魔法水晶块、水平有空气”
     * 的点；这样暴露簇刚放下的水晶也能成为感知水晶的底座。</p>
     */
    private boolean placeLowPerceptionCrystal(WorldGenLevel level, RandomSource random,
                                              ChunkPos chunk, int minY, int maxY) {
        if (random.nextFloat() >= PERCEPTION_LOW_CHANCE) {
            return false;
        }
        List<BlockPos> candidates = new ArrayList<>();
        for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
            for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
                for (int y = minY; y <= maxY; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.getBlockState(pos).isAir()) {
                        continue;
                    }
                    if (!isRichBiome(level, pos)) {
                        continue;
                    }
                    if (!level.getBlockState(pos.below()).is(BlockRegistry.CRYSTAL_BLOCK)) {
                        continue;
                    }
                    if (!hasHorizontalAir(level, pos, chunk)) {
                        continue;
                    }
                    candidates.add(pos);
                    if (candidates.size() >= MAX_LOW_FLOOR_POINTS) {
                        break;
                    }
                }
                if (candidates.size() >= MAX_LOW_FLOOR_POINTS) {
                    break;
                }
            }
            if (candidates.size() >= MAX_LOW_FLOOR_POINTS) {
                break;
            }
        }
        if (candidates.isEmpty()) {
            SizeAdjusterMod.LOGGER.debug(
                    "低魔力富集区区块 {} 没有“脚下是魔法水晶块”的暴露点，跳过感知水晶",
                    chunk.toString());
            return false;
        }
        BlockPos pos = candidates.get(random.nextInt(candidates.size()));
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

    /** 六个面至少一面对着空气；区块外的邻居不算。 */
    private static boolean isExposedInside(WorldGenLevel level, BlockPos pos, ChunkPos chunk) {
        for (Direction direction : ALL_DIRECTIONS) {
            BlockPos neighbor = pos.relative(direction);
            if (isInsideChunk(neighbor, chunk) && level.getBlockState(neighbor).isAir()) {
                return true;
            }
        }
        return false;
    }
}
