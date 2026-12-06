package com.mugewrayce.sizeadjuster.payload;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.magic.mana.ManaProbe;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

/**
 * 魔力值探测器请求（C2S，W12；W24 改即时回包 + 主手或副手）。
 *
 * <p>客户端每秒发送一次“当前所在区块”；服务端校验主手<b>或</b>副手是探测器、中心区块与玩家
 * 当前位置不过分偏离后，<b>立刻</b> {@link ManaProbe#sample} 并回
 * {@link ManaDetectorResultPayload}——不再排队 3 秒、不再播音效，也不打开任何界面。</p>
 */
public record ManaDetectorRequestPayload(int centerChunkX, int centerChunkZ)
        implements CustomPacketPayload {

    /** 允许请求中心与玩家当前区块的最大偏差（防异常请求）。 */
    public static final int MAX_CHUNK_DISTANCE = 8;

    public static final CustomPacketPayload.Type<ManaDetectorRequestPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(
                    SizeAdjusterMod.MOD_ID, "mana_detector_request"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ManaDetectorRequestPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.INT, ManaDetectorRequestPayload::centerChunkX,
                    ByteBufCodecs.INT, ManaDetectorRequestPayload::centerChunkZ,
                    ManaDetectorRequestPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(TYPE, STREAM_CODEC);
        ServerPlayNetworking.registerGlobalReceiver(TYPE, ManaDetectorRequestPayload::handle);
    }

    private static void handle(ManaDetectorRequestPayload payload, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer player = context.player();
            // W24：主手或副手拿着探测器都算
            if (!player.getMainHandItem().is(MagicItems.manaDetector)
                    && !player.getOffhandItem().is(MagicItems.manaDetector)) {
                return;
            }
            ChunkPos current = player.chunkPosition();
            if (Math.abs(payload.centerChunkX() - current.x()) > MAX_CHUNK_DISTANCE
                    || Math.abs(payload.centerChunkZ() - current.z()) > MAX_CHUNK_DISTANCE) {
                return;
            }
            // W24：请求瞬间取样、即时回包（不再排队 3 秒，也不再播音效）
            int[] values = ManaProbe.sample(player.level(), payload.centerChunkX(), payload.centerChunkZ());
            ServerPlayNetworking.send(player, new ManaDetectorResultPayload(values, true));
        });
    }
}
