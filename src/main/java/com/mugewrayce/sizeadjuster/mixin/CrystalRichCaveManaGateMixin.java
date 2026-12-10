package com.mugewrayce.sizeadjuster.mixin;

import com.mojang.datafixers.util.Either;
import com.mojang.datafixers.util.Pair;
import com.mugewrayce.sizeadjuster.worldgen.CrystalRichCaveFeature;
import com.mugewrayce.sizeadjuster.worldgen.WorldGenManaGate;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * W28：按区块魔力值裁掉低魔力区的富集洞穴群系。
 *
 * <p>只注入 {@link MultiNoiseBiomeSource#getNoiseBiome(int, int, int, Climate.Sampler)}
 * 的返回处；区块坐标 = quart 坐标 {@code >> 2}。返回的 biome 若就是
 * {@code crystal_rich_cave}，且该区块 {@link WorldGenManaGate#isHighMana} 为 false，
 * 就换成 {@code lush_caves}。这样低魔力区从<b>群系层</b>就不存在富集区：没有群系雾效，
 * 区块特征也不会执行，而不是“群系在、只是水晶少”。</p>
 *
 * <p>用 biome 实例身份比较（注册表里的 biome 是单例），避免每 quart 调一次
 * {@code Holder.is(ResourceKey)} 产生 Optional 分配。fallback / 目标只在第一次解析一次。</p>
 *
 * <p>父群系是 {@code dripstone_caves} 时也统一退回 {@code lush_caves}：低魔力区里两者
 * 都是普通洞穴，视觉差异可以忽略；这样不需要在返回点反推父群系。</p>
 */
@Mixin(MultiNoiseBiomeSource.class)
public abstract class CrystalRichCaveManaGateMixin {

    @Shadow
    @Final
    private Either<Climate.ParameterList<Holder<Biome>>,
            Holder<MultiNoiseBiomeSourceParameterList>> parameters;

    @Unique
    private volatile boolean w28$resolved;
    @Unique
    private volatile Biome w28$crystalBiome;
    @Unique
    private volatile Holder<Biome> w28$fallback;

    @Inject(method = "getNoiseBiome(IIILnet/minecraft/world/level/biome/Climate$Sampler;)"
            + "Lnet/minecraft/core/Holder;",
            at = @At("RETURN"), cancellable = true)
    private void w28$hideRichBiomeBelowManaThreshold(int quartX, int quartY, int quartZ,
                                                     Climate.Sampler sampler,
                                                     CallbackInfoReturnable<Holder<Biome>> cir) {
        Holder<Biome> result = cir.getReturnValue();
        if (result == null || !WorldGenManaGate.isInstalled()) {
            return;
        }
        this.w28$resolve();
        if (this.w28$crystalBiome == null || result.value() != this.w28$crystalBiome) {
            return;
        }
        if (WorldGenManaGate.isHighMana(quartX >> 2, quartZ >> 2)) {
            return;
        }
        if (this.w28$fallback != null) {
            cir.setReturnValue(this.w28$fallback);
        }
    }

    @Unique
    private void w28$resolve() {
        if (this.w28$resolved) {
            return;
        }
        List<Pair<Climate.ParameterPoint, Holder<Biome>>> values = this.parameters
                .map(Climate.ParameterList::values,
                        holder -> holder.value().parameters().values());
        Biome crystal = null;
        Holder<Biome> fallback = null;
        for (Pair<Climate.ParameterPoint, Holder<Biome>> pair : values) {
            Holder<Biome> holder = pair.getSecond();
            ResourceKey<Biome> key = holder.unwrapKey().orElse(null);
            if (key == null) {
                continue;
            }
            if (key.equals(CrystalRichCaveFeature.CRYSTAL_RICH_CAVE)) {
                crystal = holder.value();
            } else if (key.equals(Biomes.LUSH_CAVES) && fallback == null) {
                fallback = holder;
            }
        }
        // 先写完整结果，最后再置 resolved；volatile 保证其它 worker 线程看到的是完整状态
        this.w28$crystalBiome = crystal;
        this.w28$fallback = fallback;
        this.w28$resolved = true;
    }
}
