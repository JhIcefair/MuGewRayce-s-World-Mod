package com.mugewrayce.sizeadjuster.magic.mana;

import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.data.AtomicJson;
import com.mugewrayce.sizeadjuster.data.ModDataPaths;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 魔力值探测器三项状态的存档级持久化（W36）。
 *
 * <p>文件：{@code <world>/data/mugewrayce-mod/mana_detector.json}</p>
 *
 * <pre>
 * { "<uuid>": { "hud": true, "zone": false, "highOnly": false } }
 * </pre>
 *
 * <p>与客户端的 {@code ManaDetectorSettings} 不同：这里是每个存档一份、按玩家 UUID 分开，
 * 换存档不会串。进服时由网络包同步到客户端；客户端改动走 C2S 回写。
 * 载入 / 停止 / 每 100 tick 批量写盘的方式与 {@code ProficiencyStore} 一致。</p>
 */
public final class ManaDetectorSettingsStore {

    /** 延迟写盘间隔（tick）。 */
    public static final int SAVE_INTERVAL_TICKS = 100;

    /** 三项状态；默认 HUD 开、富集区探测关、仅高魔力关。 */
    public record State(boolean hud, boolean zone, boolean highOnly) {
        public static final State DEFAULT = new State(true, false, false);
    }

    private static final Map<UUID, Row> CACHE = new HashMap<>();
    private static Path filePath;
    private static boolean dirty;
    private static int dirtyTicks;

    private ManaDetectorSettingsStore() {
    }

    public static void load(MinecraftServer server) {
        Path file = ModDataPaths.manaDetectorFile(server.getWorldPath(LevelResource.DATA));
        Map<UUID, Row> parsed = new HashMap<>();
        try {
            Map<String, Row> raw = AtomicJson.read(file,
                    new TypeToken<Map<String, Row>>() {
                    }.getType());
            if (raw != null) {
                for (Map.Entry<String, Row> entry : raw.entrySet()) {
                    UUID uuid = parseUuid(entry.getKey());
                    if (uuid == null) {
                        continue;
                    }
                    Row row = entry.getValue();
                    parsed.put(uuid, row == null ? new Row() : row);
                }
            }
        } catch (IOException | JsonParseException e) {
            SizeAdjusterMod.LOGGER.warn("探测器状态读取失败，按默认值继续（下次写入重建）：{}", e.toString());
            parsed.clear();
        }
        synchronized (CACHE) {
            CACHE.clear();
            CACHE.putAll(parsed);
            filePath = file;
            dirty = false;
            dirtyTicks = 0;
        }
        SizeAdjusterMod.LOGGER.info("探测器状态已载入 {} 条（{}）", parsed.size(), file);
    }

    public static void save(MinecraftServer server) {
        synchronized (CACHE) {
            filePath = ModDataPaths.manaDetectorFile(server.getWorldPath(LevelResource.DATA));
        }
        writeNow();
    }

    public static void tick(MinecraftServer server) {
        synchronized (CACHE) {
            if (!dirty) {
                return;
            }
            if (++dirtyTicks < SAVE_INTERVAL_TICKS) {
                return;
            }
            dirtyTicks = 0;
            dirty = false;
        }
        writeNow();
    }

    public static void clearAll() {
        synchronized (CACHE) {
            CACHE.clear();
            filePath = null;
            dirty = false;
            dirtyTicks = 0;
        }
    }

    /** 读该玩家的状态；没有记录返回默认值。 */
    public static State get(UUID uuid) {
        if (uuid == null) {
            return State.DEFAULT;
        }
        synchronized (CACHE) {
            Row row = CACHE.get(uuid);
            return row == null ? State.DEFAULT : row.toState();
        }
    }

    /** 写该玩家的状态并标脏。 */
    public static void set(UUID uuid, boolean hud, boolean zone, boolean highOnly) {
        if (uuid == null) {
            return;
        }
        synchronized (CACHE) {
            Row row = CACHE.computeIfAbsent(uuid, key -> new Row());
            row.hud = hud;
            row.zone = zone;
            row.highOnly = highOnly;
            dirty = true;
        }
    }

    private static void writeNow() {
        Map<String, Row> raw;
        Path target;
        synchronized (CACHE) {
            target = filePath;
            if (target == null) {
                return;
            }
            raw = new HashMap<>();
            for (Map.Entry<UUID, Row> entry : CACHE.entrySet()) {
                raw.put(entry.getKey().toString(), entry.getValue().copy());
            }
        }
        try {
            AtomicJson.write(target, raw);
        } catch (IOException e) {
            synchronized (CACHE) {
                dirty = true;
            }
            SizeAdjusterMod.LOGGER.warn("探测器状态写入失败（内存已保留）：{}", e.toString());
        }
    }

    private static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException | NullPointerException e) {
            SizeAdjusterMod.LOGGER.debug("探测器状态中的非法 UUID 键已忽略：{}", value);
            return null;
        }
    }

    /** 存档行；Boolean 用来区分“字段缺失”与显式 false。 */
    private static final class Row {
        private Boolean hud;
        private Boolean zone;
        private Boolean highOnly;

        private State toState() {
            return new State(
                    this.hud == null ? State.DEFAULT.hud() : this.hud,
                    this.zone == null ? State.DEFAULT.zone() : this.zone,
                    this.highOnly == null ? State.DEFAULT.highOnly() : this.highOnly);
        }

        private Row copy() {
            Row row = new Row();
            row.hud = this.hud;
            row.zone = this.zone;
            row.highOnly = this.highOnly;
            return row;
        }
    }
}
