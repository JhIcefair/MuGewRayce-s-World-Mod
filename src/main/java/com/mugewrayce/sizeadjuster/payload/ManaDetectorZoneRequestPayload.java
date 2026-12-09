package com.mugewrayce.sizeadjuster.payload;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.worldgen.CrystalRichCaveFeature;
import com.mojang.datafixers.util.Pair;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;

/**
 * 富集区探测请求（W25，C2S，无字段）。
 *
 * <p>客户端在主手探测器 + 开关开启时右键发送；服务端重新校验主手后，用
 * {@link BiomeSource#findClosestBiome3d} 在 <b>6400 格</b>内找最近的
 * {@code crystal_rich_cave}（水平 32 / 垂直 64 采样，与 {@code /locate biome} 同量级），
 * 再回 {@link ManaDetectorZoneResultPayload}。找不到就回 {@code found=false}。</p>
 */
public record ManaDetectorZoneRequestPayload() implements CustomPacketPayload {

    /** 搜索半径（格，400 区块）。 */
    public static final int SEARCH_RADIUS = 6400;
    /** 水平采样步长。 */
    public static final int HORIZONTAL_STEP = 32;
    /** 垂直采样步长。 */
    public static final int VERTICAL_STEP = 64;

    private static final ManaDetectorZoneRequestPayload INSTANCE = new ManaDetectorZoneRequestPayload();

    public static final CustomPacketPayload.Type<ManaDetectorZoneRequestPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(
                    SizeAdjusterMod.MOD_ID, "mana_detector_zone_request"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ManaDetectorZoneRequestPayload> STREAM_CODEC =
            StreamCodec.unit(INSTANCE);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(TYPE, STREAM_CODEC);
        ServerPlayNetworking.registerGlobalReceiver(TYPE, ManaDetectorZoneRequestPayload::handle);
    }

    private static void handle(ManaDetectorZoneRequestPayload payload, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer player = context.player();
            if (!player.getMainHandItem().is(MagicItems.manaDetector)) {
                return;
            }
            if (!(player.level() instanceof ServerLevel level)) {
                return;
            }
            BlockPos found = findZone(level, player.blockPosition());
            ServerPlayNetworking.send(player, found == null
                    ? new ManaDetectorZoneResultPayload(false, 0, 0, 0)
                    : new ManaDetectorZoneResultPayload(true,
                            found.getX(), found.getY(), found.getZ()));
        });
    }

    /** 找不到或 biome source 不支持时返回 null；异常不外抛（右键不能崩游戏）。 */
    private static BlockPos findZone(ServerLevel level, BlockPos origin) {
        BiomeSource source = level.getChunkSource().getGenerator().getBiomeSource();
        try {
            Pair<BlockPos, Holder<Biome>> result = source.findClosestBiome3d(
                    origin, SEARCH_RADIUS, HORIZONTAL_STEP, VERTICAL_STEP,
                    holder -> holder.is(CrystalRichCaveFeature.CRYSTAL_RICH_CAVE),
                    level.getChunkSource().randomState().sampler(),
                    level);
            return result == null ? null : result.getFirst();
        } catch (RuntimeException e) {
            SizeAdjusterMod.LOGGER.warn("富集区查找失败：{}", e.toString());
            return null;
        }
    }
}
