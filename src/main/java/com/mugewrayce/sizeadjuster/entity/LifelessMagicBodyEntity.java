package com.mugewrayce.sizeadjuster.entity;

import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.magic.MagicPalette;
import com.mugewrayce.sizeadjuster.magic.cast.StaffCaster;
import com.mugewrayce.sizeadjuster.magic.exam.ExamAttack;
import com.mugewrayce.sizeadjuster.magic.mana.ManaService;
import com.mugewrayce.sizeadjuster.util.PlayerRoles;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.Prediction;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

/**
 * 没有生命的魔法体（W08 内容层 → W13 生成/击杀数值 → W24 战斗行为）。
 *
 * <p>共同规则见 {@link AbstractMagicBodyEntity}：只受魔法伤害、物理投射物穿透。
 * W13 补：</p>
 * <ul>
 *   <li>生命分档 <b>50 / 80</b>：{@code createAttributes} 是类型级的，不能按次变化，
 *       所以由生成方（{@link MagicBodySpawner}）在 spawn 后调 {@link #applyHealthTier}；</li>
 *   <li>击杀：<b>20 经验</b>（{@code xpReward}；注意 {@code LivingEntity#getExperienceReward} 是
 *       {@code final}，不能用 override）+ 向所在区块<b>释放 800 魔力</b>；</li>
 *   <li>尺寸 0.5x~1.5x 仍由构造函数随机（W08 已有）。</li>
 * </ul>
 *
 * <p>W25：施法权重改为 <b>点式 70% / 单发线式 20% / 持续线式 3% / 攻击魔法阵 7%</b>
 * （W24 的 45/25/10/20 作废）；受击结算成功后 <b>25%</b> 概率进入 3 秒防御（并生成可见防御阵），
 * 防御期间除 {@code /kill} 一类的强制处决外完全免伤。</p>
 *
 * <p>W26：战斗行为改为 <b>先到位、再攻击</b>（{@link LifelessCombatGoal} 的状态机
 * SEEK → MOVE → SETTLE → WAIT → CAST）；站定后目标移动超过 10 格、或视线被遮挡才换位，施法前必须停下且
 * 水平速度接近 0；被攻击时在 25% 防御 roll 之外 <b>必定</b>插入一次 DODGE 换位
 * （防御阵与移动可以同时存在）；有目标时占住 MOVE，不再触发 {@code RandomStrollGoal}
 * 的闲逛。W24 的 {@code MeleeAttackGoal} 已删除（避免边跑边挥击）。</p>
 */
public class LifelessMagicBodyEntity extends AbstractMagicBodyEntity {

    /** 低档（区块魔力 ≤10000）生命值。 */
    public static final int MAX_HEALTH_LOW = 50;
    /** 高档（区块魔力 >10000）生命值。 */
    public static final int MAX_HEALTH_HIGH = 80;
    /** 击杀经验。 */
    public static final int EXPERIENCE_REWARD = 20;
    /** 击杀时向所在区块释放的魔力。 */
    public static final int KILL_MANA_RELEASE = 800;

    /** W19：自发魔法攻击的射程（格）。 */
    private static final double CAST_RANGE = 16.0D;
    /** W19：两次施法的间隔（tick，3 秒）。 */
    private static final int CAST_INTERVAL_TICKS = 60;

    /** W25：四种模式的累计权重（点式 70% / 单发线式 20% / 持续线式 3% / 攻击阵 7%）。 */
    private static final float MODE_POINT_CHANCE = 0.70F;
    private static final float MODE_LINE_SINGLE_CHANCE = 0.20F;
    private static final float MODE_LINE_SUSTAINED_CHANCE = 0.03F;

