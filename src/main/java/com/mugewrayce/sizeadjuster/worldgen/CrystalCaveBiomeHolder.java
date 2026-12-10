package com.mugewrayce.sizeadjuster.worldgen;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;

/**
 * W29：保存 {@code crystal_rich_cave} 的注册表 holder，供独立区域场直接返回。
 *
 * <p>由 {@code CrystalRichCaveBiomeMixin} 在 overworld preset 构造时装入；动态注册表
 * reload 时会覆盖。未装入（biome JSON 缺失 / 非主世界）时 {@link #get()} 为 null，
 * 独立区域场不生效，世界生成退回原版结果。</p>
 */
public final class CrystalCaveBiomeHolder {

    private static volatile Holder<Biome> holder;

    private CrystalCaveBiomeHolder() {
    }

    public static void set(Holder<Biome> value) {
        holder = value;
    }

    public static Holder<Biome> get() {
        return holder;
    }
}
