package com.mugewrayce.sizeadjuster.magic.proficiency;

/**
 * 玩家魔法熟练度档位（W25）。
 *
 * <p>七档 + 未入门（0 档），<b>覆盖不叠加</b>：只取当前值达到的最高档；
 * 每档给“攻击 / 治疗平加”和“魔力消耗减少百分比”。阈值与数值见交接单 §2.6.1：</p>
 *
 * <pre>
 * 档  0      1     2     3     4      5      6       7
 * 阈值 -     100   250   500   1200   3000   8000    20000
 * 平加 +0    +2    +4    +6    +9     +20    +30     +50
 * 减耗 0%    1%    2%    3%    5%     10%    20%     70%
 * </pre>
 */
public enum ProficiencyTier {

    TIER_0(0, 0, 0),
    TIER_1(100, 2, 1),
    TIER_2(250, 4, 2),
    TIER_3(500, 6, 3),
    TIER_4(1200, 9, 5),
    TIER_5(3000, 20, 10),
    TIER_6(8000, 30, 20),
    TIER_7(20000, 50, 70);

    private final int threshold;
    private final int flatBonus;
    private final int manaReductionPercent;

    ProficiencyTier(int threshold, int flatBonus, int manaReductionPercent) {
        this.threshold = threshold;
        this.flatBonus = flatBonus;
        this.manaReductionPercent = manaReductionPercent;
    }

    /** 进入该档所需的最低累计值。 */
    public int threshold() {
        return this.threshold;
    }

    /** 攻击 / 治疗平加值（按原结算单位直接相加，不做时间换算）。 */
    public int flatBonus() {
        return this.flatBonus;
    }

    /** 魔力消耗减少百分比（0~70）。 */
    public int manaReductionPercent() {
        return this.manaReductionPercent;
    }

    /** 档号 0~7（用于显示“第 N 档”）。 */
    public int level() {
        return this.ordinal();
    }

    /** 当前累计值对应的最高档（负数按 0 处理）。 */
    public static ProficiencyTier forValue(int value) {
        ProficiencyTier result = TIER_0;
        for (ProficiencyTier tier : values()) {
            if (value >= tier.threshold) {
                result = tier;
            }
        }
        return result;
    }

    /** 按百分比缩减耗魔：{@code max(0, ceil(cost * (1 - pct/100)))}。 */
    public int reduceCost(int cost) {
        if (cost <= 0) {
            return Math.max(0, cost);
        }
        double adjusted = cost * (1.0D - this.manaReductionPercent / 100.0D);
        return Math.max(0, (int) Math.ceil(adjusted));
    }
}
