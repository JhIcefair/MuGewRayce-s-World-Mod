package com.mugewrayce.sizeadjuster.registry;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.worldgen.CrystalRichCaveFeature;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * 世界生成 Feature 注册（W25）。
 *
 * <p>数据包 JSON 只能引用<b>已注册</b>的 Feature；{@code crystal_rich_zone} 的自定义
 * Feature 必须先在这里注册到 {@link BuiltInRegistries#FEATURE}，configured / placed
 * feature JSON 才能解析。注册时机放在 {@code ModRegistry.register()} 最前，
 * 早于数据包加载。</p>
 */
public final class FeatureRegistry {

    /** 富集洞穴区块特征（水晶簇 + 感知水晶）。 */
    public static Feature<NoneFeatureConfiguration> CRYSTAL_RICH_ZONE;

    private FeatureRegistry() {
    }

    public static void register() {
        ResourceKey<Feature<?>> key = ResourceKey.create(
                Registries.FEATURE,
                Identifier.fromNamespaceAndPath(SizeAdjusterMod.MOD_ID, "crystal_rich_zone"));
        CRYSTAL_RICH_ZONE = Registry.register(BuiltInRegistries.FEATURE, key, new CrystalRichCaveFeature());
    }
}
