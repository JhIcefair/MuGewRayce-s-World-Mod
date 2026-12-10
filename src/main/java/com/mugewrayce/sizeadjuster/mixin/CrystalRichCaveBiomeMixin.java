package com.mugewrayce.sizeadjuster.mixin;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.worldgen.CrystalCaveBiomeHolder;
import com.mugewrayce.sizeadjuster.worldgen.CrystalRichCaveFeature;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * W29：只负责把 {@code crystal_rich_cave} 的 holder 保存到 {@link CrystalCaveBiomeHolder}。
 *
 * <p>W25~W28 这里会改写 multi-noise 参数表（拆繁茂 / 滴水石的 weirdness）。W29 起改成
 * 独立区域场：<b>不再修改任何原版参数点</b>，繁茂洞穴与滴水石洞穴保持原样；群系是否出现
 * 由 {@code CrystalCaveBiomeMixin} 在 {@code MultiNoiseBiomeSource.getNoiseBiome} 里
 * 按 {@code CrystalCaveZoneField} 优先判定。</p>
 */
@Mixin(MultiNoiseBiomeSourceParameterList.class)
public abstract class CrystalRichCaveBiomeMixin {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void w29$captureCrystalHolder(MultiNoiseBiomeSourceParameterList.Preset preset,
                                          HolderGetter<Biome> getter, CallbackInfo ci) {
        if (preset != MultiNoiseBiomeSourceParameterList.Preset.OVERWORLD) {
            return;
        }
        Holder<Biome> holder;
        try {
            holder = getter.getOrThrow(CrystalRichCaveFeature.CRYSTAL_RICH_CAVE);
        } catch (RuntimeException e) {
            // 数据包缺失 biome JSON 时不注入，避免整世界生成失败
            CrystalCaveBiomeHolder.set(null);
            SizeAdjusterMod.LOGGER.warn("富集洞穴 biome 未注册，独立区域场不启用：{}", e.toString());
            return;
        }
        CrystalCaveBiomeHolder.set(holder);
    }
}
