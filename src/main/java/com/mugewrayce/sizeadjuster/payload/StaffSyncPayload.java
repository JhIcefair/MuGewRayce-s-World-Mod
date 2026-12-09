package com.mugewrayce.sizeadjuster.payload;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.component.ModComponents;
import com.mugewrayce.sizeadjuster.component.StaffData;
import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.util.ComponentSync;
import com.mugewrayce.sizeadjuster.util.StaffSync;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * 普通魔法杖同步操作（W25，C2S）。
 *
 * <p>I 键界面右上角的两个按钮：{@link #ACTION_TOGGLE_AUTO} 切换该法杖的
 * {@code autoSync}，{@link #ACTION_MANUAL} 立即按身上的同编号学习证刷新一次。
 * 服务端重新校验主手是普通魔法杖后再写组件 / 同步；客户端不直接改组件。</p>
 */
public record StaffSyncPayload(int action, boolean autoSync) implements CustomPacketPayload {

    /** 切换“自动同步”开关；{@code autoSync} 为目标值。 */
    public static final int ACTION_TOGGLE_AUTO = 0;
    /** 手动同步；{@code autoSync} 忽略。 */
    public static final int ACTION_MANUAL = 1;

    public static final CustomPacketPayload.Type<StaffSyncPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(
                    SizeAdjusterMod.MOD_ID, "staff_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, StaffSyncPayload> STREAM_CODEC =
            StreamCodec.composite(
                    ByteBufCodecs.INT, StaffSyncPayload::action,
                    ByteBufCodecs.BOOL, StaffSyncPayload::autoSync,
                    StaffSyncPayload::new);

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(TYPE, STREAM_CODEC);
        ServerPlayNetworking.registerGlobalReceiver(TYPE, StaffSyncPayload::handle);
    }

    private static void handle(StaffSyncPayload payload, ServerPlayNetworking.Context context) {
        context.server().execute(() -> {
            ServerPlayer player = context.player();
            ItemStack stack = player.getMainHandItem();
            if (stack.getItem() != MagicItems.magicStaff) {
                return;
            }
            StaffData staff = stack.getOrDefault(ModComponents.STAFF_DATA, StaffData.DEFAULT);
            if (payload.action() == ACTION_TOGGLE_AUTO) {
                // 未绑定法杖也允许先设开关；绑定（bindCert）会写回 true，属预期
                stack.set(ModComponents.STAFF_DATA,
                        new StaffData(staff.boundCertNo(), staff.entries(), payload.autoSync()));
                ComponentSync.markChanged(player);
                return;
            }
            if (payload.action() == ACTION_MANUAL) {
                boolean done = StaffSync.forceSync(player, stack);
                player.sendSystemMessage(Component.translatable(done
                        ? "message.mugewrayce-mod.staff_sync.done"
                        : "message.mugewrayce-mod.staff_sync.no_cert"), true);
            }
        });
    }
}