    /** W24：点式伤害（沿用原 4.0）。 */
    private static final float POINT_DAMAGE = 4.0F;
    /** W24：单发线式 3 发小散射，每发 2.0（合计 6.0）。 */
    private static final int LINE_SINGLE_ORBS = 3;
    private static final float LINE_SINGLE_ORB_DAMAGE = 2.0F;
    /** W24：持续线式每 tick 0.4、共 20 tick（合计 8.0）。 */
    private static final float LINE_SUSTAINED_DAMAGE = 0.4F;
    private static final int LINE_SUSTAINED_TICKS = 20;
    /** W24：攻击魔法阵每秒 2.0、持续 3 秒（合计 6.0）。 */
    private static final float FORMATION_DAMAGE = 2.0F;
    /**
     * W24：攻击阵保留 tick。60 tick 的作用期（第 20/40/60 tick 各结算一次）；
     * 多留 1 tick，避免第 3 次每秒伤害正好赶上移除。
     */
    private static final int FORMATION_PERSIST_TICKS = 61;
    private static final float FORMATION_SIZE = 3.0F;
    /** W24：受击 25% 进入 3 秒防御。 */
    private static final float DEFENSE_CHANCE = 0.25F;
    private static final int DEFENSE_TICKS = 60;

    /** W19：普通魔法水晶掉落率（固定 1 个，不吃抢夺）。 */
    private static final float CRYSTAL_DROP_CHANCE = 0.10F;

    /** W24：防御剩余 tick（运行期，不存档）。 */
    private int defenseTicks;

    /** W26：受击躲避信号（运行期，不存档；由 combat goal 每 tick 取走一次）。 */
    private int dodgeSignal;

    public LifelessMagicBodyEntity(EntityType<? extends LifelessMagicBodyEntity> type, Level level) {
        super(type, level);
        double scale = 0.5 + this.random.nextDouble();
        var scaleAttribute = this.getAttribute(Attributes.SCALE);
        if (scaleAttribute != null) {
            scaleAttribute.setBaseValue(scale);
        }
        this.xpReward = EXPERIENCE_REWARD;
    }

