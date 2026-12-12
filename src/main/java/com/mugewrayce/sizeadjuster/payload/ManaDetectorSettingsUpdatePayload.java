package com.mugewrayce.sizeadjuster.payload;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.item.MagicItems;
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
 * 魔力值探测器三项状态（W36，C2S）。
 *
 * <p>设置界面每次切换后发送；服务端重新校验主手仍是探测器，写入当前世界存档的
 * {@code mana_detector.json}，并回发一份 {@link ManaDetectorSettingsPayload} 让客户端
 * 以服务端结果为准。</p>
 */
public record ManaDetectorSettingsUpdatePayload(boolean hud, boolean zone, boolean highOnly)
        implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<ManaDetectorSettingsUpdatePayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(
                    SizeAdjusterMod.MOD_ID, "mana_detector_settings_update"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ManaDetectorSettingsUpdatePayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.BOOL, ManaDetectorSettingsUpdatePayload::hud,
                    ByteBufCodecs.BOOL, ManaDetectorSettingsUpdatePayload::zone,
                    ByteBufCodecs.BOOL, ManaDetectorSettingsUpdatePayload::highOnly,
                    ManaDetectorSettingsUpdatePayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(TYPE, STREAM_CODEC);
        ServerPlayNetworking.registerGlobalReceiver(TYPE, ManaDetectorSettingsUpdatePayload::handle);
    }

    private static void handle(ManaDetectorSettingsUpdatePayload payload,
                               ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer player = context.player();
            if (!player.getMainHandItem().is(MagicItems.manaDetector)) {
                return;
            }
            ManaDetectorSettingsStore.set(player.getUUID(),
                    payload.hud(), payload.zone(), payload.highOnly());
            ManaDetectorSettingsPayload.sync(player);
        });
    }
}
