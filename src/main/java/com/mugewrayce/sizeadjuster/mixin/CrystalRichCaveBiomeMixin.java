package com.mugewrayce.sizeadjuster.mixin;

import com.mojang.datafixers.util.Pair;
import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.worldgen.CrystalRichCaveFeature;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * W25/W26：把 {@code mugewrayce-mod:crystal_rich_cave} 注入主世界 multi-noise 参数表。
 *
 * <p>26.1 没有“往 multi-noise 加 biome”的公开 API，只能在
 * {@link MultiNoiseBiomeSourceParameterList#MultiNoiseBiomeSourceParameterList} 构造完成时
 * 改写参数表。W25 的写法是“复制 {@code lush_caves} / {@code dripstone_caves} 的点、把 weirdness
 * 收窄到区间的 1/10、插到最前”—— 实测覆盖率过低（只是 weirdness 分布的尾部），因此 W26 改为
 * <b>切片</b>：</p>
 *
 * <ul>
 *   <li>找到 {@code lush_caves} / {@code dripstone_caves} 的每一个参数点（可能不止一个），
 *       温度 / 湿度 / 大陆度 / 侵蚀 / depth / offset <b>全部原样保留</b>；</li>
 *   <li>只把 weirdness 区间按 {@link #OUR_SHARE} 切成两段：{@code [min, split]} 归富集洞穴，
 *       {@code [split + 1, max]} 留给原版 biome —— 同一父 biome 的两段<b>不重叠</b>，能确定地拿走
 *       它的一部分体积，不依赖“插在最前 + tie 取胜”；</li>
 *   <li>富集段插在剩余段之前（同一位置），并保持其它 biome 的相对顺序；</li>
 *   <li>找不到某个原点时记 warn 并跳过，绝不让整张参数表崩掉；只有
 *       {@link MultiNoiseBiomeSourceParameterList.Preset#OVERWORLD} 生效，{@code deep_dark}
 *       不动（避免影响远古城市）。</li>
 * </ul>
 *
 * <p>{@link #OUR_SHARE} 是唯一的调参旋钮：因为 weirdness 噪声关于 0 对称，取 0.25 即“父 biome
 * 体积的四分之一”；W27 用户反馈群系仍然偏大，已从 0.50 调小到 0.25；W28 再调到 0.12，并配合
 * {@code WorldGenManaGate} 把 50000 以下的区块整块裁掉。实机覆盖率不在预期时改这个常量
 * （0.05~0.5），不要改 depth，也不要改回“每区块随机哈希”。</p>
 */
@Mixin(MultiNoiseBiomeSourceParameterList.class)
public abstract class CrystalRichCaveBiomeMixin {

    /** 父 biome 的 weirdness 区间里，分给富集洞穴的比例（W28 从 0.25 调小到 0.12）。 */
    private static final float OUR_SHARE = 0.12F;

    /** 允许拆分的父 biome（按 key path 匹配，命名空间仍是 {@code minecraft}）。 */
    private static final Set<String> PARENT_BIOMES = Set.of("lush_caves", "dripstone_caves");

    @Shadow
    @Final
    @Mutable
    private Climate.ParameterList<Holder<Biome>> parameters;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void w26$splitCrystalRichCave(MultiNoiseBiomeSourceParameterList.Preset preset,
                                          HolderGetter<Biome> getter, CallbackInfo ci) {
        if (preset != MultiNoiseBiomeSourceParameterList.Preset.OVERWORLD) {
            return;
        }
        Holder<Biome> biome;
        try {
            biome = getter.getOrThrow(CrystalRichCaveFeature.CRYSTAL_RICH_CAVE);
        } catch (RuntimeException e) {
            // 数据包缺失 biome JSON 时不注入，避免整世界生成失败
            SizeAdjusterMod.LOGGER.warn("富集洞穴 biome 未注册，跳过参数表注入：{}", e.toString());
            return;
        }
        List<Pair<Climate.ParameterPoint, Holder<Biome>>> source =
                new ArrayList<>(this.parameters.values());
        List<Pair<Climate.ParameterPoint, Holder<Biome>>> result =
                new ArrayList<>(source.size() + 4);
        int splitCount = 0;
        for (Pair<Climate.ParameterPoint, Holder<Biome>> pair : source) {
            if (PARENT_BIOMES.contains(pathOf(pair.getSecond()))) {
                Climate.ParameterPoint base = pair.getFirst();
                Climate.Parameter weirdness = base.weirdness();
                long split = splitPoint(weirdness);
                if (split > weirdness.min() && split < weirdness.max()) {
                    // 富集段 [min, split]、原版剩余段 [split+1, max]：严格不重叠
                    result.add(Pair.of(withWeirdness(base, new Climate.Parameter(weirdness.min(), split)),
                            biome));
                    result.add(Pair.of(withWeirdness(base, new Climate.Parameter(split + 1L, weirdness.max())),
                            pair.getSecond()));
                    splitCount++;
                    continue;
                }
                SizeAdjusterMod.LOGGER.warn("富集洞穴：{} 的 weirdness 区间 {}~{} 太窄，跳过拆分",
                        pathOf(pair.getSecond()), weirdness.min(), weirdness.max());
            }
            result.add(pair);
        }
        if (splitCount == 0) {
            return;
        }
        this.parameters = new Climate.ParameterList<>(result);
    }

    /** 取 biome key 的 path；没有 key 的 holder 返回空串（不会命中父 biome 名单）。 */
    private static String pathOf(Holder<Biome> holder) {
        return holder.unwrapKey().map(key -> key.identifier().getPath()).orElse("");
    }

    /**
     * 在 weirdness 区间里取分界点：{@code min + (max - min) * OUR_SHARE}。
     *
     * <p>用 double 计算，避免极端区间（如 {@code Long.MIN_VALUE ~ Long.MAX_VALUE}）在
     * {@code max - min} 处溢出；结果夹在 {@code (min, max)} 内。</p>
     */
    private static long splitPoint(Climate.Parameter weirdness) {
        double span = (double) weirdness.max() - (double) weirdness.min();
        long split = weirdness.min() + (long) (span * OUR_SHARE);
        if (split <= weirdness.min()) {
            return weirdness.min() + 1L;
        }
        return Math.min(split, weirdness.max() - 1L);
    }

    /** 只替换 weirdness，其它 5 个气候维度与 offset 原样保留。 */
    private static Climate.ParameterPoint withWeirdness(Climate.ParameterPoint base,
                                                        Climate.Parameter weirdness) {
        return new Climate.ParameterPoint(
                base.temperature(), base.humidity(), base.continentalness(), base.erosion(),
                base.depth(), weirdness, base.offset());
    }
}
