package com.mugewrayce.sizeadjuster.magic.proficiency;

/**
 * 玩家魔法熟练度的五个独立池（W36，接口约定 §2 / §三）。
 *
 * <p>每个使用模式单独累计，即使规则相同也不合并：</p>
 * <ul>
 *   <li>{@link #POINT}：点式（含快速 / 蓄力、治疗）；</li>
 *   <li>{@link #LINE_SINGLE}：单发线式；</li>
 *   <li>{@link #LINE_SUSTAINED}：持续线式；</li>
 *   <li>{@link #FORMATION}：魔法阵（攻击 / 治疗 / 防御）；</li>
 *   <li>{@link #SKILL}：技能与起源魔法（魔法书的时间暂停 / 空间传送按技能算）。</li>
 * </ul>
 *
 * <p>任何魔法类型（自然 / 火 / 冰 / 雷 / 水 / 闪光 / 治疗 / 起源 / 净化）共用对应模式的池。
 * 与学习证升级用的 {@code ProficiencyData}（“魔法熟练证明”物品数据）<b>不是同一套</b>，
 * 不要混淆命名。</p>
 */
public enum ProficiencyPool {

    POINT("point"),
    LINE_SINGLE("lineSingle"),
    LINE_SUSTAINED("lineSustained"),
    FORMATION("formation"),
    SKILL("skill");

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
            case POINT -> "point";
            case LINE_SINGLE -> "line_single";
            case LINE_SUSTAINED -> "line_sustained";
            case FORMATION -> "formation";
            case SKILL -> "skill";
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
