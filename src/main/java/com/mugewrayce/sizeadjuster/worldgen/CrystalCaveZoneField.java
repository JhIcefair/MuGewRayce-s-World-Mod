package com.mugewrayce.sizeadjuster.worldgen;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * W29/W35：富集洞穴的独立区域场。
 *
 * <p>不再拆繁茂 / 滴水石洞穴的参数点；这里用世界种子在水平面上生成一组“圆柱形”zone。
 * W35 起 zone 分两档：</p>
 *
 * <ul>
 *   <li><b>高魔力</b>（区块最大魔力 {@code >= 50000}）：直径 32~64 格，纵向 y=13~59，
 *       每个 64×64 cell 的生成概率 0.02；</li>
 *   <li><b>低魔力</b>（{@code 10000 ~ 49999}）：直径 16~32 格，纵向高度 8~16 格（在
 *       y=13~59 内随机取一段），生成概率按魔力分档：1 万~2.5 万 0.02、2.5 万~3.2 万 0.025、
 *       3.2 万~4 万 0.04、4 万~5 万 0.05；</li>
 *   <li>{@code < 10000}：不生成任何富集区。</li>
 * </ul>
 *
 * <p>概率按 cell 中心所在区块的魔力值计算并固定到整个 cell，避免同一 zone 在区块边界上
 * 因魔力值变化而“时有时无”。水平 cell 64 格，每个 cell 最多一个 zone，查 3×3 邻域即可
 * 覆盖半径 32；纯函数 + 每线程缓存，世界生成 worker 线程安全。</p>
 */
public final class CrystalCaveZoneField {

    /** 高魔力群系最大水平直径（格）。 */
    public static final int MAX_DIAMETER = 64;
    /** 高魔力群系最小水平直径（格）。 */
    public static final int MIN_DIAMETER = 32;

    /** 低魔力群系最大水平直径（格）。 */
    public static final int LOW_MAX_DIAMETER = 32;
    /** 低魔力群系最小水平直径（格）。 */
    public static final int LOW_MIN_DIAMETER = 16;

    /** zone 纵向范围：y=13~59（60 以下）。 */
    public static final int MIN_Y = 13;
    public static final int MAX_Y = 59;

    /** 低魔力 zone 的纵向高度范围（最大 16 格）。 */
    public static final int LOW_MAX_HEIGHT = 16;
    public static final int LOW_MIN_HEIGHT = 8;

    private static final int MAX_RADIUS = MAX_DIAMETER / 2;
    private static final int MIN_RADIUS = MIN_DIAMETER / 2;
    private static final int LOW_MAX_RADIUS = LOW_MAX_DIAMETER / 2;
    private static final int LOW_MIN_RADIUS = LOW_MIN_DIAMETER / 2;

    private static final int CELL = 64;
    private static final int CELL_MASK = CELL - 1;

    /** 高魔力 zone 的生成概率（W34 起 0.02）。 */
    public static final float HIGH_ZONE_CHANCE = 0.02F;
    /** 兼容旧日志字段：高魔力概率。 */
    public static final float ZONE_CHANCE = HIGH_ZONE_CHANCE;

    /** 低魔力各档概率。 */
    public static final float LOW_CHANCE_10K_25K = 0.02F;
    public static final float LOW_CHANCE_25K_32K = 0.025F;
    public static final float LOW_CHANCE_32K_40K = 0.04F;
    public static final float LOW_CHANCE_40K_50K = 0.05F;

    /** 低于该魔力值不生成任何富集区。 */
    public static final int LOW_MANA_FLOOR = 10000;

    private static final ThreadLocal<ColumnCache> COLUMN_CACHE =
            ThreadLocal.withInitial(ColumnCache::new);
    private static final ThreadLocal<CellCache> CELL_CACHE =
            ThreadLocal.withInitial(CellCache::new);
    private static final AtomicBoolean FIRST_HIT = new AtomicBoolean();

    private CrystalCaveZoneField() {
    }

    /** 一个富集区 zone。{@code high} 为 true 表示高魔力大 zone。 */
    public record Zone(int centerX, int centerZ, int radius, int minY, int maxY, boolean high) {

        /** 水平圆 + 纵向区间。 */
        public boolean contains(int blockX, int blockY, int blockZ) {
            if (blockY < this.minY || blockY > this.maxY) {
                return false;
            }
            long dx = (long) blockX - this.centerX;
            long dz = (long) blockZ - this.centerZ;
            return dx * dx + dz * dz <= (long) this.radius * this.radius;
        }

        public boolean containsXZ(int blockX, int blockZ) {
            long dx = (long) blockX - this.centerX;
            long dz = (long) blockZ - this.centerZ;
            return dx * dx + dz * dz <= (long) this.radius * this.radius;
        }

        public int diameter() {
            return this.radius * 2;
        }

        public int height() {
            return this.maxY - this.minY + 1;
        }

        public int centerY() {
            return (this.minY + this.maxY) >>> 1;
        }
    }

