package com.mugewrayce.sizeadjuster.magic.proficiency;

import com.mugewrayce.sizeadjuster.util.PlayerRoles;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 玩家魔法熟练度的结算入口（W25）。
 *
 * <p>只负责“何时加多少 + 档位提示 + 平加 / 减耗查询”；数值存取在
 * {@link ProficiencyStore}。规则见交接单 §2.6.2：</p>
 *
 * <ul>
 *   <li>点式快速 +1 / 蓄力 +2；单发线式 +1；点式 / 单发命中每次 +3，另 3% 再 +7；</li>
 *   <li>持续线式 +1，每维持满 5 秒 +3，不足 5 秒断开再 +1；命中每目标一次 +5，另 1% 再 +10；</li>
 *   <li>魔法阵 / 技能 / 起源魔法 +10，另 5% 再 +15；</li>
 *   <li>以上每个模式各自一个池，规则相同也不合并；</li>
 *   <li>icefair 不累计（{@link ProficiencyStore#add} 直接跳过），快照显示 ∞。</li>
 * </ul>
 *
 * <p><b>平加按原结算单位直接相加</b>：原来每 tick 结算的就每 tick 加 flat，原来每秒结算的就每秒加 flat，
 * 不做 {@code /20} 换算。</p>
 */
public final class ProficiencyService {

    /** 一次施法内“持续线式已命中目标”的去重表：castId + targetId。 */
    private static final Map<UUID, Set<Long>> SUSTAINED_HITS = new HashMap<>();

    private ProficiencyService() {
    }

    /** 是否 icefair（不累计、快照显示 ∞）。 */
    public static boolean isInfinity(Player player) {
        return player != null && PlayerRoles.isIcefair(PlayerRoles.getRole(player));
    }

    /** 当前池档位的攻击 / 治疗平加；icefair 不做加成。 */
    public static int flatBonus(Player player, ProficiencyPool pool) {
        if (player == null || pool == null || isInfinity(player)) {
            return 0;
        }
        return ProficiencyTier.forValue(ProficiencyStore.get(player.getUUID(), pool)).flatBonus();
    }

    /** 按该池档位缩减耗魔（{@code ceil(cost*(1-pct))}）；icefair 不减免。 */
    public static int adjustCost(Player player, ProficiencyPool pool, int cost) {
        if (player == null || pool == null || cost <= 0 || isInfinity(player)) {
            return cost;
        }
        return ProficiencyTier.forValue(ProficiencyStore.get(player.getUUID(), pool)).reduceCost(cost);
    }

    /** 加熟练度；跨档时 action bar 提示一次（一次加点跨多档也只提示一次）。 */
    public static void add(ServerPlayer player, ProficiencyPool pool, int amount) {
        if (player == null || pool == null || amount <= 0 || isInfinity(player)) {
            return;
        }
        UUID uuid = player.getUUID();
        int before = ProficiencyStore.get(uuid, pool);
        int after = ProficiencyStore.add(uuid, pool, amount);
        if (ProficiencyTier.forValue(after).level() > ProficiencyTier.forValue(before).level()) {
            player.sendSystemMessage(
                    Component.translatable("message.mugewrayce-mod.proficiency_level_up"), true);
        }
    }

    /** 魔法阵 / 技能 / 起源魔法的一次成功施放：+10，另 5% 概率再 +15（合并成一次加点）。 */
    public static void onCast(ServerPlayer player, ProficiencyPool pool) {
        if (player == null || pool == null || isInfinity(player)) {
            return;
        }
        int amount = 10;
        if (player.getRandom().nextFloat() < 0.05F) {
            amount += 15;
        }
        add(player, pool, amount);
    }

    /**
     * 魔法弹命中生物后的熟练度结算（服务端）。
     *
     * <p>点式 / 单发线式：每次命中 +3，另 3% 再 +7。持续线式：同一目标一次施法只算一次
     * （+5，另 1% 再 +10），不会每 tick 刷。</p>
     */
    public static void onBoltHit(Entity ownerEntity, LivingEntity target,
                                 ProficiencyPool pool, int castId) {
        if (!(ownerEntity instanceof ServerPlayer player) || target == null
                || pool == null || isInfinity(player)) {
            return;
        }
        if (pool == ProficiencyPool.LINE_SUSTAINED) {
            if (markSustainedHit(player, castId, target)) {
                int amount = 5;
                if (player.getRandom().nextFloat() < 0.01F) {
                    amount += 10;
                }
                add(player, pool, amount);
            }
            return;
        }
        int amount = 3;
        if (player.getRandom().nextFloat() < 0.03F) {
            amount += 7;
        }
        add(player, pool, amount);
    }

    /** 持续线式开始新一轮施法前清掉上一轮的去重表。 */
    public static void beginSustained(ServerPlayer player) {
        if (player != null) {
            SUSTAINED_HITS.remove(player.getUUID());
        }
    }

    /** 断开连接时清理去重表。 */
    public static void clearPlayer(UUID playerId) {
        if (playerId != null) {
            SUSTAINED_HITS.remove(playerId);
        }
    }

    /** 五个池的累计值快照（顺序同 {@link ProficiencyPool#values()}）。 */
    public static int[] snapshot(ServerPlayer player) {
        return player == null ? new int[ProficiencyPool.values().length]
                : ProficiencyStore.snapshot(player.getUUID());
    }

    private static boolean markSustainedHit(ServerPlayer player, int castId, LivingEntity target) {
        long key = ((long) castId << 32) | (target.getId() & 0xFFFFFFFFL);
        Set<Long> hits = SUSTAINED_HITS.computeIfAbsent(player.getUUID(), key0 -> new HashSet<>());
        return hits.add(key);
    }
}
