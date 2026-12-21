package com.mugewrayce.sizeadjuster.magic.cast;

import com.mugewrayce.sizeadjuster.magic.MagicNumbers;
import com.mugewrayce.sizeadjuster.magic.mana.CrystalSupply;
import com.mugewrayce.sizeadjuster.magic.mana.ManaPosition;
import com.mugewrayce.sizeadjuster.magic.mana.ManaStorage;
import com.mugewrayce.sizeadjuster.magic.mana.ManaTicker;
import com.mugewrayce.sizeadjuster.magic.proficiency.ProficiencyPool;
import com.mugewrayce.sizeadjuster.magic.proficiency.ProficiencyService;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 时间暂停的区域注册表（W14b，草案 §6.4 / 交接单 §2.4；W19/W20 补层）。
 *
 * <p>W20 起按 {@code /tick freeze} 的“覆盖面清单”补齐，但<b>仍只冻结受影响区块、不冻昼夜</b>：
 * 区域内的实体 tick（含 TNT / 落沙 / 矿车，经 {@code TickRateManager#isEntityFrozen}）、
 * 方块实体、随机刻与降水、方块 / 流体计划刻（延后而非丢弃）、方块事件（活塞 / 音符盒）、
 * 雷暴与自然生成都停；使用者本人永远不冻结，移动超过 0.5 格立即结束；
 * 启动按受影响区块每块 5 点、之后每块每秒 1 点；某区块不足时摊到其他受影响区块，
 * 仍不足则用开启自动供能的魔法水晶兜底，再不够立即结束并提示。</p>
 *
 * <p><b>昼夜（世界时钟）不冻结</b>：26.1 的 {@code WorldClock} 是维度级全局值
 * （{@code ServerClockManager} 全服一份），不能按区块冻结；因此本魔法只让“区域 tick 静止”，
 * {@code /time query gametime} 继续增长。若以后要连昼夜一起停，需要另开一个明确开关。</p>
 *
 * <p>{@link #TIME_PAUSE_ENABLED} 是总开关；{@link #TIME_PAUSE_FREEZE_BLOCKS}
 * 关闭时退化为“只冻结实体”；{@link #TIME_PAUSE_FREEZE_PLAYERS} 默认关闭
 * （服务端强拉其他玩家会橡皮筋，草案与实现口径差异见 W14 交接单 §2.10 E）。</p>
 *
 * <p>W20 性能：每个维度维护一份已打包的冻结区块 {@link LongOpenHashSet}，
 * 热路径（每实体 / 每计划刻 / 每方块实体）只做一次 hash 查询，不再 new ChunkPos 或遍历 zone。</p>
 */
public final class TimePauseZone {

    public static final boolean TIME_PAUSE_ENABLED = true;
    public static final boolean TIME_PAUSE_FREEZE_BLOCKS = true;
    public static final boolean TIME_PAUSE_FREEZE_PLAYERS = false;

    /** 使用者允许的位移容差（格）；超过即失效。 */
    private static final double OWNER_MOVE_TOLERANCE = 0.5D;

    /** 维度 → 活动区域。 */
    private static final Map<ResourceKey<Level>, List<Zone>> ZONES = new HashMap<>();

    /** 维度 → 已打包的冻结区块（{@code ChunkPos.pack}），由 {@link #rebuildFrozenChunks()} 重建。 */
    private static final Map<ResourceKey<Level>, LongOpenHashSet> FROZEN_CHUNKS = new HashMap<>();

    /** 被冻结玩家的回拉位置（仅 TIME_PAUSE_FREEZE_PLAYERS 打开时使用）。 */
    private static final Map<UUID, Vec3> FROZEN_PLAYER_POSITIONS = new HashMap<>();

    /** W19：{@code LevelTicks} → 所属维度（身份表缓存，避免每个计划刻都扫全部维度）。 */
    private static final Map<LevelTicks<?>, ServerLevel> TICK_OWNERS = new IdentityHashMap<>();

    /** W19：当前服务端（{@link #tick(MinecraftServer)} 里更新，供计划刻 mixin 反查维度）。 */
    private static MinecraftServer currentServer;

    private TimePauseZone() {
    }

    /** 启动区域；从受影响的区块扣 5×区块 的启动耗魔。 */
    public static boolean start(ServerLevel level, ServerPlayer owner, int range, List<String> excluded) {
        if (!TIME_PAUSE_ENABLED) {
            return false;
        }
        int side = Math.max(1, Math.min(7, range));
        List<ChunkPos> chunks = chunksFor(owner, side);
        int total = ProficiencyService.adjustCost(owner, ProficiencyPool.SKILL,
                MagicNumbers.timePauseStartCost(chunks.size()));
        if (!charge(level, owner, chunks, total, MagicNumbers.MANA_TIME_PAUSE_PER_CHUNK)) {
            return false;
        }
        end(owner.getUUID());
        Zone zone = new Zone(owner.getUUID(),
                owner.chunkPosition().x() - (side - 1) / 2,
                owner.chunkPosition().z() - (side - 1) / 2,
                owner.chunkPosition().x() - (side - 1) / 2 + side - 1,
                owner.chunkPosition().z() - (side - 1) / 2 + side - 1,
                owner.position(), chunks);
        applyExcluded(zone, excluded);
        ZONES.computeIfAbsent(level.dimension(), key -> new ArrayList<>()).add(zone);
        rebuildFrozenChunks();
        return true;
    }

    /** 受影响区块：以使用者所在区块为中心、边长为 {@code side} 的方形。 */
    private static List<ChunkPos> chunksFor(ServerPlayer owner, int side) {
        int startX = owner.chunkPosition().x() - (side - 1) / 2;
        int startZ = owner.chunkPosition().z() - (side - 1) / 2;
        List<ChunkPos> chunks = new ArrayList<>(side * side);
        for (int x = startX; x < startX + side; x++) {
            for (int z = startZ; z < startZ + side; z++) {
                chunks.add(new ChunkPos(x, z));
            }
        }
        return chunks;
    }

    /** 服务器每 tick：检查使用者、位移、每秒魔力。 */
    public static void tick(MinecraftServer server) {
        currentServer = server;
        if (ZONES.isEmpty()) {
            if (!TICK_OWNERS.isEmpty()) {
                TICK_OWNERS.clear();
            }
            if (!FROZEN_CHUNKS.isEmpty()) {
                FROZEN_CHUNKS.clear();
            }
            return;
        }
        boolean removed = false;
        Iterator<Map.Entry<ResourceKey<Level>, List<Zone>>> entries = ZONES.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<ResourceKey<Level>, List<Zone>> entry = entries.next();
            ServerLevel level = server.getLevel(entry.getKey());
            if (level == null) {
                continue;
            }
            Iterator<Zone> iterator = entry.getValue().iterator();
            while (iterator.hasNext()) {
                Zone zone = iterator.next();
                ServerPlayer owner = level.getServer().getPlayerList().getPlayer(zone.owner);
                if (owner == null || owner.isRemoved() || !owner.isAlive()
                        || owner.level() != level
                        || owner.position().distanceToSqr(zone.anchor) > OWNER_MOVE_TOLERANCE * OWNER_MOVE_TOLERANCE) {
                    iterator.remove();
                    removed = true;
                    continue;
                }
                zone.ticks++;
                if (zone.ticks % 20 == 0) {
                    int total = ProficiencyService.adjustCost(owner, ProficiencyPool.SKILL,
                            MagicNumbers.MANA_TIME_PAUSE_PER_SECOND * zone.chunks.size());
                    if (!charge(level, owner, zone.chunks, total,
                            MagicNumbers.MANA_TIME_PAUSE_PER_SECOND)) {
                        owner.sendSystemMessage(Component.translatable(
                                "message.mugewrayce-mod.mana_insufficient"), true);
                        iterator.remove();
                        removed = true;
                        continue;
                    }
                }
                if (TIME_PAUSE_FREEZE_PLAYERS) {
                    freezePlayers(level, zone);
                }
            }
            if (entry.getValue().isEmpty()) {
                entries.remove();
            }
        }
        if (removed) {
            rebuildFrozenChunks();
        }
    }

    private static void freezePlayers(ServerLevel level, Zone zone) {
        for (ServerPlayer player : level.players()) {
            if (player.getUUID().equals(zone.owner) || isExcluded(zone, player)) {
                FROZEN_PLAYER_POSITIONS.remove(player.getUUID());
                continue;
            }
            if (!zone.contains(entityChunkKey(player))) {
                FROZEN_PLAYER_POSITIONS.remove(player.getUUID());
                continue;
            }
            Vec3 frozen = FROZEN_PLAYER_POSITIONS.computeIfAbsent(player.getUUID(), id -> player.position());
            player.setDeltaMovement(Vec3.ZERO);
            if (player.position().distanceToSqr(frozen) > 1.0E-4D) {
                player.teleportTo(frozen.x, frozen.y, frozen.z);
            }
            player.syncVelocity = true;
        }
    }

    // ------------------------------------------------------------------
    // 冻结判定（热路径：全程只做 hash 查询，不分配对象）
    // ------------------------------------------------------------------

    /** 实体是否被冻结（实体 tick / {@code TickRateManager} mixin 用）。 */
    public static boolean isFrozen(Level level, Entity entity) {
        if (!TIME_PAUSE_ENABLED || entity == null) {
            return false;
        }
        List<Zone> zones = ZONES.get(level.dimension());
        if (zones == null || zones.isEmpty()) {
            return false;
        }
        LongOpenHashSet frozen = FROZEN_CHUNKS.get(level.dimension());
        long chunkKey = entityChunkKey(entity);
        if (frozen == null || !frozen.contains(chunkKey)) {
            return false;
        }
        for (Zone zone : zones) {
            if (!zone.contains(chunkKey)) {
                continue;
            }
            if (entity.getUUID().equals(zone.owner) || isExcluded(zone, entity)) {
                continue;
            }
            if (entity instanceof Player && !TIME_PAUSE_FREEZE_PLAYERS) {
                continue; // 默认不强拉其他玩家
            }
            return true;
        }
        return false;
    }

    /** 方块/区块是否在冻结区域（方块实体、随机刻、计划刻、方块事件、雷暴、自然生成 mixin 用）。 */
    public static boolean isFrozen(Level level, BlockPos pos) {
        if (!TIME_PAUSE_ENABLED || !TIME_PAUSE_FREEZE_BLOCKS || pos == null) {
            return false;
        }
        LongOpenHashSet frozen = FROZEN_CHUNKS.get(level.dimension());
        return frozen != null && frozen.contains(ChunkPos.pack(pos));
    }

    public static boolean isFrozen(Level level, ChunkPos chunk) {
        if (!TIME_PAUSE_ENABLED || !TIME_PAUSE_FREEZE_BLOCKS || chunk == null) {
            return false;
        }
        LongOpenHashSet frozen = FROZEN_CHUNKS.get(level.dimension());
        return frozen != null && frozen.contains(chunk.pack());
    }

    public static void clearPlayer(UUID playerId) {
        boolean changed = false;
        for (List<Zone> zones : ZONES.values()) {
            changed |= zones.removeIf(zone -> zone.owner.equals(playerId));
        }
        FROZEN_PLAYER_POSITIONS.remove(playerId);
        if (changed) {
            rebuildFrozenChunks();
        }
    }

    /** 结束该使用者的全部区域（重新施放 / 松手时调用；W17 改为 public）。 */
    public static void end(UUID owner) {
        clearPlayer(owner);
    }

    /** 该使用者当前是否有活动区域（W17：长按右键的逻辑判断）。 */
    public static boolean isActive(UUID owner) {
        if (owner == null) {
            return false;
        }
        for (List<Zone> zones : ZONES.values()) {
            for (Zone zone : zones) {
                if (zone.owner.equals(owner)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static void clearAll() {
        ZONES.clear();
        FROZEN_CHUNKS.clear();
        FROZEN_PLAYER_POSITIONS.clear();
        TICK_OWNERS.clear();
        currentServer = null;
    }

    /** 由 {@link #ZONES} 重建每维度的冻结区块集合（多 zone 重叠取并集）。 */
    private static void rebuildFrozenChunks() {
        FROZEN_CHUNKS.clear();
        for (Map.Entry<ResourceKey<Level>, List<Zone>> entry : ZONES.entrySet()) {
            LongOpenHashSet set = new LongOpenHashSet();
            for (Zone zone : entry.getValue()) {
                for (ChunkPos chunk : zone.chunks) {
                    set.add(chunk.pack());
                }
            }
            if (!set.isEmpty()) {
                FROZEN_CHUNKS.put(entry.getKey(), set);
            }
        }
    }

    /** 实体所在区块的打包 key（不 new ChunkPos）。 */
    private static long entityChunkKey(Entity entity) {
        return ChunkPos.pack(SectionPos.blockToSectionCoord(entity.getX()),
                SectionPos.blockToSectionCoord(entity.getZ()));
    }

    // ------------------------------------------------------------------
    // W19：方块 / 流体计划刻（LevelTicks）
    // ------------------------------------------------------------------

    /**
     * 计划刻所属维度；缓存未命中时在当前服务端的各维度里比
     * {@code getBlockTicks()} / {@code getFluidTicks()}。
     */
    public static ServerLevel levelOf(LevelTicks<?> ticks) {
        if (ticks == null) {
            return null;
        }
        ServerLevel cached = TICK_OWNERS.get(ticks);
        if (cached != null) {
            return cached;
        }
        MinecraftServer server = currentServer;
        if (server == null) {
            return null;
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getBlockTicks() == ticks || level.getFluidTicks() == ticks) {
                TICK_OWNERS.put(ticks, level);
                return level;
            }
        }
        return null;
    }

    /**
     * W19：这条计划刻是否需要延后；需要时返回它所在的维度，否则 {@code null}。
     *
     * <p>无区域时在首行就返回（热路径）；只有冻结区块内的计划刻才会重排。</p>
     */
    public static ServerLevel levelIfTickFrozen(LevelTicks<?> ticks, BlockPos pos) {
        if (!TIME_PAUSE_ENABLED || !TIME_PAUSE_FREEZE_BLOCKS
                || FROZEN_CHUNKS.isEmpty() || ticks == null || pos == null) {
            return null;
        }
        ServerLevel level = levelOf(ticks);
        if (level == null) {
            return null;
        }
        return isFrozen(level, pos) ? level : null;
    }

    /**
     * W36：从受影响区块按每区块上限扣一笔总额。
     *
     * <p>先按 {@code chunks} 顺序尽量扣（每区块最多 {@code perChunkCap}），不足的差额由
     * 自动供能水晶支付；两者都不够时返回 false，且已经预检过，不会产生半扣状态。</p>
     */
    private static boolean charge(ServerLevel level, ServerPlayer owner, List<ChunkPos> chunks,
                                  int total, int perChunkCap) {
        if (total <= 0 || CrystalSupply.hasEternal(owner)) {
            return true;
        }
        int[] paid = new int[chunks.size()];
        int remaining = total;
        // 第一轮：每个受影响区块先承担自己的份额（启动 5 / 维持 1）。
        for (int i = 0; i < chunks.size() && remaining > 0; i++) {
            int available = ManaStorage.get(level, chunks.get(i));
            int pay = Math.min(remaining, Math.min(perChunkCap, available));
            if (pay > 0) {
                paid[i] = pay;
                remaining -= pay;
            }
        }
        // 第二轮：某个区块不足时，把剩余额度摊到其他还有魔力的受影响区块。
        for (int i = 0; i < chunks.size() && remaining > 0; i++) {
            int available = ManaStorage.get(level, chunks.get(i)) - paid[i];
            if (available <= 0) {
                continue;
            }
            int pay = Math.min(remaining, available);
            paid[i] += pay;
            remaining -= pay;
        }
        int deficit = remaining;
        CrystalSupply.Supply crystal = null;
        if (deficit > 0) {
            crystal = CrystalSupply.findAuto(owner);
            if (crystal == null || crystal.data().mana() < deficit) {
                return false;
            }
        }
        for (int i = 0; i < chunks.size(); i++) {
            if (paid[i] > 0 && !ManaStorage.consume(level, chunks.get(i), paid[i])) {
                refund(level, chunks, paid, i);
                return false;
            }
        }
        if (deficit > 0) {
            boolean paidByCrystal = CrystalSupply.pay(owner, crystal, deficit,
                    owner.chunkPosition(), ManaPosition.localX(owner.getX()),
                    ManaPosition.localZ(owner.getZ()));
            if (!paidByCrystal) {
                refund(level, chunks, paid, chunks.size());
                return false;
            }
        }
        List<ChunkPos> consumed = new ArrayList<>();
        List<Integer> amounts = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            if (paid[i] > 0) {
                consumed.add(chunks.get(i));
                amounts.add(paid[i]);
            }
        }
        if (!consumed.isEmpty()) {
            int[] values = new int[amounts.size()];
            for (int i = 0; i < values.length; i++) {
                values[i] = amounts.get(i);
            }
            ManaTicker.recordConsumption(level, chunks, consumed, values);
        }
        return true;
    }

    private static void refund(ServerLevel level, List<ChunkPos> chunks, int[] paid, int limit) {
        for (int i = 0; i < limit; i++) {
            if (paid[i] > 0) {
                ManaStorage.addChunk(level, chunks.get(i), paid[i]);
            }
        }
    }

    private static boolean isExcluded(Zone zone, Entity entity) {        if (zone.excludedEntities.contains(entity.getUUID())) {
            return true;
        }
        if (zone.excludedTypes.isEmpty()) {
            return false;
        }
        String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        return zone.excludedTypes.contains(typeId);
    }

    /** 从 magic_book_data.excluded 解析 entity:<uuid> / type:<id>。 */
    private static void applyExcluded(Zone zone, List<String> excluded) {
        if (excluded == null) {
            return;
        }
        for (String raw : excluded) {
            if (raw == null) {
                continue;
            }
            if (raw.startsWith("entity:")) {
                try {
                    zone.excludedEntities.add(UUID.fromString(raw.substring(7)));
                } catch (IllegalArgumentException ignored) {
                    // 非法 UUID 忽略
                }
            } else if (raw.startsWith("type:") && raw.length() > 5) {
                zone.excludedTypes.add(raw.substring(5));
            }
        }
    }

    private static final class Zone {
        private final UUID owner;
        private final int minChunkX;
        private final int minChunkZ;
        private final int maxChunkX;
        private final int maxChunkZ;
        private final Vec3 anchor;
        private final List<ChunkPos> chunks;
        private final Set<UUID> excludedEntities = new HashSet<>();
        private final Set<String> excludedTypes = new HashSet<>();
        private int ticks;

        private Zone(UUID owner, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ,
                     Vec3 anchor, List<ChunkPos> chunks) {
            this.owner = owner;
            this.minChunkX = minChunkX;
            this.minChunkZ = minChunkZ;
            this.maxChunkX = maxChunkX;
            this.maxChunkZ = maxChunkZ;
            this.anchor = anchor;
            this.chunks = List.copyOf(chunks);
        }

        private boolean contains(ChunkPos chunk) {
            return chunk.x() >= minChunkX && chunk.x() <= maxChunkX
                    && chunk.z() >= minChunkZ && chunk.z() <= maxChunkZ;
        }

        /** 打包区块 key（{@code ChunkPos.pack}）是否落在本区域内。 */
        private boolean contains(long packedChunk) {
            int x = ChunkPos.getX(packedChunk);
            int z = ChunkPos.getZ(packedChunk);
            return x >= minChunkX && x <= maxChunkX && z >= minChunkZ && z <= maxChunkZ;
        }
    }
}
