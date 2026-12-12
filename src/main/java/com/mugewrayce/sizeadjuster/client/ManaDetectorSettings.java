package com.mugewrayce.sizeadjuster.client;

import com.mugewrayce.sizeadjuster.payload.ManaDetectorSettingsUpdatePayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

/**
 * 魔力值探测器客户端缓存（W25；W36 改为跟随存档）。
 *
 * <p>三个开关不再写客户端 config，而是由服务端按存档保存、进服时下发：</p>
 * <ul>
 *   <li>{@code hud}：HUD 总开关，默认 <b>true</b>；</li>
 *   <li>{@code zone}：右键探测富集区，默认 <b>false</b>；</li>
 *   <li>{@code highOnly}：仅探测高魔力（{@code >= 50000}）区域，默认 <b>false</b>。</li>
 * </ul>
 *
 * <p>本类只缓存当前连接的值；切换开关时发 C2S，服务端保存后回发 S2C 覆盖。
 * 断开连接时 {@link #reset()} 回默认值，换存档不会串。</p>
 */
public final class ManaDetectorSettings {

    private static boolean hudEnabled = true;
    private static boolean zoneEnabled;
    private static boolean highOnly;

    private ManaDetectorSettings() {
    }

    public static boolean hudEnabled() {
        return hudEnabled;
    }

    public static boolean zoneEnabled() {
        return zoneEnabled;
    }

    public static boolean highOnly() {
        return highOnly;
    }

    public static void setHudEnabled(boolean enabled) {
        hudEnabled = enabled;
        push();
    }

    public static void setZoneEnabled(boolean enabled) {
        zoneEnabled = enabled;
        push();
    }

    public static void setHighOnly(boolean enabled) {
        highOnly = enabled;
        push();
    }

    /** 服务端同步 / 回写后覆盖本地缓存。 */
    public static void apply(boolean hud, boolean zone, boolean highOnly) {
        hudEnabled = hud;
        zoneEnabled = zone;
        highOnly = highOnly;
    }

    /** 断开连接 / 未进入世界时回到默认值。 */
    public static void reset() {
        hudEnabled = true;
        zoneEnabled = false;
        highOnly = false;
    }

    private static void push() {
        if (Minecraft.getInstance().getConnection() == null) {
            return;
        }
        ClientPlayNetworking.send(new ManaDetectorSettingsUpdatePayload(
                hudEnabled, zoneEnabled, highOnly));
    }
}
