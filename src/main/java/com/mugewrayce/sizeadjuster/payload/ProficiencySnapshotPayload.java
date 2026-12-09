package com.mugewrayce.sizeadjuster.payload;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 玩家魔法熟练度快照（W25，S2C）。
 *
 * <p>由感知水晶方块的 {@code useWithoutItem} 在服务端读取 {@code ProficiencyStore} 后发送；
 * 客户端收到即打开只读的熟练度界面。{@code infinity=true} 表示当前角色是 icefair
 * （不累计熟练度，界面显示 ∞）。</p>
 */
public record ProficiencySnapshotPayload(int pointLine, int sustained, int formationSkill,
                                         boolean infinity) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<ProficiencySnapshotPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(
                    SizeAdjusterMod.MOD_ID, "proficiency_snapshot"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ProficiencySnapshotPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.INT, ProficiencySnapshotPayload::pointLine,
                    ByteBufCodecs.INT, ProficiencySnapshotPayload::sustained,
                    ByteBufCodecs.INT, ProficiencySnapshotPayload::formationSkill,
                    ByteBufCodecs.BOOL, ProficiencySnapshotPayload::infinity,
                    ProficiencySnapshotPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(TYPE, STREAM_CODEC);
    }
}
