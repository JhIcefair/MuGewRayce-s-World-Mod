package com.mugewrayce.sizeadjuster.magic.proficiency;

/**
 * 玩家魔法熟练度的三个独立池（W25，接口约定 §2 / §三）。
 *
 * <p>“不同使用模式单独计算”按三个池落地，而不是每个施法模式一份：</p>
 * <ul>
 *   <li>{@link #POINT_LINE}：点式 + 单发线式（含这两种模式的治疗）；</li>
 *   <li>{@link #SUSTAINED}：持续线式；</li>
 *   <li>{@link #FORMATION_SKILL}：魔法阵 + 技能 + 起源魔法（魔法书的时间暂停 / 空间传送按技能算）。</li>
 * </ul>
 *
 * <p>任何魔法类型（自然 / 火 / 冰 / 雷 / 水 / 闪光 / 治疗 / 起源 / 净化）共用同一池。
 * 与学习证升级用的 {@code ProficiencyData}（“魔法熟练证明”物品数据）<b>不是同一套</b>，
 * 不要混淆命名。</p>
 */
public enum ProficiencyPool {

    POINT_LINE("pointLine"),
    SUSTAINED("sustained"),
    FORMATION_SKILL("formationSkill");

    private final String id;

    ProficiencyPool(String id) {
        this.id = id;
    }

    /** 存档 / 网络用稳定 ID（与枚举顺序解耦）。 */
    public String id() {
        return this.id;
    }

    /** 语言键后缀（HUD / GUI 用）。 */
    public String langSuffix() {
        return switch (this) {
            case POINT_LINE -> "point_line";
            case SUSTAINED -> "sustained";
            case FORMATION_SKILL -> "formation_skill";
        };
    }

    public static ProficiencyPool fromId(String id) {
        if (id != null) {
            for (ProficiencyPool pool : values()) {
                if (pool.id.equals(id)) {
                    return pool;
                }
            }
        }
        return null;
    }
}
