package com.mugewrayce.sizeadjuster.registry;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.worldgen.CrystalRichCaveFeature;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/**
 * 世界生成 Feature 注册（W25）。
 *
 * <p>26.4 起 Feature 实例由数据包 JSON 按类型解码；{@code crystal_rich_zone} 的自定义
 * Feature 类型必须先在这里注册到 {@link BuiltInRegistries#FEATURE_TYPE}，worldgen
 * feature JSON 才能解析。注册时机放在 {@code ModRegistry.register()} 最前，
 * 早于数据包加载。</p>
 */
public final class FeatureRegistry {

    private FeatureRegistry() {
    }

    public static void register() {
        Registry.register(BuiltInRegistries.FEATURE_TYPE,
                Identifier.fromNamespaceAndPath(SizeAdjusterMod.MOD_ID, "crystal_rich_zone"),
                CrystalRichCaveFeature.CODEC);
    }
}
