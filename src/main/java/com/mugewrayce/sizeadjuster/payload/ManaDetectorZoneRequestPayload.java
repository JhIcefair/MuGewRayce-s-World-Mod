package com.mugewrayce.sizeadjuster.payload;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.worldgen.CrystalCaveZoneField;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/**
 * 富集区探测请求（W25；W26 加序号；W35 加“仅高魔力值区域”）。
 *
 * <p>客户端在主手探测器 + 开关开启时右键发送；服务端重新校验主手后：</p>
 *
 * <ul>
 *   <li>默认（{@code highOnly=false}）：用 {@link CrystalCaveZoneField#findNearest} 在
 *       <b>6400 格</b>内找最近的富集区 zone，高低魔力都算；</li>
 *   <li>{@code highOnly=true}：同一入口只保留 {@code >= 50000} 的 zone；</li>
 *   <li>找不到回 {@code found=false}。</li>
 * </ul>
 *
 * <p>W36：不再走原版 {@code findClosestBiome3d}。它的纵向步长 64 会从玩家 y 直接跨过
 * 13~59 的 zone；低魔力小 zone 也会被 32/64 的采样网格漏掉。</p>
 *
 * <p>W26：每次右键都是一个<b>独立的新探测</b>。{@code seq} 由客户端自增，服务端原样回填到
 * 结果包；客户端只采用与最后一次请求序号相同的回包，避免连点时旧结果覆盖新结果。服务端
 * 仍然每次都重新查找，不缓存。</p>
 */
public record ManaDetectorZoneRequestPayload(int seq, boolean highOnly)
        implements CustomPacketPayload {

    /** 搜索半径（格，400 区块）。 */
    public static final int SEARCH_RADIUS = 6400;

    public static final CustomPacketPayload.Type<ManaDetectorZoneRequestPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(
                    SizeAdjusterMod.MOD_ID, "mana_detector_zone_request"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ManaDetectorZoneRequestPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.INT, ManaDetectorZoneRequestPayload::seq,
                    ByteBufCodecs.BOOL, ManaDetectorZoneRequestPayload::highOnly,
                    ManaDetectorZoneRequestPayload::new);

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
            BlockPos found = level.dimension().equals(Level.OVERWORLD)
                    ? findZone(player.blockPosition(), payload.highOnly())
                    : null;
            ServerPlayNetworking.send(player, found == null
                    ? new ManaDetectorZoneResultPayload(payload.seq(), false, 0, 0, 0)
                    : new ManaDetectorZoneResultPayload(payload.seq(), true,
                            found.getX(), found.getY(), found.getZ()));
        });
    }

    /** 任何 / 仅高魔力富集区；找不到返回 null。 */
    private static BlockPos findZone(BlockPos origin, boolean highOnly) {
        try {
            return CrystalCaveZoneField.findNearest(origin, SEARCH_RADIUS, highOnly);
        } catch (RuntimeException e) {
            SizeAdjusterMod.LOGGER.warn("富集区查找失败：{}", e.toString());
            return null;
        }
    }
}
