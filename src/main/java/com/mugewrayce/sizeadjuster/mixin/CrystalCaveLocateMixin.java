package com.mugewrayce.sizeadjuster.mixin;

import com.mojang.datafixers.util.Pair;
import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.worldgen.CrystalCaveBiomeHolder;
import com.mugewrayce.sizeadjuster.worldgen.CrystalCaveZoneField;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

/**
 * W36：让 {@code /locate biome mugewrayce-mod:crystal_rich_cave} 使用精确的 zone 场。
 *
 * <p>原版 {@code findClosestBiome3d} 从玩家 y 起每 64 格采样一次，会直接跨过 y=13~59 的
 * 富集区；低魔力小 zone 也会被 32/64 的粗网格漏掉。这里只在 predicate 接受
 * {@code crystal_rich_cave} 时接管，仍返回“任意档”的最近 zone，不提供仅高魔力过滤；
 * 其它群系的 locate 完全走原版。</p>
 */
@Mixin(BiomeSource.class)
public abstract class CrystalCaveLocateMixin {

    @Inject(method = "findClosestBiome3d", at = @At("HEAD"), cancellable = true)
    private void w36$exactCrystalZone(BlockPos origin, int radius,
                                      int horizontalStep, int verticalStep,
                                      Predicate<Holder<Biome>> predicate,
                                      RandomState randomState, LevelReader level,
                                      CallbackInfoReturnable<Pair<BlockPos, Holder<Biome>>> cir) {
        Holder<Biome> crystal = CrystalCaveBiomeHolder.get();
        if (crystal == null || predicate == null || !predicate.test(crystal)) {
            return;
        }
        if (!(level instanceof ServerLevel serverLevel)
                || !serverLevel.dimension().equals(Level.OVERWORLD)) {
            return;
        }
        // 只接管“精确 crystal_rich_cave”查询；如果 predicate 连繁茂洞穴也接受，
        // 说明这是 /locate biome #is_cave 之类的宽标签，不能把最近的富集区当成最近的洞穴。
        Holder<Biome> lush = serverLevel.registryAccess()
                .lookupOrThrow(Registries.BIOME)
                .getOrThrow(Biomes.LUSH_CAVES);
        if (predicate.test(lush)) {
            return;
        }
        BlockPos found;
        try {
            found = CrystalCaveZoneField.findNearest(origin, radius, false);
        } catch (RuntimeException e) {
            SizeAdjusterMod.LOGGER.warn("富集区 /locate 精确查找失败，回退原版：{}", e.toString());
            return;
        }
        if (found != null) {
            cir.setReturnValue(Pair.of(found, crystal));
        }
    }
}
