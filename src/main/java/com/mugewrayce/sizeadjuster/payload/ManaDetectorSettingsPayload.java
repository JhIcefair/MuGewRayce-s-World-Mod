package com.mugewrayce.sizeadjuster.payload;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.magic.mana.ManaDetectorSettingsStore;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/**
 * 魔力值探测器三项状态（W36，S2C）。
 *
 * <p>进服时由服务端按存档里的该玩家记录下发；客户端收到后覆盖本地缓存。
 * 状态本身只存在世界存档，不再写 {@code config/mugewrayce-mod-client.properties}。</p>
 */
public record ManaDetectorSettingsPayload(boolean hud, boolean zone, boolean highOnly)
        implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<ManaDetectorSettingsPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(
                    SizeAdjusterMod.MOD_ID, "mana_detector_settings"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ManaDetectorSettingsPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.BOOL, ManaDetectorSettingsPayload::hud,
                    ByteBufCodecs.BOOL, ManaDetectorSettingsPayload::zone,
                    ByteBufCodecs.BOOL, ManaDetectorSettingsPayload::highOnly,
                    ManaDetectorSettingsPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(TYPE, STREAM_CODEC);
    }

    /** 把该玩家在存档里的状态发回客户端。 */
    public static void sync(ServerPlayer player) {
        if (player == null) {
            return;
        }
        ManaDetectorSettingsStore.State state = ManaDetectorSettingsStore.get(player.getUUID());
        ServerPlayNetworking.send(player, new ManaDetectorSettingsPayload(
                state.hud(), state.zone(), state.highOnly()));
    }
}