    /** 基础属性仍给 20（类型级默认），实际生命由生成方按档设置为 50 / 80。 */
    public static AttributeSupplier.Builder createAttributes() {
        return Monster.createMonsterAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.25)
                .add(Attributes.ATTACK_DAMAGE, 3.0)
                .add(Attributes.FOLLOW_RANGE, 50.0)
                .add(Attributes.SCALE, 1.0);
    }

    /** 生成后按档设置最大生命并回满。 */
    public void applyHealthTier(int maxHealth) {
        var healthAttribute = this.getAttribute(Attributes.MAX_HEALTH);
        if (healthAttribute != null) {
            healthAttribute.setBaseValue(maxHealth);
        }
        this.setHealth(maxHealth);
    }

    /** 击杀：向所在区块释放 800 魔力（掉落只有 20 经验，不掉物品）。 */
    @Override
    public void die(DamageSource source) {
        if (this.level() instanceof ServerLevel server) {
            ManaService.add(server, this.blockPosition(), KILL_MANA_RELEASE);
        }
        super.die(source);
    }

    /**
     * W19：额外掉落 1 个普通魔法水晶，概率 10%。
     *
     * <p>显式忽略 {@code hitByPlayer}：<b>抢夺不增加数量</b>；只掉 1 个，不走 loot table。</p>
     */
    @Override
    protected void dropCustomDeathLoot(ServerLevel level, DamageSource source, boolean hitByPlayer) {
        super.dropCustomDeathLoot(level, source, hitByPlayer);
        if (this.random.nextFloat() < CRYSTAL_DROP_CHANCE) {
            this.drop(new ItemStack(MagicItems.magicCrystal), false, Prediction.SERVER_ONLY);
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (!this.level().isClientSide() && this.defenseTicks > 0) {
            this.defenseTicks--;
        }
    }

    /**
     * W24：受击结算。
     *
     * <p>防御 3 秒内（且不是强制处决）完全免伤；否则正常受伤，并在仍存活时按 25% 概率进入防御：
     * 接下来 3 秒免伤，并在视线前生成一面可见的防御魔法阵。防御阵本身只做视觉 / 投射物拦截，
     * 不依赖玩家专用的 {@code ACTIVE_DEFENSE}。</p>
     */
    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        if (this.defenseTicks > 0 && !PlayerRoles.isForcedKill(source)) {
            return false;
        }
        boolean hurt = super.hurtServer(level, source, amount);
        if (hurt && this.isAlive()) {
            if (this.defenseTicks <= 0 && this.random.nextFloat() < DEFENSE_CHANCE) {
                this.defenseTicks = DEFENSE_TICKS;
                this.spawnDefenseFormation(level);
            }
            // W26：防御 roll 之外必定躲避一次 —— 防御阵照旧生成，移动与防御可同时进行
            this.dodgeSignal = 1;
        }
        return hurt;
    }

    /** W26：combat goal 取走躲避信号（true = 这一 tick 需要进入 DODGE）。 */
    public boolean consumeDodgeSignal() {
        if (this.dodgeSignal <= 0) {
            return false;
        }
        this.dodgeSignal = 0;
        return true;
    }

    /** W24：在视线前 0.5 格生成一面 3 秒的防御阵（每 tick 跟随视线，见 MagicFormationEntity）。 */
    private void spawnDefenseFormation(ServerLevel level) {
        MagicFormationEntity formation = new MagicFormationEntity(level, this,
                EquipoiseFormationEntity.TYPE_MAGIC_DEFENSE, 0);
        formation.setPos(this.getEyePosition().add(this.getLookAngle()
                .scale(EquipoiseFormationEntity.DEFENSE_DISTANCE)));
        formation.setYRot(this.getYRot());
        formation.setXRot(this.getXRot());
        formation.setSize(3.0F);
        formation.startPersist(DEFENSE_TICKS);
        level.addFreshEntity(formation);
    }

    /** W24：在目标脚下生成攻击魔法阵（2.0/秒、3 秒，不伤害同类魔法体）。 */
    private void castAttackFormation(ServerLevel level, LivingEntity target) {
        MagicFormationEntity formation = new MagicFormationEntity(level, this,
                EquipoiseFormationEntity.TYPE_MAGIC_GROUP_ATTACK, 0, FORMATION_DAMAGE);
        formation.setPos(target.getX(), target.getY() + 0.02, target.getZ());
        formation.setSize(FORMATION_SIZE);
        formation.startPersist(FORMATION_PERSIST_TICKS);
        level.addFreshEntity(formation);
    }

    /** W24：单发线式——3 发小散射，每发 2.0、各自无视无敌帧。 */
    private void castLineSingle(ServerLevel level, LivingEntity target) {
        Vec3 from = this.getEyePosition().subtract(0.0, 0.2, 0.0);
        Vec3 base = target.getEyePosition().subtract(from);
        if (base.lengthSqr() < 1.0E-6D) {
            return;
        }
        base = base.normalize();
        for (int i = 0; i < LINE_SINGLE_ORBS; i++) {
            // 垂直方向 -0.06 / 0 / +0.06 的小散射
            double spread = (i - 1) * 0.06D;
            Vec3 direction = new Vec3(base.x, base.y + spread, base.z).normalize();
            MagicBoltEntity bolt = new MagicBoltEntity(level, this);
            bolt.setPos(from);
            bolt.setColor(MagicPalette.NATURAL);
            bolt.setKind(MagicBoltEntity.KIND_LINE);
            bolt.setDamage(LINE_SINGLE_ORB_DAMAGE);
            bolt.setBypassInvulnerability(true);
            bolt.shoot(direction.x, direction.y, direction.z, 2.0F, 0.0F);
            level.addFreshEntity(bolt);
        }
    }

    /** W24：持续线式的一发穿透弹（0.4/tick）。 */
    private void fireSustainedBolt(ServerLevel level, Vec3 direction) {
        Vec3 from = this.getEyePosition().subtract(0.0, 0.2, 0.0);
        MagicBoltEntity bolt = new MagicBoltEntity(level, this);
        bolt.setPos(from);
        bolt.setColor(MagicPalette.NATURAL);
        bolt.setKind(MagicBoltEntity.KIND_LINE);
        bolt.setDamage(LINE_SUSTAINED_DAMAGE);
        bolt.setPierce(true);
        bolt.setBypassInvulnerability(true);
        bolt.shoot(direction.x, direction.y, direction.z, 4.5F, 0.0F);
        level.addFreshEntity(bolt);
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        // W26：先到位再攻击（SEEK / MOVE / SETTLE / WAIT / CAST，受击插入 DODGE）；
        // 占住 MOVE + LOOK，有目标时 RandomStrollGoal 起不来，目标丢失后自动恢复游走。
        this.goalSelector.addGoal(1, new LifelessCombatGoal(this));
        this.goalSelector.addGoal(7, new RandomStrollGoal(this, 0.8));
        this.goalSelector.addGoal(8, new LookAtPlayerGoal(this, Player.class, 8.0F));
        this.goalSelector.addGoal(8, new RandomLookAroundGoal(this));
        this.targetSelector.addGoal(1, new HurtByTargetGoal(this));
        // W20：无差别索敌——不再只认玩家；排除魔法体同类与创造 / 旁观玩家。
        // （26.1 的 Monster 没有默认索敌，缺了这条就"只打玩家、不打附近生物"。）
        this.targetSelector.addGoal(2, new NearestAttackableTargetGoal<>(this, LivingEntity.class, true,
                (TargetingConditions.Selector) (target, serverLevel) ->
                        !(target instanceof AbstractMagicBodyEntity)
                                && !(target instanceof Player player
                                        && (player.isCreative() || player.isSpectator()))));
    }

    /**
     * W26：没有生命的魔法体的战斗 goal —— <b>先到位、再攻击</b>。
     *
     * <p>状态机：{@code SEEK → MOVE → SETTLE → WAIT → CAST}，受击时插入 {@code DODGE}。</p>
     * <ul>
     *   <li>{@code SEEK}：围绕目标 8~13 格随机找 10 个“能站人”的点，选离自己最近的；找不到就
     *       先朝目标靠近；</li>
     *   <li>{@code MOVE}：走路过去，目标移动超过 10 格才重新选位（W27 从 3 放宽，避免频繁被目标带着走）；</li>
     *   <li>{@code SETTLE}：停下、转向目标，至少 5 tick；</li>
     *   <li>{@code WAIT}：冷却未到就在原地等，冷却到 0 进 CAST；</li>
     *   <li>{@code CAST}：确认路径已结束、水平速度平方 &lt; 0.0025、目标仍在 16 格内，才真正施法，
     *       然后冷却 60 tick 并重新选位；</li>
     *   <li>{@code DODGE}：{@link LifelessMagicBodyEntity#hurtServer} 必定发来的换位信号，
     *       朝攻击者反方向 / 侧向 5 格移动，期间不施法并取消持续线式。</li>
     * </ul>
     *
     * <p>只占 MOVE + LOOK 旗标：有目标时游走起不来，目标丢失后 goal 停止、游走恢复。冷却只存在
     * goal 实例里，不写存档。</p>
     */
    private static final class LifelessCombatGoal extends Goal {

        /** 期望的攻击距离下限 / 上限（格）。 */
        private static final double PREFERRED_MIN = 8.0D;
        private static final double PREFERRED_MAX = 13.0D;
        /** 到位后至少停多少 tick 才施法。 */
        private static final int SETTLE_TICKS = 5;
        /** 目标相对“选位时位置”移动超过这么多格就重新选位（W27 从 3 放宽到 10）。 */
        private static final double TARGET_MOVE_TOLERANCE = 10.0D;
        /** 站在攻击位时，每隔多少 tick 复查一次视线（被遮挡就换位）。 */
        private static final int LOS_RECHECK_TICKS = 10;
        /** 距离攻击点多近算“到位”。 */
        private static final double ARRIVE_DISTANCE = 1.5D;
        /** 选攻击点 / 躲避点时的随机尝试次数。 */
        private static final int SPOT_TRIES = 10;
        /** 躲避的基础距离（格）。 */
        private static final double DODGE_DISTANCE = 5.0D;
        /** 施法前允许的最大水平速度平方（≈0.05 格/tick）。 */
        private static final double STOP_SPEED_SQR = 0.0025D;
        /** 躲避最多持续多少 tick。 */
        private static final int DODGE_TICKS = 20;
        /** 目标超出这个距离（格）就放弃战斗、恢复游走。 */
        private static final double GIVE_UP_DISTANCE = 50.0D;

        private final LifelessMagicBodyEntity body;
        private int cooldown;
        /** W24：持续线式剩余 tick（0 = 未在持续施法）。 */
        private int sustainedTicksLeft;
        private Vec3 sustainedDirection = Vec3.ZERO;
        private LivingEntity sustainedTarget;

        private State state = State.SEEK;
        /** 当前状态已经持续多少 tick。 */
        private int stateTicks;
        /** 选好的攻击点 / 躲避点。 */
        private Vec3 spot;
        /** 选位时目标的位置，用来判断“目标移动超过阈值”。 */
        private Vec3 anchorTargetPos;
        private int dodgeTicks;

        private LifelessCombatGoal(LifelessMagicBodyEntity body) {
            this.body = body;
            this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            LivingEntity target = this.combatTarget();
            return target != null
                    && this.body.distanceToSqr(target) <= GIVE_UP_DISTANCE * GIVE_UP_DISTANCE;
        }

        @Override
        public boolean canContinueToUse() {
            return this.canUse();
        }

        @Override
        public void start() {
            this.sustainedTicksLeft = 0;
            this.sustainedTarget = null;
            this.spot = null;
            this.anchorTargetPos = null;
            this.dodgeTicks = 0;
            this.setState(State.SEEK);
        }

        @Override
        public void stop() {
            this.body.getNavigation().stop();
            this.sustainedTicksLeft = 0;
            this.sustainedTarget = null;
            this.spot = null;
            this.anchorTargetPos = null;
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            LivingEntity target = this.combatTarget();
            if (target == null) {
                return;
            }
            this.stateTicks++;
            // W26：冷却从施法后就开始走，选位 / 走路 / 停下的时间都算在 60 tick 里
            if (this.cooldown > 0) {
                this.cooldown--;
            }
            // W26：受击必定躲避（防御阵由 hurtServer 生成，允许边躲边有防御阵）
            if (this.state != State.DODGE && this.body.consumeDodgeSignal()) {
                this.beginDodge(target);
                return;
            }
            if (this.sustainedTicksLeft > 0) {
                this.tickSustained();
                return;
            }
            switch (this.state) {
                case SEEK -> this.tickSeek(target);
                case MOVE -> this.tickMove(target);
                case SETTLE -> this.tickSettle(target);
                case WAIT -> this.tickWait(target);
                case CAST -> this.tickCast(target);
                case DODGE -> this.tickDodge(target);
            }
        }

        /** 选位：围绕目标 8~13 格找可站立、且能看到目标的点，取离自己最近的一个。 */
        private void tickSeek(LivingEntity target) {
            Vec3 chosen = null;
            double best = Double.MAX_VALUE;
            for (int i = 0; i < SPOT_TRIES; i++) {
                double angle = this.body.getRandom().nextDouble() * Math.PI * 2.0D;
                double distance = PREFERRED_MIN
                        + this.body.getRandom().nextDouble() * (PREFERRED_MAX - PREFERRED_MIN);
                double x = target.getX() + Math.cos(angle) * distance;
                double z = target.getZ() + Math.sin(angle) * distance;
                BlockPos stand = this.findStandPos(x, z, target.getY());
                if (stand == null) {
                    continue;
                }
                // W27：优先选“站上去能看到目标”的位置；被墙挡住的位置不算
                if (!this.hasLineOfSightFrom(stand, target)) {
                    continue;
                }
                double fromBody = this.body.position().distanceToSqr(Vec3.atBottomCenterOf(stand));
                if (fromBody < best) {
                    best = fromBody;
                    chosen = Vec3.atBottomCenterOf(stand);
                }
            }
            if (chosen == null) {
                // 窄洞 / 悬空：先朝目标靠近，到位后再选位
                chosen = target.position();
            }
            this.spot = chosen;
            this.anchorTargetPos = target.position();
            this.setState(State.MOVE);
            this.body.getNavigation().moveTo(chosen.x, chosen.y, chosen.z, 1.0D);
        }

        /** 走到攻击点；目标移动超过 10 格才重新选位（W27）。 */
        private void tickMove(LivingEntity target) {
            if (this.targetMoved(target)) {
                this.setState(State.SEEK);
                return;
            }
            if (!this.body.getNavigation().isDone()) {
                return;
            }
            if (this.body.position().distanceToSqr(this.spot) <= ARRIVE_DISTANCE * ARRIVE_DISTANCE) {
                this.body.getNavigation().stop();
                this.setState(State.SETTLE);
                return;
            }
            // 路径结束但没到位（被挡 / 目标点在上方）：每 10 tick 重试，60 tick 后重新选位
            if (this.stateTicks % 10 == 0) {
                this.body.getNavigation().moveTo(this.spot.x, this.spot.y, this.spot.z, 1.0D);
            }
            if (this.stateTicks > 60) {
                this.setState(State.SEEK);
            }
        }

        /** 到位后停下、转向目标，至少 {@link #SETTLE_TICKS} tick。 */
        private void tickSettle(LivingEntity target) {
            this.body.getNavigation().stop();
            this.body.getLookControl().setLookAt(target, 30.0F, 30.0F);
            if (this.targetMoved(target)) {
                this.setState(State.SEEK);
                return;
            }
            // W27：站定后视线被挡（目标躲到墙后）才换位，不是小移动就追
            if (!this.body.hasLineOfSight(target)) {
                this.setState(State.SEEK);
                return;
            }
            if (this.stateTicks < SETTLE_TICKS) {
                return;
            }
            this.setState(this.cooldown > 0 ? State.WAIT : State.CAST);
        }

        /** 冷却未到：原地停住、转向目标、倒计时。 */
        private void tickWait(LivingEntity target) {
            this.body.getNavigation().stop();
            this.body.getLookControl().setLookAt(target, 30.0F, 30.0F);
            if (this.targetMoved(target)) {
                this.setState(State.SEEK);
                return;
            }
            // W27：等待期间每 10 tick 复查视线；目标躲到遮挡后时换位
            if (this.stateTicks % LOS_RECHECK_TICKS == 0 && !this.body.hasLineOfSight(target)) {
                this.setState(State.SEEK);
                return;
            }
            if (this.cooldown <= 0) {
                this.anchorTargetPos = target.position();
                this.setState(State.CAST);
            }
        }

        /** 施法：必须真的停稳（路径结束 + 水平速度接近 0）且在 16 格内。 */
        private void tickCast(LivingEntity target) {
            this.body.getLookControl().setLookAt(target, 30.0F, 30.0F);
            Vec3 movement = this.body.getDeltaMovement();
            boolean still = movement.x * movement.x + movement.z * movement.z < STOP_SPEED_SQR;
            boolean inRange = this.body.distanceToSqr(target) <= CAST_RANGE * CAST_RANGE;
            if (!still || !inRange || !this.body.getNavigation().isDone()
                    || !this.body.hasLineOfSight(target)) {
                // 边跑边打 / 目标被遮挡都不算“到位”：回 SEEK 重新找位
                this.setState(State.SEEK);
                return;
            }
            this.body.getNavigation().stop();
            this.cast(target);
            this.cooldown = CAST_INTERVAL_TICKS;
            this.anchorTargetPos = target.position();
            // 施法后立刻换位，下一次仍然是“到位再打”
            this.setState(State.SEEK);
        }

        /** 受击躲避：朝攻击者反方向 / 侧向 5 格换位，期间不施法。 */
        private void beginDodge(LivingEntity target) {
            this.sustainedTicksLeft = 0;
            this.sustainedTarget = null;
            this.sustainedDirection = Vec3.ZERO;
            LivingEntity threat = this.body.getLastHurtByMob();
            if (threat == null) {
                threat = target;
            }
            Vec3 away = this.body.position().subtract(threat.position());
            away = new Vec3(away.x, 0.0D, away.z);
            if (away.lengthSqr() < 1.0E-4D) {
                away = new Vec3(this.body.getRandom().nextDouble() - 0.5D, 0.0D,
                        this.body.getRandom().nextDouble() - 0.5D);
                if (away.lengthSqr() < 1.0E-4D) {
                    away = new Vec3(1.0D, 0.0D, 0.0D);
                }
            }
            away = away.normalize();
            Vec3 chosen = null;
            for (int i = 0; i < SPOT_TRIES; i++) {
                // 在“远离攻击者”的方向上左右各偏 90°，避免退到墙里
                double angle = (this.body.getRandom().nextDouble() - 0.5D) * Math.PI;
                double cos = Math.cos(angle);
                double sin = Math.sin(angle);
                double dx = away.x * cos - away.z * sin;
                double dz = away.x * sin + away.z * cos;
                double x = this.body.getX() + dx * DODGE_DISTANCE;
                double z = this.body.getZ() + dz * DODGE_DISTANCE;
                BlockPos stand = this.findStandPos(x, z, this.body.getY());
                if (stand != null) {
                    chosen = Vec3.atBottomCenterOf(stand);
                    break;
                }
            }
            if (chosen == null) {
                chosen = this.body.position().add(away.scale(3.0D));
            }
            this.spot = chosen;
            this.dodgeTicks = DODGE_TICKS;
            this.setState(State.DODGE);
            this.body.getNavigation().moveTo(chosen.x, chosen.y, chosen.z, 1.2D);
        }

        private void tickDodge(LivingEntity target) {
            if (this.dodgeTicks > 0) {
                this.dodgeTicks--;
            }
            LivingEntity threat = this.body.getLastHurtByMob();
            this.body.getLookControl().setLookAt(threat != null ? threat : target, 30.0F, 30.0F);
            boolean arrived = this.body.position().distanceToSqr(this.spot)
                    <= ARRIVE_DISTANCE * ARRIVE_DISTANCE;
            if (arrived || this.dodgeTicks <= 0) {
                this.body.getNavigation().stop();
                this.anchorTargetPos = target.position();
                this.setState(State.SEEK);
            }
        }

        /** 在 (x, z) 附近找一个能站人的位置：脚 / 头两格空气、脚下固体。 */
        private BlockPos findStandPos(double x, double z, double aroundY) {
            int floorX = Mth.floor(x);
            int floorZ = Mth.floor(z);
            int baseY = Mth.floor(aroundY);
            Level level = this.body.level();
            for (int dy = 3; dy >= -6; dy--) {
                int y = baseY + dy;
                if (y <= level.getMinY() + 1 || y >= level.getMaxY() - 1) {
                    continue;
                }
                BlockPos pos = new BlockPos(floorX, y, floorZ);
                if (!level.getBlockState(pos).isAir()) {
                    continue;
                }
                if (!level.getBlockState(pos.above()).isAir()) {
                    continue;
                }
                BlockState below = level.getBlockState(pos.below());
                if (below.isAir() || below.liquid()) {
                    continue;
                }
                return pos;
            }
            return null;
        }

        /** W27：从候选站位（脚上方 1.6 格）到目标眼位是否无遮挡。 */
        private boolean hasLineOfSightFrom(BlockPos stand, LivingEntity target) {
            Vec3 from = new Vec3(stand.getX() + 0.5D, stand.getY() + 1.6D, stand.getZ() + 0.5D);
            HitResult hit = this.body.level().clip(new ClipContext(from, target.getEyePosition(),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this.body));
            return hit.getType() == HitResult.Type.MISS;
        }

        /** 目标相对选位时位置移动超过 {@link #TARGET_MOVE_TOLERANCE} 格。 */
        private boolean targetMoved(LivingEntity target) {
            return this.anchorTargetPos != null
                    && target.position().distanceToSqr(this.anchorTargetPos)
                    > TARGET_MOVE_TOLERANCE * TARGET_MOVE_TOLERANCE;
        }

        private void setState(State state) {
            this.state = state;
            this.stateTicks = 0;
        }

        /** W25：按权重选模式（点式 70% / 单发线式 20% / 持续线式 3% / 攻击魔法阵 7%）。 */
        private void cast(LivingEntity target) {
            if (!(this.body.level() instanceof ServerLevel level)) {
                return;
            }
            float roll = this.body.getRandom().nextFloat();
            if (roll < MODE_POINT_CHANCE) {
                StaffCaster.castTrialAttack(level, this.body, target, ExamAttack.POINT, POINT_DAMAGE);
            } else if (roll < MODE_POINT_CHANCE + MODE_LINE_SINGLE_CHANCE) {
                this.body.castLineSingle(level, target);
            } else if (roll < MODE_POINT_CHANCE + MODE_LINE_SINGLE_CHANCE + MODE_LINE_SUSTAINED_CHANCE) {
                this.startSustained(target);
            } else {
                this.body.castAttackFormation(level, target);
            }
        }

        /** W24：持续线式——锁定方向，1 秒内每 tick 一发；起手当 tick 就发第一发。 */
        private void startSustained(LivingEntity target) {
            Vec3 from = this.body.getEyePosition().subtract(0.0, 0.2, 0.0);
            Vec3 direction = target.getEyePosition().subtract(from);
            if (direction.lengthSqr() < 1.0E-6D) {
                return;
            }
            this.sustainedDirection = direction.normalize();
            this.sustainedTarget = target;
            this.sustainedTicksLeft = LINE_SUSTAINED_TICKS;
            this.tickSustained();
        }

        /** 持续线式每 tick：目标死亡 / 超出射程即提前结束。 */
        private void tickSustained() {
            LivingEntity target = this.sustainedTarget;
            if (target == null || !target.isAlive() || this.body.isRemoved()
                    || this.body.distanceToSqr(target) > CAST_RANGE * CAST_RANGE) {
                this.sustainedTicksLeft = 0;
                this.sustainedTarget = null;
                return;
            }
            if (this.body.level() instanceof ServerLevel level) {
                this.body.fireSustainedBolt(level, this.sustainedDirection);
            }
            if (--this.sustainedTicksLeft <= 0) {
                this.sustainedTarget = null;
            }
        }

        /**
         * W26：战斗目标 —— 存活、非旁观 / 非创造玩家、非同类魔法体。
         *
         * <p>不再要求距离 ≤ 16：远距离只靠近、不施法（{@link #tickCast} 会再判一次射程）。</p>
         */
        private LivingEntity combatTarget() {
            LivingEntity target = this.body.getTarget();
            if (target == null || !target.isAlive() || target.isSpectator()
                    || target instanceof AbstractMagicBodyEntity) {
                return null;
            }
            if (target instanceof Player player && player.isCreative()) {
                return null;
            }
            return target;
        }

        /** 战斗状态。 */
        private enum State {
            /** 找攻击位。 */
            SEEK,
            /** 走向攻击位。 */
            MOVE,
            /** 到位后停下、转向目标。 */
            SETTLE,
            /** 冷却未到，原地等。 */
            WAIT,
            /** 施法一次。 */
            CAST,
            /** 受击后强制换位（优先级最高）。 */
            DODGE
        }
    }
}
