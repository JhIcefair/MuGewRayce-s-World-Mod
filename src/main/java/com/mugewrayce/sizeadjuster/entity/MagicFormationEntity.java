package com.mugewrayce.sizeadjuster.entity;

import com.mugewrayce.sizeadjuster.magic.MagicDamage;
import com.mugewrayce.sizeadjuster.magic.MagicNumbers;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * W14 魔法体系的三类魔法阵（服务端子类，复用 {@link EquipoiseFormationEntity} 的实体类型与渲染）。
 *
 * <ul>
 *   <li>{@code TYPE_MAGIC_GROUP_ATTACK}：每秒对范围内实体 5 × 等级倍率魔法伤害；</li>
 *   <li>{@code TYPE_MAGIC_SELF_HEAL}：每刻治疗施法者 1 + 等级每刻加点，并跟随施法者脚下（W24）；</li>
 *   <li>{@code TYPE_MAGIC_GROUP_HEAL}：每刻治疗范围内实体；</li>
 *   <li>{@code TYPE_MAGIC_DEFENSE}：竖立视线前 0.5 格，抵挡伤害（B-2：不挡来自魔法阵的伤害）。</li>
 * </ul>
 *
 * <p>W24：施法者从 {@link Player} 泛化到 {@link LivingEntity}，并允许覆盖阵法伤害，
 * 供没有生命的魔法体的“攻击魔法阵（2.0/秒）/ 防御魔法阵（3 秒）”复用；玩家施法行为不变。</p>
 *
 * <p>服务端由本类接管效果；客户端由 {@link EquipoiseFormationEntity} 基类按同步的
 * 类型/尺寸渲染（{@code magic_formation.png}）。</p>
 */
public class MagicFormationEntity extends EquipoiseFormationEntity {

    private final int magicLevel;
    /** W24：阵法伤害覆盖；负数 = 使用 {@link MagicNumbers#formationDamage(int)}。 */
    private final float damageOverride;
    /** W25：玩家熟练度平加（按原结算单位直接加；无熟练度 / 怪物阵法为 0）。 */
    private final float proficiencyBonus;
    private int attackTickCounter;
    private boolean selfRegenApplied;
    private final Set<UUID> groupRegenApplied = new HashSet<>();

    public MagicFormationEntity(Level level, Player owner, int formationType, int magicLevel) {
        this(level, (LivingEntity) owner, formationType, magicLevel, -1.0F, 0.0F);
    }

    public MagicFormationEntity(Level level, LivingEntity owner, int formationType, int magicLevel) {
        this(level, owner, formationType, magicLevel, -1.0F, 0.0F);
    }

    /** W24：带伤害覆盖的构造（负数 = 用默认阵法伤害）。 */
    public MagicFormationEntity(Level level, LivingEntity owner, int formationType, int magicLevel,
                                float damageOverride) {
        this(level, owner, formationType, magicLevel, damageOverride, 0.0F);
    }

    /** W25：带伤害覆盖 + 熟练度平加的构造。 */
    public MagicFormationEntity(Level level, LivingEntity owner, int formationType, int magicLevel,
                                float damageOverride, float proficiencyBonus) {
        super(level, owner, formationType);
        this.magicLevel = MagicNumbers.clampLevel(magicLevel);
        this.damageOverride = damageOverride;
        this.proficiencyBonus = proficiencyBonus;
    }

    public int getMagicLevel() {
        return this.magicLevel;
    }

    @Override
    protected void tickMagic(LivingEntity owner) {
        int type = this.getFormationType();
        if (type == TYPE_MAGIC_GROUP_ATTACK) {
            if (++this.attackTickCounter % 20 == 0) {
                applyAttack(owner);
            }
            return;
        }
        if (type == TYPE_MAGIC_SELF_HEAL) {
            // W24：对己治疗阵每 tick 跟到施法者脚下（与净化单体治愈阵一致），
            // 走动 / 跳跃 / 传送后阵法不会再留在原地。
            this.setPos(owner.getX(), owner.getY() + 0.02, owner.getZ());
            owner.heal(MagicNumbers.formationHeal(this.magicLevel) + this.proficiencyBonus);
            applyRegen(owner, true);
            return;
        }
        if (type == TYPE_MAGIC_GROUP_HEAL) {
            for (LivingEntity entity : this.entitiesInRange()) {
                entity.heal(MagicNumbers.formationHeal(this.magicLevel) + this.proficiencyBonus);
                applyRegen(entity, false);
            }
            return;
        }
        if (type == TYPE_MAGIC_DEFENSE) {
            this.setPos(owner.getEyePosition().add(owner.getLookAngle().scale(DEFENSE_DISTANCE)));
            this.setYRot(owner.getYRot());
            this.setXRot(owner.getXRot());
            this.setSize(3.0F * (float) owner.getAttributeValue(Attributes.SCALE));
        }
    }

    private void applyAttack(LivingEntity owner) {
        float damage = this.damageOverride >= 0.0F
                ? this.damageOverride
                : MagicNumbers.formationDamage(this.magicLevel);
        damage += this.proficiencyBonus;
        // W24：魔法体布下的攻击阵不伤害同类魔法体
        boolean ownerIsMagicBody = owner instanceof AbstractMagicBodyEntity;
        for (LivingEntity entity : this.entitiesInRange()) {
            if (entity == owner) {
                continue;
            }
            if (ownerIsMagicBody && entity instanceof AbstractMagicBodyEntity) {
                continue;
            }
            entity.hurt(MagicDamage.of((ServerLevel) this.level(), this, owner), damage);
        }
    }

    /** IV/V 的额外生命恢复：每个目标只挂一次，避免每刻刷新。 */
    private void applyRegen(LivingEntity target, boolean self) {
        int ticks = MagicNumbers.regenTicks(this.magicLevel);
        if (ticks <= 0) {
            return;
        }
        if (self) {
            if (this.selfRegenApplied) {
                return;
            }
            this.selfRegenApplied = true;
        } else if (!this.groupRegenApplied.add(target.getUUID())) {
            return;
        }
        target.addEffect(new MobEffectInstance(MobEffects.REGENERATION, ticks,
                MagicNumbers.regenAmplifier(this.magicLevel)));
    }
}
