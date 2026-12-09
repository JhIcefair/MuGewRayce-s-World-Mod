package com.mugewrayce.sizeadjuster.mixin;

import com.mojang.datafixers.util.Pair;
import com.mugewrayce.sizeadjuster.worldgen.CrystalRichCaveFeature;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.resources.ResourceKey;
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

/**
 * W25：把 {@code mugewrayce-mod:crystal_rich_cave} 注入主世界 multi-noise 参数表。
 *
 * <p>26.1 没有“往 multi-noise 加 biome”的公开 API，只能在
 * {@link MultiNoiseBiomeSourceParameterList#MultiNoiseBiomeSourceParameterList} 构造完成时
 * 追加 climate 参数点：复制 {@code minecraft:lush_caves} / {@code minecraft:dripstone_caves}
 * 的点，把 <b>weirdness</b> 收窄到其区间的 1/10（≈ 对应洞穴 climate 空间的 10%），再插到列表最前。</p>
 *
 * <p>插在最前是为了让“同样距离”时先命中我们——否则原版洞穴区间会吃掉整个 niche。
 * 效果是“约 10% 的 lush / dripstone caves 区域变成富集洞穴”，其余仍是原版 biome；只对
 * {@link MultiNoiseBiomeSourceParameterList.Preset#OVERWORLD} 生效，下界 / 末地不受影响。
 * {@code deep_dark} 不替换，避免影响远古城市结构。</p>
 */
@Mixin(MultiNoiseBiomeSourceParameterList.class)
public abstract class CrystalRichCaveBiomeMixin {

    @Shadow
    @Final
    @Mutable
    private Climate.ParameterList<Holder<Biome>> parameters;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void w25$appendCrystalRichCave(MultiNoiseBiomeSourceParameterList.Preset preset,
                                           HolderGetter<Biome> getter, CallbackInfo ci) {
        if (preset != MultiNoiseBiomeSourceParameterList.Preset.OVERWORLD) {
            return;
        }
        List<Pair<Climate.ParameterPoint, Holder<Biome>>> list = new ArrayList<>(this.parameters.values());
        Holder<Biome> biome;
        try {
            biome = getter.getOrThrow(CrystalRichCaveFeature.CRYSTAL_RICH_CAVE);
        } catch (RuntimeException e) {
            // 数据包缺失 biome JSON 时不注入，避免整世界生成失败
            return;
        }
        // 以 lush / dripstone 两套洞穴 climate 为基准各取 1/10；deep_dark 保留给远古城市。
        for (String basePath : new String[]{"lush_caves", "dripstone_caves"}) {
            Climate.ParameterPoint base = null;
            for (Pair<Climate.ParameterPoint, Holder<Biome>> pair : list) {
                ResourceKey<Biome> key = pair.getSecond().unwrapKey().orElse(null);
                if (key != null && key.identifier().getPath().equals(basePath)) {
                    base = pair.getFirst();
                    break;
                }
            }
            if (base == null) {
                continue;
            }
            list.add(0, Pair.of(nichePoint(base), biome));
        }
        this.parameters = new Climate.ParameterList<>(list);
    }

    /** 复制一个洞穴参数点，只把 weirdness 收窄到 1/10。 */
    private static Climate.ParameterPoint nichePoint(Climate.ParameterPoint base) {
        Climate.Parameter weirdness = base.weirdness();
        long span = Math.max(1L, (weirdness.max() - weirdness.min()) / 10L);
        Climate.Parameter niche = new Climate.Parameter(weirdness.min(),
                Math.min(weirdness.max(), weirdness.min() + span));
        return new Climate.ParameterPoint(
                base.temperature(), base.humidity(), base.continentalness(), base.erosion(),
                base.depth(), niche, base.offset());
    }
}
