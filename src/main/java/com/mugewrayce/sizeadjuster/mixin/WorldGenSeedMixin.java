package com.mugewrayce.sizeadjuster.mixin;

import com.mugewrayce.sizeadjuster.worldgen.WorldGenManaGate;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * W29：在 {@link MinecraftServer#createLevels()} 之前装入主世界种子。
 *
 * <p>{@code ServerLevelEvents.LOAD} 在 {@code ChunkMap} / 结构状态之后才触发，实测
 * 第一次 {@code getNoiseBiome} 会早于它（日志里 installed=false）。这里提前到
 * {@code createLevels} 的 HEAD，保证 spawn / 结构采样时独立区域场已经可用。</p>
 */
@Mixin(MinecraftServer.class)
public abstract class WorldGenSeedMixin {

    @Inject(method = "createLevels", at = @At("HEAD"))
    private void w29$installSeedBeforeLevels(CallbackInfo ci) {
        MinecraftServer server = (MinecraftServer) (Object) this;
        WorldGenManaGate.install(server.getWorldGenSettings().options().seed());
    }
}
