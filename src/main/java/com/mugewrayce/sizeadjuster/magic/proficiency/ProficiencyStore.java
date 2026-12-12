package com.mugewrayce.sizeadjuster.magic.proficiency;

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
 * 玩家魔法熟练度持久化（W25）。
 *
 * <p>写入 {@code <world>/data/mugewrayce-mod/proficiency.json}，结构：</p>
 *
 * <pre>
 * { "<uuid>": { "point": 0, "lineSingle": 0, "lineSustained": 0, "formation": 0, "skill": 0 } }
 * </pre>
 *
 * <p>W36 起按五种使用模式各存一份；旧三池字段不再读取，旧值不会迁移。</p>
 *
 * <p>服务器启动（{@code SERVER_STARTED}）载入，停止（{@code SERVER_STOPPING}）写一次；
 * 运行期只标脏，由 {@link #tick(MinecraftServer)} 每 100 tick（5 秒）批量落盘，
 * <b>不是每命中都写盘</b>。损坏文件宽容处理：记日志、空表、下次写重建。
 * 死亡 / 换角色 / 退出重进都不清空。</p>
 */
public final class ProficiencyStore {

    /** 延迟写盘间隔（tick）。 */
    public static final int SAVE_INTERVAL_TICKS = 100;

    private static final Map<UUID, Row> CACHE = new HashMap<>();
    private static Path filePath;
    private static boolean dirty;
    private static int dirtyTicks;

    private ProficiencyStore() {
    }

    /** 服务器启动时载入；损坏 / 缺失都按空表继续。 */
    public static void load(MinecraftServer server) {
        Path file = ModDataPaths.proficiencyFile(server.getWorldPath(LevelResource.DATA));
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
                    parsed.put(uuid, row == null ? new Row() : row.sanitized());
                }
            }
        } catch (IOException | JsonParseException e) {
            SizeAdjusterMod.LOGGER.warn("熟练度存档读取失败，按空表继续（下次写入重建）：{}", e.toString());
            parsed.clear();
        }
        synchronized (CACHE) {
            CACHE.clear();
            CACHE.putAll(parsed);
            filePath = file;
            dirty = false;
            dirtyTicks = 0;
        }
        SizeAdjusterMod.LOGGER.info("熟练度存档已载入 {} 条（{}）", parsed.size(), file);
    }

    /** 服务器停止时立即写一次。 */
    public static void save(MinecraftServer server) {
        synchronized (CACHE) {
            filePath = ModDataPaths.proficiencyFile(server.getWorldPath(LevelResource.DATA));
        }
        writeNow();
    }

    /** 每个服务端 tick 调用：标脏后每 {@link #SAVE_INTERVAL_TICKS} tick 写一次。 */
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

    /** 服务器停止后清空内存。 */
    public static void clearAll() {
        synchronized (CACHE) {
            CACHE.clear();
            filePath = null;
            dirty = false;
            dirtyTicks = 0;
        }
    }

    /** 读某个池的累计值；未知玩家为 0。 */
    public static int get(UUID uuid, ProficiencyPool pool) {
        if (uuid == null || pool == null) {
            return 0;
        }
        synchronized (CACHE) {
            Row row = CACHE.get(uuid);
            return row == null ? 0 : row.get(pool);
        }
    }

    /** 加值并返回新累计值（不会低于 0）。 */
    public static int add(UUID uuid, ProficiencyPool pool, int amount) {
        if (uuid == null || pool == null) {
            return 0;
        }
        synchronized (CACHE) {
            Row row = CACHE.computeIfAbsent(uuid, key -> new Row());
            int updated = Math.max(0, row.get(pool) + amount);
            row.set(pool, updated);
            dirty = true;
            return updated;
        }
    }

    /** 五个池的快照（顺序同 {@link ProficiencyPool#values()}）。 */
    public static int[] snapshot(UUID uuid) {
        int[] values = new int[ProficiencyPool.values().length];
        if (uuid == null) {
            return values;
        }
        synchronized (CACHE) {
            Row row = CACHE.get(uuid);
            if (row != null) {
                row.writeTo(values);
            }
        }
        return values;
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
                dirty = true; // 写失败保留脏标记，下个 5 秒再试
            }
            SizeAdjusterMod.LOGGER.warn("熟练度存档写入失败（内存已保留）：{}", e.toString());
        }
    }

    private static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException | NullPointerException e) {
            SizeAdjusterMod.LOGGER.debug("熟练度存档中的非法 UUID 键已忽略：{}", value);
            return null;
        }
    }

    /** 存档行（Gson 直接读写字段）。 */
    private static final class Row {
        private int point;
        private int lineSingle;
        private int lineSustained;
        private int formation;
        private int skill;

        private int get(ProficiencyPool pool) {
            return switch (pool) {
                case POINT -> this.point;
                case LINE_SINGLE -> this.lineSingle;
                case LINE_SUSTAINED -> this.lineSustained;
                case FORMATION -> this.formation;
                case SKILL -> this.skill;
            };
        }

        private void set(ProficiencyPool pool, int value) {
            switch (pool) {
                case POINT -> this.point = value;
                case LINE_SINGLE -> this.lineSingle = value;
                case LINE_SUSTAINED -> this.lineSustained = value;
                case FORMATION -> this.formation = value;
                case SKILL -> this.skill = value;
            }
        }

        private void writeTo(int[] values) {
            values[ProficiencyPool.POINT.ordinal()] = this.point;
            values[ProficiencyPool.LINE_SINGLE.ordinal()] = this.lineSingle;
            values[ProficiencyPool.LINE_SUSTAINED.ordinal()] = this.lineSustained;
            values[ProficiencyPool.FORMATION.ordinal()] = this.formation;
            values[ProficiencyPool.SKILL.ordinal()] = this.skill;
        }

        private Row sanitized() {
            Row row = new Row();
            row.point = Math.max(0, this.point);
            row.lineSingle = Math.max(0, this.lineSingle);
            row.lineSustained = Math.max(0, this.lineSustained);
            row.formation = Math.max(0, this.formation);
            row.skill = Math.max(0, this.skill);
            return row;
        }

        private Row copy() {
            Row row = new Row();
            row.point = this.point;
            row.lineSingle = this.lineSingle;
            row.lineSustained = this.lineSustained;
            row.formation = this.formation;
            row.skill = this.skill;
            return row;
        }
    }
}
