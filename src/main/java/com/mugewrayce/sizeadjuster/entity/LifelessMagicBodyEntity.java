package com.mugewrayce.sizeadjuster.entity;

import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.magic.MagicPalette;
import com.mugewrayce.sizeadjuster.magic.cast.StaffCaster;
import com.mugewrayce.sizeadjuster.magic.exam.ExamAttack;
import com.mugewrayce.sizeadjuster.magic.mana.ManaService;
import com.mugewrayce.sizeadjuster.util.PlayerRoles;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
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
            this.drop(new ItemStack(MagicItems.magicCrystal), false, false);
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
        if (hurt && this.isAlive() && this.defenseTicks <= 0
                && this.random.nextFloat() < DEFENSE_CHANCE) {
            this.defenseTicks = DEFENSE_TICKS;
            this.spawnDefenseFormation(level);
        }
        return hurt;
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
        // W19：先放魔法，再近战（16 格内每 3 秒一次施法；贴脸时仍会挥击）
        this.goalSelector.addGoal(1, new LifelessCastGoal(this));
        this.goalSelector.addGoal(2, new MeleeAttackGoal(this, 1.0, false));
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
     * W19/W20/W24：没有生命的魔法体也会用魔法——目标在 16 格内时每 3 秒施法一次，
     * 模式按 {@link #MODE_POINT_CHANCE} / {@link #MODE_LINE_SINGLE_CHANCE} /
     * {@link #MODE_LINE_SUSTAINED_CHANCE} 的累计权重随机。
     *
     * <p>目标来自 {@link NearestAttackableTargetGoal}（不另写搜索）；只占 LOOK 旗标，
     * 与近战 / 游走互不阻塞。冷却只存在 goal 实例里，不写存档。</p>
     *
     * <p>W20 起目标可以是任意生物（不再限定玩家）；已知取舍：本 goal 占 LOOK，
     * 16 格内 {@link MeleeAttackGoal} 起不来，所以贴脸时只放法术不挥击。</p>
     */
    private static final class LifelessCastGoal extends Goal {

        private final LifelessMagicBodyEntity body;
        private int cooldown;
        /** W24：持续线式剩余 tick（0 = 未在持续施法）。 */
        private int sustainedTicksLeft;
        private Vec3 sustainedDirection = Vec3.ZERO;
        private LivingEntity sustainedTarget;

        private LifelessCastGoal(LifelessMagicBodyEntity body) {
            this.body = body;
            this.setFlags(EnumSet.of(Goal.Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            return this.sustainedTicksLeft > 0 || this.castTarget() != null;
        }

        @Override
        public boolean canContinueToUse() {
            return this.canUse();
        }

        @Override
        public boolean requiresUpdateEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            if (this.sustainedTicksLeft > 0) {
                this.tickSustained();
                return;
            }
            LivingEntity target = this.castTarget();
            if (target == null) {
                return;
            }
            this.body.getLookControl().setLookAt(target, 30.0F, 30.0F);
            if (this.cooldown > 0) {
                this.cooldown--;
                return;
            }
            this.cooldown = CAST_INTERVAL_TICKS;
            this.cast(target);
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

        /** W20：当前目标须存活、非旁观 / 非创造玩家，且与自身距离 ≤ 16 格。 */
        private LivingEntity castTarget() {
            LivingEntity target = this.body.getTarget();
            if (target == null || !target.isAlive() || target.isSpectator()
                    || target instanceof AbstractMagicBodyEntity) {
                return null;
            }
            if (target instanceof Player player && player.isCreative()) {
                return null;
            }
            return this.body.distanceToSqr(target) <= CAST_RANGE * CAST_RANGE ? target : null;
        }
    }
}
