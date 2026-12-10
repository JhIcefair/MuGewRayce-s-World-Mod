package com.mugewrayce.sizeadjuster.worldgen;

import com.mugewrayce.sizeadjuster.magic.mana.ChunkManaMax;
import net.minecraft.world.level.Level;

/**
 * W28：富集洞穴的区块魔力闸门。
 *
 * <p>用户要求“区块魔力值 50000 以下的地方要尽可能少生成富集区”。群系本身是
 * multi-noise 三维群系，没法直接按区块魔力裁剪参数点；因此在
 * {@code MultiNoiseBiomeSource.getNoiseBiome} 返回时做一次区块级过滤：</p>
 *
 * <ul>
 *   <li>{@code >= 50000}：保留 {@code crystal_rich_cave}；</li>
 *   <li>{@code < 50000}：把该区块的富集群系替换成 {@code lush_caves}，同时特征也不会在该区块执行，
 *       所以低魔力区既没有群系雾效，也没有水晶簇。</li>
 * </ul>
 *
 * <p>魔力值必须和探测器 / 特征使用同一套计算：{@link ChunkManaMax#maxForSeed}，维度固定为主世界。
 * 种子在 {@code ServerLevelEvents.LOAD} 时装入；未装入时闸门放行（不改变原版行为），避免世界生成
 * 早期 / 其它维度误伤。</p>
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
