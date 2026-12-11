package com.mugewrayce.sizeadjuster.payload;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.worldgen.CrystalCaveZoneField;
import com.mugewrayce.sizeadjuster.worldgen.CrystalRichCaveFeature;
import com.mojang.datafixers.util.Pair;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;

/**
 * 富集区探测请求（W25；W26 加序号；W35 加“仅高魔力值区域”）。
 *
 * <p>客户端在主手探测器 + 开关开启时右键发送；服务端重新校验主手后：</p>
 *
 * <ul>
 *   <li>默认（{@code highOnly=false}）：用 {@link BiomeSource#findClosestBiome3d} 在
 *       <b>6400 格</b>内找最近的 {@code crystal_rich_cave}，高低魔力富集区都算；</li>
 *   <li>{@code highOnly=true}：{@code /locate} 仍然只能找“任何富集区”，所以这里改用
 *       {@link CrystalCaveZoneField#findNearest} 逐 cell 找只属于 {@code >= 50000} 的 zone；</li>
 *   <li>找不到回 {@code found=false}。</li>
 * </ul>
 *
 * <p>W26：每次右键都是一个<b>独立的新探测</b>。{@code seq} 由客户端自增，服务端原样回填到
 * 结果包；客户端只采用与最后一次请求序号相同的回包，避免连点时旧结果覆盖新结果。服务端
 * 仍然每次都重新查找，不缓存。</p>
 */
public record ManaDetectorZoneRequestPayload(int seq, boolean highOnly)
        implements CustomPacketPayload {

    /** 搜索半径（格，400 区块）。 */
    public static final int SEARCH_RADIUS = 6400;
    /** 水平采样步长。 */
    public static final int HORIZONTAL_STEP = 32;
    /** 垂直采样步长。 */
    public static final int VERTICAL_STEP = 64;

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
            BlockPos found = payload.highOnly()
                    ? findHighZone(level, player.blockPosition())
                    : findZone(level, player.blockPosition());
            ServerPlayNetworking.send(player, found == null
                    ? new ManaDetectorZoneResultPayload(payload.seq(), false, 0, 0, 0)
                    : new ManaDetectorZoneResultPayload(payload.seq(), true,
                            found.getX(), found.getY(), found.getZ()));
        });
    }

    /** 默认：任何富集区（高低魔力都算）。找不到或 biome source 不支持时返回 null。 */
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

    /**
     * W35：仅高魔力值区域。
     *
     * <p>{@code /locate} 不支持按魔力过滤，这里直接查 zone 场：只有 {@code >= 50000} 的 zone
     * 参与距离比较。返回 zone 中心，客户端只用它的水平方向画箭头。</p>
     */
    private static BlockPos findHighZone(ServerLevel level, BlockPos origin) {
        try {
            return CrystalCaveZoneField.findNearest(origin, SEARCH_RADIUS, true);
        } catch (RuntimeException e) {
            SizeAdjusterMod.LOGGER.warn("高魔力富集区查找失败：{}", e.toString());
            return null;
        }
    }
}