    /** 第一个 zone 命中时返回 true；仅用于启动日志，不影响判定。 */
    public static boolean markFirstHit() {
        return FIRST_HIT.compareAndSet(false, true);
    }

    /**
     * quart 坐标是否落在任意富集区 zone 内。
     *
     * <p>先判纵向范围；同一 quart 列在纵向范围内结果相同，所以按 (qx, qz) 缓存候选 zone 列表，
     * 再逐个做纵向 + 水平判定。纵向取 quart 中间高度，避免 4 格边界把矮 zone 整段漏掉。</p>
     */
    public static boolean containsQuart(int quartX, int quartY, int quartZ) {
        int sampleY = (quartY << 2) + 2;
        if (sampleY < MIN_Y || sampleY > MAX_Y) {
            return false;
        }
        if (!WorldGenManaGate.isInstalled()) {
            return false;
        }
        long seed = WorldGenManaGate.seed();
        int blockX = quartX << 2;
        int blockZ = quartZ << 2;
        for (Zone zone : zonesForColumn(seed, quartX, quartZ)) {
            if (zone.contains(blockX, sampleY, blockZ)) {
                return true;
            }
        }
        return false;
    }

    /**
     * W35：取覆盖该水平坐标的第一个 zone（不判纵向），供特征判断高 / 低魔力档。
     *
     * <p>不做列缓存：调用发生在每个区块一次，直接查 3×3 cell 更简单，也避免同一 quart 内
     * 不同方块坐标共用缓存导致的边界误差。</p>
     */
    public static Zone zoneAt(int blockX, int blockZ) {
        if (!WorldGenManaGate.isInstalled()) {
            return null;
        }
        long seed = WorldGenManaGate.seed();
        int cellX = Math.floorDiv(blockX, CELL);
        int cellZ = Math.floorDiv(blockZ, CELL);
        for (int offsetX = -1; offsetX <= 1; offsetX++) {
            for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
                Zone zone = zoneForCellCached(seed, cellX + offsetX, cellZ + offsetZ);
                if (zone != null && zone.containsXZ(blockX, blockZ)) {
                    return zone;
                }
            }
        }
        return null;
    }

    /**
     * W35：从 {@code origin} 起找水平距离最近的 zone，只用于探测器“仅高魔力值区域”开关。
     *
     * <p>不改变 {@code /locate} 的行为（它仍然查找任何富集区）；这里按 zone 的几何中心与半径
     * 估算到 zone 边缘的距离，返回 zone 中心作为指向点。找不到返回 {@code null}。</p>
     */
    public static BlockPos findNearest(BlockPos origin, int maxRadius, boolean highOnly) {
        if (!WorldGenManaGate.isInstalled()) {
            return null;
        }
        long seed = WorldGenManaGate.seed();
        int originCellX = Math.floorDiv(origin.getX(), CELL);
        int originCellZ = Math.floorDiv(origin.getZ(), CELL);
        int cellRadius = (maxRadius + MAX_RADIUS) / CELL + 2;
        double bestEdge = Double.MAX_VALUE;
        double bestDistance = Double.MAX_VALUE;
        Zone best = null;
        for (int offsetX = -cellRadius; offsetX <= cellRadius; offsetX++) {
            for (int offsetZ = -cellRadius; offsetZ <= cellRadius; offsetZ++) {
                Zone zone = zoneForCellCached(seed, originCellX + offsetX, originCellZ + offsetZ);
                if (zone == null || (highOnly && !zone.high())) {
                    continue;
                }
                double dx = (double) zone.centerX() - origin.getX();
                double dz = (double) zone.centerZ() - origin.getZ();
                double distance = Math.sqrt(dx * dx + dz * dz);
                double edge = Math.max(0.0D, distance - zone.radius());
                if (edge > maxRadius) {
                    continue;
                }
                if (edge < bestEdge - 1.0E-6D
                        || (Math.abs(edge - bestEdge) <= 1.0E-6D && distance < bestDistance)) {
                    bestEdge = edge;
                    bestDistance = distance;
                    best = zone;
                }
            }
        }
        return best == null ? null : new BlockPos(best.centerX(), best.centerY(), best.centerZ());
    }

    private static List<Zone> zonesForColumn(long seed, int quartX, int quartZ) {
        ColumnCache cache = COLUMN_CACHE.get();
        if (cache.matches(seed, quartX, quartZ)) {
            return cache.zones;
        }
        int blockX = quartX << 2;
        int blockZ = quartZ << 2;
        int cellX = Math.floorDiv(blockX, CELL);
        int cellZ = Math.floorDiv(blockZ, CELL);
        List<Zone> zones = new ArrayList<>(4);
        for (int offsetX = -1; offsetX <= 1; offsetX++) {
            for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
                Zone zone = zoneForCellCached(seed, cellX + offsetX, cellZ + offsetZ);
                if (zone != null && zone.containsXZ(blockX, blockZ)) {
                    zones.add(zone);
                }
            }
        }
        cache.set(seed, quartX, quartZ, List.copyOf(zones));
        return cache.zones;
    }

    /** 计算一个 cell 的 zone；不存在返回 null。 */
    private static Zone zoneForCell(long seed, int cellX, int cellZ) {
        // 概率与档位都固定到 cell 中心，避免同一 zone 因区块边界魔力变化而闪断。
        int centerSampleX = cellX * CELL + CELL / 2;
        int centerSampleZ = cellZ * CELL + CELL / 2;
        int mana = WorldGenManaGate.maxManaAt(centerSampleX, centerSampleZ);
        float chance = chanceFor(mana);
        if (chance <= 0.0F) {
            return null;
        }
        long hash = cellHash(seed, cellX, cellZ);
        if (unit(hash) >= chance) {
            return null;
        }
        hash = mix(hash);
        int centerX = cellX * CELL + (int) (hash & CELL_MASK);
        hash = mix(hash);
        int centerZ = cellZ * CELL + (int) (hash & CELL_MASK);
        hash = mix(hash);
        boolean high = mana >= WorldGenManaGate.THRESHOLD;
        if (high) {
            int radius = MIN_RADIUS + (int) ((hash >>> 8) % (MAX_RADIUS - MIN_RADIUS + 1));
            return new Zone(centerX, centerZ, radius, MIN_Y, MAX_Y, true);
        }
        int radius = LOW_MIN_RADIUS
                + (int) ((hash >>> 8) % (LOW_MAX_RADIUS - LOW_MIN_RADIUS + 1));
        hash = mix(hash);
        int height = LOW_MIN_HEIGHT
                + (int) ((hash >>> 8) % (LOW_MAX_HEIGHT - LOW_MIN_HEIGHT + 1));
        // yMin 在 [13, 60-height] 内取，保证 yMax <= 59。
        int ySpan = MAX_Y - MIN_Y - height + 2;
        int minY = MIN_Y + (int) ((hash >>> 20) % ySpan);
        return new Zone(centerX, centerZ, radius, minY, minY + height - 1, false);
    }

    /**
     * W35：低魔力分档概率。
     *
     * <ul>
     *   <li>{@code < 10000}：0（不生成）；</li>
     *   <li>{@code 10000 ~ 24999}：0.02；</li>
     *   <li>{@code 25000 ~ 31999}：0.025；</li>
     *   <li>{@code 32000 ~ 39999}：0.04；</li>
     *   <li>{@code 40000 ~ 49999}：0.05；</li>
     *   <li>{@code >= 50000}：0.02（高魔力档）。</li>
     * </ul>
     */
    public static float chanceFor(int mana) {
        if (mana < LOW_MANA_FLOOR) {
            return 0.0F;
        }
        if (mana >= WorldGenManaGate.THRESHOLD) {
            return HIGH_ZONE_CHANCE;
        }
        if (mana < 25000) {
            return LOW_CHANCE_10K_25K;
        }
        if (mana < 32000) {
            return LOW_CHANCE_25K_32K;
        }
        if (mana < 40000) {
            return LOW_CHANCE_32K_40K;
        }
        return LOW_CHANCE_40K_50K;
    }

    private static Zone zoneForCellCached(long seed, int cellX, int cellZ) {
        CellCache cache = CELL_CACHE.get();
        if (cache.seed != seed) {
            cache.map.clear();
            cache.seed = seed;
        }
        long key = ((long) cellX << 32) ^ (cellZ & 0xFFFFFFFFL);
        if (cache.map.containsKey(key)) {
            return cache.map.get(key);
        }
        Zone zone = zoneForCell(seed, cellX, cellZ);
        if (cache.map.size() > 4096) {
            cache.map.clear();
        }
        cache.map.put(key, zone);
        return zone;
    }

    private static long cellHash(long seed, int cellX, int cellZ) {
        return mix(seed
                ^ ((long) cellX * 0x9E3779B97F4A7C15L)
                ^ ((long) cellZ * 0xC2B2AE3D27D4EB4FL));
    }

    /** 24 位转 0~1。 */
    private static float unit(long hash) {
        return (hash >>> 40) * 0x1.0p-24f;
    }

    /** SplitMix64 收尾混淆。 */
    private static long mix(long value) {
        long z = value + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static final class ColumnCache {
        private long seed;
        private int quartX;
        private int quartZ;
        private List<Zone> zones = List.of();
        private boolean valid;

        boolean matches(long seed, int quartX, int quartZ) {
            return this.valid && this.seed == seed
                    && this.quartX == quartX && this.quartZ == quartZ;
        }

        void set(long seed, int quartX, int quartZ, List<Zone> zones) {
            this.seed = seed;
            this.quartX = quartX;
            this.quartZ = quartZ;
            this.zones = zones;
            this.valid = true;
        }
    }

    private static final class CellCache {
        private long seed;
        private final Map<Long, Zone> map = new HashMap<>();
    }
}
