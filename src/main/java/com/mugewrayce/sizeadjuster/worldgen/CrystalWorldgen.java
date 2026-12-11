package com.mugewrayce.sizeadjuster.worldgen;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * 水晶块的世界生成注入（W20；W23 删除海平面以上地表规则）。
 *
 * <p>26.1 的数据包只有 {@code configured_feature} / {@code placed_feature}，
 * 没有 {@code biome_modifier}；主世界注入走 Fabric 的 {@link BiomeModifications}：</p>
 * <ul>
 *   <li>{@code crystal_block_underground}：地下矿团，每区块 5 次尝试、每次稀有度 1/25、
 *       高度 0~120（相对世界底部），矿团 3 方块。</li>
 * </ul>
 *
 * <p><b>W23 起不再有“海平面以上地表”规则</b>：该规则原本要求生成块不得暴露于空气，
 * 实现成本与可读性都不划算，整条删除；水晶块只在海平面以下的地下生成。</p>
 *
 * <p>只加在主世界（{@link BiomeSelectors#foundInOverworld()}），下界 / 末地不生成。</p>
 */
public final class CrystalWorldgen {

    private CrystalWorldgen() {
    }

    public static void register() {
        BiomeModifications.addFeature(
                BiomeSelectors.foundInOverworld(),
                GenerationStep.Decoration.UNDERGROUND_ORES,
                key("crystal_block_underground"));
        // W29：种子由 WorldGenSeedMixin 在 MinecraftServer.createLevels() 之前装入，
        // 保证 ChunkMap / 结构状态 / spawn 的第一次 getNoiseBiome 就能使用独立区域场
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> WorldGenManaGate.uninstall());
        SizeAdjusterMod.LOGGER.info(
                "富集洞穴独立生成：高魔力最大直径 {} / 最小 {}，纵向 {}~{}，zone 概率 {}；"
                        + "低魔力最大直径 {} / 最小 {}，纵向最大 {}，概率按魔力 0.02/0.025/0.04/0.05",
                CrystalCaveZoneField.MAX_DIAMETER, CrystalCaveZoneField.MIN_DIAMETER,
                CrystalCaveZoneField.MIN_Y, CrystalCaveZoneField.MAX_Y,
                CrystalCaveZoneField.HIGH_ZONE_CHANCE,
                CrystalCaveZoneField.LOW_MAX_DIAMETER, CrystalCaveZoneField.LOW_MIN_DIAMETER,
                CrystalCaveZoneField.LOW_MAX_HEIGHT);
        SizeAdjusterMod.LOGGER.info(
                "感知水晶：高魔力 50% / 低魔力 20%，只生成在魔法水晶块上");
    }

    private static ResourceKey<PlacedFeature> key(String id) {
        return ResourceKey.create(Registries.PLACED_FEATURE,
                Identifier.fromNamespaceAndPath(SizeAdjusterMod.MOD_ID, id));
    }
}
