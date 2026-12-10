package com.mugewrayce.sizeadjuster.worldgen;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * W29：富集洞穴的独立区域场。
 *
 * <p>不再拆繁茂 / 滴水石洞穴的参数点；这里用世界种子在水平面上生成一组“圆柱形”zone：
 * 每个 zone 有独立的中心与半径，纵向覆盖 {@link #MIN_Y}~{@link #MAX_Y}（原版洞穴层的
 * depth 0.2~0.9 对应的主世界高度）。群系入口在 {@code MultiNoiseBiomeSource} 里优先判定
 * 本区域场，命中才返回 {@code crystal_rich_cave}，否则原版结果不变。</p>
 *
 * <ul>
 *   <li>最大直径 {@link #MAX_DIAMETER} = 64 格；</li>
 *   <li>最小直径 {@link #MIN_DIAMETER} = 32 格（用户只指定上限，下限先取 32）；</li>
 *   <li>纵向高度 128 格（{@link #MIN_Y}~{@link #MAX_Y}）；</li>
 *   <li>水平 cell 64 格，每个 cell 最多一个 zone，查 3×3 邻域即可覆盖半径 32；</li>
 *   <li>zone 生成概率 {@link #ZONE_CHANCE} = 0.015（2.1.3.3 的 0.025 再降低）；</li>
 *   <li>纯函数 + 每 quart 列缓存，世界生成 worker 线程安全。</li>
 * </ul>
 */
public final class CrystalCaveZoneField {

    /** 群系最大水平直径（格）。 */
    public static final int MAX_DIAMETER = 64;
    /** 群系最小水平直径（格）。 */
    public static final int MIN_DIAMETER = 32;

    /** zone 纵向范围：高度 128 格。 */
    public static final int MIN_Y = 13;
    public static final int MAX_Y = 140;

    private static final int MAX_RADIUS = MAX_DIAMETER / 2;
    private static final int MIN_RADIUS = MIN_DIAMETER / 2;
    private static final int CELL = 64;
    /** 每个 64×64 cell 生成 zone 的概率；2.1.3.3 的 0.025 再降到 0.015。 */
    public static final float ZONE_CHANCE = 0.015F;
    private static final int CELL_MASK = CELL - 1;

    private static final ThreadLocal<Cache> CACHE = ThreadLocal.withInitial(Cache::new);
    private static final AtomicBoolean FIRST_HIT = new AtomicBoolean();

    private CrystalCaveZoneField() {
    }

    /** 第一个 zone 命中时返回 true；仅用于启动日志，不影响判定。 */
    public static boolean markFirstHit() {
        return FIRST_HIT.compareAndSet(false, true);
    }

    /**
     * quart 坐标是否落在富集洞穴 zone 内。
     *
     * <p>先判纵向范围；同一 quart 列在纵向范围内结果相同，所以按 (qx, qz) 缓存。</p>
     */
    public static boolean containsQuart(int quartX, int quartY, int quartZ) {
        int blockY = quartY << 2;
        if (blockY < MIN_Y || blockY > MAX_Y) {
            return false;
        }
        if (!WorldGenManaGate.isInstalled()) {
            return false;
        }
        long seed = WorldGenManaGate.seed();
        Cache cache = CACHE.get();
        if (cache.matches(seed, quartX, quartZ)) {
            return cache.inside;
        }
        boolean inside = containsXZ(seed, quartX << 2, quartZ << 2);
        cache.set(seed, quartX, quartZ, inside);
        return inside;
    }

    private static boolean containsXZ(long seed, int blockX, int blockZ) {
        int cellX = Math.floorDiv(blockX, CELL);
        int cellZ = Math.floorDiv(blockZ, CELL);
        for (int offsetX = -1; offsetX <= 1; offsetX++) {
            for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
                int cx = cellX + offsetX;
                int cz = cellZ + offsetZ;
                long hash = cellHash(seed, cx, cz);
                if (unit(hash) >= ZONE_CHANCE) {
                    continue;
                }
                hash = mix(hash);
                int centerX = cx * CELL + (int) (hash & CELL_MASK);
                hash = mix(hash);
                int centerZ = cz * CELL + (int) (hash & CELL_MASK);
                hash = mix(hash);
                int radius = MIN_RADIUS
                        + (int) ((hash >>> 8) % (MAX_RADIUS - MIN_RADIUS + 1));
                long dx = blockX - centerX;
                long dz = blockZ - centerZ;
                if (dx * dx + dz * dz <= (long) radius * radius) {
                    return true;
                }
            }
        }
        return false;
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

    private static final class Cache {
        private long seed;
        private int quartX;
        private int quartZ;
        private boolean inside;
        private boolean valid;

        boolean matches(long seed, int quartX, int quartZ) {
            return valid && this.seed == seed && this.quartX == quartX && this.quartZ == quartZ;
        }

        void set(long seed, int quartX, int quartZ, boolean inside) {
            this.seed = seed;
            this.quartX = quartX;
            this.quartZ = quartZ;
            this.inside = inside;
            this.valid = true;
        }
    }
}
