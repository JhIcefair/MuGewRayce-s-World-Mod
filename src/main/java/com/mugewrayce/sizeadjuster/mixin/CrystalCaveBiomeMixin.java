package com.mugewrayce.sizeadjuster.mixin;

import com.mojang.datafixers.util.Either;
import com.mojang.datafixers.util.Pair;
import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.worldgen.CrystalCaveBiomeHolder;
import com.mugewrayce.sizeadjuster.worldgen.CrystalCaveZoneField;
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
import java.util.stream.Stream;

/**
 * W29：富集洞穴独立生成入口。
 *
 * <p>不再改写原版 multi-noise 参数点；在 {@link MultiNoiseBiomeSource#getNoiseBiome(int, int, int, Climate.Sampler)}
 * 的最前面按 {@link CrystalCaveZoneField} 判定：</p>
 *
 * <ul>
 *   <li>只对主世界（参数表里含 {@code lush_caves}）生效；下界 / 末地不处理；</li>
 *   <li>{@link WorldGenManaGate} 未装入时不处理；区块最大魔力值 {@code < 10000} 时
 *       {@link CrystalCaveZoneField} 不会给出 zone；50000 以上 / 以下分别走大 zone / 小 zone；</li>
 *   <li>命中 zone 时直接返回 {@code crystal_rich_cave}，否则走原版逻辑；</li>
 *   <li>把 crystal holder 追加进 {@code possibleBiomes}，避免它不在群系集合里。</li>
 * </ul>
 *
 * <p>W35：不再在这里单独要求 {@code >= 50000}；低魔力 zone（1 万~5 万）也由区域场判定，
 * 否则低魔力富集区永远进不了群系层。</p>
 *
 * <p>这样繁茂洞穴与滴水石洞穴的参数点完全不动；zone 外它们仍是原版，zone 内才由本模组覆盖。</p>
 */
@Mixin(MultiNoiseBiomeSource.class)
public abstract class CrystalCaveBiomeMixin {

    @Shadow
    @Final
    private Either<Climate.ParameterList<Holder<Biome>>,
            Holder<MultiNoiseBiomeSourceParameterList>> parameters;

    @Unique
    private volatile Boolean w29$overworld;

    @Inject(method = "getNoiseBiome(IIILnet/minecraft/world/level/biome/Climate$Sampler;)"
            + "Lnet/minecraft/core/Holder;",
            at = @At("HEAD"), cancellable = true)
    private void w29$useIndependentZone(int quartX, int quartY, int quartZ,
                                        Climate.Sampler sampler,
                                        CallbackInfoReturnable<Holder<Biome>> cir) {
        if (!WorldGenManaGate.isInstalled() || !this.w29$isOverworld()) {
            return;
        }
        if (!CrystalCaveZoneField.containsQuart(quartX, quartY, quartZ)) {
            return;
        }
        if (CrystalCaveZoneField.markFirstHit()) {
            SizeAdjusterMod.LOGGER.info("富集洞穴独立区首次命中：quart {},{}", quartX, quartZ);
        }
        Holder<Biome> crystal = CrystalCaveBiomeHolder.get();
        if (crystal != null) {
            cir.setReturnValue(crystal);
        }
    }

    @Inject(method = "collectPossibleBiomes", at = @At("RETURN"), cancellable = true)
    private void w29$addCrystalToPossibleBiomes(
            CallbackInfoReturnable<Stream<Holder<Biome>>> cir) {
        if (!this.w29$isOverworld()) {
            return;
        }
        Holder<Biome> crystal = CrystalCaveBiomeHolder.get();
        if (crystal == null) {
            return;
        }
        cir.setReturnValue(Stream.concat(cir.getReturnValue(), Stream.of(crystal)));
    }

    /** 参数表里含 {@code lush_caves} 即视为主世界 source；nether / end 不会含。 */
    @Unique
    private boolean w29$isOverworld() {
        Boolean cached = this.w29$overworld;
        if (cached != null) {
            return cached;
        }
        if (this.parameters == null) {
            return false;
        }
        boolean overworld = false;
        List<Pair<Climate.ParameterPoint, Holder<Biome>>> values = this.parameters
                .map(Climate.ParameterList::values,
                        holder -> holder.value().parameters().values());
        for (Pair<Climate.ParameterPoint, Holder<Biome>> pair : values) {
            ResourceKey<Biome> key = pair.getSecond().unwrapKey().orElse(null);
            if (Biomes.LUSH_CAVES.equals(key)) {
                overworld = true;
                break;
            }
        }
        this.w29$overworld = overworld;
        return overworld;
    }
}
