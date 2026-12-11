package com.mugewrayce.sizeadjuster.worldgen;

import com.mugewrayce.sizeadjuster.magic.mana.ChunkManaMax;
import net.minecraft.world.level.Level;

/**
 * W28/W32/W35：富集洞穴的区块魔力闸门。
 *
 * <p>W35 起富集区分两档，闸门本身只负责提供“区块最大魔力值”这个纯函数值：</p>
 *
 * <ul>
 *   <li>{@code >= 50000}：高魔力富集区（大尺寸、洞穴覆盖式生成）；</li>
 *   <li>{@code 10000 ~ 49999}：低魔力富集区（小尺寸、按魔力分档概率、不强制洞穴）；</li>
 *   <li>{@code < 10000}：不生成任何富集区。</li>
 * </ul>
 *
 * <p>分档与概率由 {@link CrystalCaveZoneField} 统一判定；本类保留 {@link #isHighMana} 供需要
 * “是否高魔力”的调用方使用，并新增按方块坐标取最大魔力的入口。</p>
 *
 * <p>魔力值必须和探测器 / 特征使用同一套计算：{@link ChunkManaMax#maxForSeed}，维度固定为主世界。
 * 种子由 {@code WorldGenSeedMixin} 在 {@code MinecraftServer.createLevels()} 之前装入；未装入时
 * 闸门放行（不改变原版行为），避免世界生成早期 / 其它维度误伤。</p>
 *
 * <p>世界生成跑在 worker 线程，每个线程用 {@link ThreadLocal} 缓存“上一个区块”的结果，
 * 避免每个 quart 都重算一次哈希。</p>
 */
public final class WorldGenManaGate {

    /** 区块最大魔力值达到该值才允许富集群系存在。 */
    public static final int THRESHOLD = 50000;

    private static volatile boolean installed;
    private static volatile long seed;

    private static final ThreadLocal<Cache> CACHE = ThreadLocal.withInitial(Cache::new);

    private WorldGenManaGate() {
    }

    /** 服务器主世界加载时装入种子；重复调用会覆盖（换世界 / 重进存档）。 */
    public static void install(long worldSeed) {
        seed = worldSeed;
        installed = true;
        com.mugewrayce.sizeadjuster.SizeAdjusterMod.LOGGER.info(
                "富集洞穴魔力闸门：主世界种子已装入，阈值 {}", THRESHOLD);
    }

    /** 停服 / 换世界时关闭闸门。 */
    public static void uninstall() {
        installed = false;
    }

    public static boolean isInstalled() {
        return installed;
    }

    /** 当前主世界种子；未安装时返回 0（调用方应先查 {@link #isInstalled()}）。 */
    public static long seed() {
        return seed;
    }

    /**
     * 该区块是否允许富集群系存在。
     *
     * <p>闸门未安装时返回 {@code true}（不改变原版世界生成），这是唯一的“放行”分支。</p>
     */
    public static boolean isHighMana(int chunkX, int chunkZ) {
        if (!installed) {
            return true;
        }
        long currentSeed = seed;
        Cache cache = CACHE.get();
        if (cache.matches(currentSeed, chunkX, chunkZ)) {
            return cache.high;
        }
        boolean high = ChunkManaMax.maxForSeed(currentSeed, Level.OVERWORLD, chunkX, chunkZ) >= THRESHOLD;
        cache.set(currentSeed, chunkX, chunkZ, high);
        return high;
    }

    /**
     * W35：按方块坐标取所在区块的最大魔力值（主世界）。
     *
     * <p>世界生成跑在 worker 线程，不能走 {@code ChunkManaMax#maxFor} 的 HashMap 缓存，这里直接
     * 用纯函数 {@link ChunkManaMax#maxForSeed}。闸门未安装时返回 {@link ChunkManaMax#MAX_VALUE}，
     * 让调用方保持“无闸门 = 不改变原版”的语义；区域场在调用前会先检查 {@link #isInstalled()}。</p>
     */
    public static int maxManaAt(int blockX, int blockZ) {
        if (!installed) {
            return ChunkManaMax.MAX_VALUE;
        }
        return ChunkManaMax.maxForSeed(seed, Level.OVERWORLD, blockX >> 4, blockZ >> 4);
    }

    /** W35：该方块所在区块是否属于高魔力（{@code >= 50000}）。 */
    public static boolean isHighManaAt(int blockX, int blockZ) {
        return maxManaAt(blockX, blockZ) >= THRESHOLD;
    }

    /** 每线程只缓存一个区块；世界生成时同一线程通常连续处理同一区块的 quart。 */
    private static final class Cache {
        private long seed;
        private int chunkX;
        private int chunkZ;
        private boolean high;
        private boolean valid;

        boolean matches(long seed, int chunkX, int chunkZ) {
            return valid && this.seed == seed && this.chunkX == chunkX && this.chunkZ == chunkZ;
        }

        void set(long seed, int chunkX, int chunkZ, boolean high) {
            this.seed = seed;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.high = high;
            this.valid = true;
        }
    }
}
