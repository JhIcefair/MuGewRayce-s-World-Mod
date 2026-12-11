package com.mugewrayce.sizeadjuster.client;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 魔力值探测器的客户端本地设置（W25）。
 *
 * <p>存 {@code config/mugewrayce-mod-client.properties}，三个键：</p>
 * <ul>
 *   <li>{@code mana_detector.hud}：HUD 总开关，默认 <b>true</b>；</li>
 *   <li>{@code mana_detector.zone}：右键探测富集区，默认 <b>false</b>；</li>
 *   <li>{@code mana_detector.high_only}：仅探测高魔力（{@code >= 50000}）区域内的富集区，
 *       默认 <b>false</b>（任何富集区都探测）。</li>
 * </ul>
 *
 * <p>设置只在本机生效、不上传服务器（多人服务器每个客户端各存各的）；读写失败只记日志、
 * 继续用默认值，不抛异常。</p>
 */
public final class ManaDetectorSettings {

    private static final String FILE_NAME = "mugewrayce-mod-client.properties";
    private static final String KEY_HUD = "mana_detector.hud";
    private static final String KEY_ZONE = "mana_detector.zone";
    private static final String KEY_HIGH_ONLY = "mana_detector.high_only";

    private static boolean hudEnabled = true;
    private static boolean zoneEnabled;
    private static boolean highOnly;
    private static boolean loaded;

    private ManaDetectorSettings() {
    }

    public static boolean hudEnabled() {
        load();
        return hudEnabled;
    }

    public static boolean zoneEnabled() {
        load();
        return zoneEnabled;
    }

    public static boolean highOnly() {
        load();
        return highOnly;
    }

    public static void setHudEnabled(boolean enabled) {
        load();
        hudEnabled = enabled;
        save();
    }

    public static void setZoneEnabled(boolean enabled) {
        load();
        zoneEnabled = enabled;
        save();
    }

    public static void setHighOnly(boolean enabled) {
        load();
        highOnly = enabled;
        save();
    }

    /** 首次访问时读盘；之后只读内存。 */
    public static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        Path file = file();
        if (file == null || !Files.exists(file)) {
            return;
        }
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        } catch (IOException e) {
            SizeAdjusterMod.LOGGER.warn("探测器客户端设置读取失败，使用默认值：{}", e.toString());
            return;
        }
        hudEnabled = Boolean.parseBoolean(properties.getProperty(KEY_HUD, "true"));
        zoneEnabled = Boolean.parseBoolean(properties.getProperty(KEY_ZONE, "false"));
        highOnly = Boolean.parseBoolean(properties.getProperty(KEY_HIGH_ONLY, "false"));
    }

    private static void save() {
        Path file = file();
        if (file == null) {
            return;
        }
        Properties properties = new Properties();
        properties.setProperty(KEY_HUD, Boolean.toString(hudEnabled));
        properties.setProperty(KEY_ZONE, Boolean.toString(zoneEnabled));
        properties.setProperty(KEY_HIGH_ONLY, Boolean.toString(highOnly));
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (OutputStream out = Files.newOutputStream(file)) {
                properties.store(out, "mugewrayce-mod client settings");
            }
        } catch (IOException e) {
            SizeAdjusterMod.LOGGER.warn("探测器客户端设置写入失败（本次仍生效）：{}", e.toString());
        }
    }

    private static Path file() {
        try {
            return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
        } catch (RuntimeException e) {
            SizeAdjusterMod.LOGGER.warn("无法定位 config 目录：{}", e.toString());
            return null;
        }
    }
}
