package com.mugewrayce.sizeadjuster.payload;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 富集区探测结果（W25；W26 带回请求序号）。
 *
 * <p>{@code found=false} 时客户端 action bar 提示“附近没有富集区”；
 * {@code found=true} 时客户端记住目标点，在准星上方按当前视线显示
 * {@code A / ^ / < / > / V} 指向符号。</p>
 *
 * <p>W26：{@code seq} 与请求一致；客户端只采用 {@code seq == pendingSeq} 的回包，
 * 过期的回包直接丢弃（不画符号、也不弹“没有富集区”的提示）。</p>
 */
public record ManaDetectorZoneResultPayload(int seq, boolean found, int x, int y, int z)
        implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<ManaDetectorZoneResultPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(
                    SizeAdjusterMod.MOD_ID, "mana_detector_zone_result"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ManaDetectorZoneResultPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.INT, ManaDetectorZoneResultPayload::seq,
                    ByteBufCodecs.BOOL, ManaDetectorZoneResultPayload::found,
                    ByteBufCodecs.INT, ManaDetectorZoneResultPayload::x,
                    ByteBufCodecs.INT, ManaDetectorZoneResultPayload::y,
                    ByteBufCodecs.INT, ManaDetectorZoneResultPayload::z,
                    ManaDetectorZoneResultPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(TYPE, STREAM_CODEC);
    }
}
