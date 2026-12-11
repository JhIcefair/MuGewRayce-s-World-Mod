package com.mugewrayce.sizeadjuster.client;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.magic.mana.ManaProbe;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorRequestPayload;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorZoneRequestPayload;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;

/**
 * 魔力值探测器 HUD（W24 基础；W25 上移 + 四向旋转 + 富集区指向）。
 *
 * <p>不打开任何界面：主手<b>或</b>副手持有探测器时，在物品栏上方显示 5×5 个区块魔力值
 * （行优先 NW→SE，中心格 = 玩家所在区块）。每 20 tick（1 秒）向服务端请求一次，
 * 服务端即时取样回包，因此移动后约 1 秒内网格中心换成新位置；不手持即清空、不再发包。</p>
 *
 * <p>W25：</p>
 * <ul>
 *   <li>网格整体再上移 {@link #EXTRA_LIFT}（40 px = 四个行距），不再压物品栏；</li>
 *   <li>按玩家面向旋转排列（索引映射，不旋转矩阵，文字保持横排）：北 0°、南 180°、
 *       东 90° 逆时针、西 270° 逆时针，使屏幕上方两行对应当前朝向前方；</li>
 *   <li>HUD 总开关见 {@link ManaDetectorSettings}：关掉后不画 5×5、不发请求；</li>
 *   <li>富集区指向：右键探测回包后，在屏幕中心按当前视线显示 {@code A / ^ / < / > / V}
 *       （W26：抬到准星上方 24 px）；
 *       W34：没找到时同一位置显示红色 {@code X}，并在准星下方限时显示
 *       “附近 6400 格范围内未找到富集区”；文字 5 秒后消失，X 仍按原规则保留到
 *       切物品 / 重扫；
 *       W35：开启“仅高魔力值区域”后只探测 {@code >= 50000} 的富集区，未找到文案改为
 *       “附近 6400 格范围内未找到高魔力值富集区”；
 *       切物品 / 丢出 / 再拿起即清空，必须重新右键。指向不受 HUD 总开关影响。</li>
 * </ul>
 */
public final class ManaDetectorHud {

    private static final Identifier ID =
            Identifier.fromNamespaceAndPath(SizeAdjusterMod.MOD_ID, "mana_detector_hud");

    private static final int COLS = 5;
    private static final int ROWS = 5;
    private static final int CELL_W = 34;
    private static final int CELL_H = 10;
    private static final int TOTAL_W = COLS * CELL_W;
    private static final int TOTAL_H = ROWS * CELL_H;

    /** W25：整体上移 40 px（4 个行距）。 */
    private static final int EXTRA_LIFT = 40;

    /** W26：指向符号抬到准星上方（px）。 */
    private static final int ZONE_MARKER_LIFT = 24;

    /** W34：未找到文字显示时长（tick）；5 秒后只保留 X 字符。 */
    private static final int NOT_FOUND_TEXT_TICKS = 100;
    /** W34：未找到文字在准星下方的偏移（px）。 */
    private static final int NOT_FOUND_TEXT_BELOW = 12;

    /** 每秒更新一次（20 tick）。 */
    private static final int REQUEST_INTERVAL_TICKS = 20;

    private static final int NO_VALUE = -1;
    private static final int BACKGROUND = 0x66000000;
    private static final int CENTER_HIGHLIGHT = 0x33FFFFFF;
    private static final int COLOR_TEXT = 0xFFFFFFFF;
    /** W34：未找到的 X 用红色，文字用黄色，比普通白色更醒目。 */
    private static final int COLOR_MISSING = 0xFFFF5555;
    private static final int COLOR_MISSING_TEXT = 0xFFFFD24A;

    /** 25 个值，-1 显示 {@code --}（还没收到回包）。 */
    private static final int[] VALUES = new int[ManaProbe.SAMPLE_SIZE];

    static {
        Arrays.fill(VALUES, NO_VALUE);
    }

    private static int countdown;
    private static boolean wasHeld;
    private static ClientLevel lastLevel;

    /** W25：富集区目标点（null = 没在显示）。 */
    private static BlockPos zoneTarget;

    /** W26：最近一次探测序号（0 = 没有在等回包）。 */
    private static int pendingSeq;
    /** W26：回包未到时为 true —— 不画旧目标，等新结果。 */
    private static boolean zonePending;
    /** W34：最近一次探测没找到（显示 X + 文字）。 */
    private static boolean zoneMissing;
    /** W34：未找到文字剩余显示 tick；到 0 后只保留 X。 */
    private static int notFoundTextTicks;
    /** W35：上一次 tick 看到的“仅高魔力值区域”开关，切换时清掉旧目标。 */
    private static boolean lastHighOnly;

    private ManaDetectorHud() {
    }

    /** 客户端初始化：注册 HUD 层 + 每秒请求。 */
    public static void register() {
        HudElementRegistry.addLast(ID, ManaDetectorHud::render);
        ClientTickEvents.END_CLIENT_TICK.register(ManaDetectorHud::tick);
    }

    /** 断开连接 / 换维度 / 死亡时清空，避免跨服务器残留。 */
    public static void reset() {
        Arrays.fill(VALUES, NO_VALUE);
        countdown = 0;
        wasHeld = false;
        lastLevel = null;
        zoneTarget = null;
        pendingSeq = 0;
        zonePending = false;
        zoneMissing = false;
        notFoundTextTicks = 0;
        lastHighOnly = false;
    }

    /** 服务端即时回包（只接受 25 个值，且只在仍手持时写入）。 */
    public static void accept(int[] values) {
        if (values == null || values.length != VALUES.length) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !isHeld(minecraft.player)) {
            return;
        }
        System.arraycopy(values, 0, VALUES, 0, VALUES.length);
    }

    /**
     * W26：开始一次新的富集区探测 —— 立刻清掉旧符号并记下序号。
     *
     * <p>在发包前调用，因此等待回包期间不画任何符号（{@link #zonePending}）；只有序号
     * 与 {@code pendingSeq} 相同的回包才会被 {@link #acceptZone} 采用。</p>
     */
    public static void beginZoneScan(int seq) {
        zoneTarget = null;
        zoneMissing = false;
        notFoundTextTicks = 0;
        pendingSeq = seq;
        zonePending = true;
    }

    /**
     * W26：富集区回包；序号不是最后一次请求的直接丢弃。
     *
     * @return 是否采用（{@code false} = 过期回包，调用方不要弹提示）
     */
    public static boolean acceptZone(int seq, boolean found, int x, int y, int z) {
        if (seq != pendingSeq) {
            return false;
        }
        zonePending = false;
        zoneMissing = !found;
        notFoundTextTicks = found ? 0 : NOT_FOUND_TEXT_TICKS;
        if (!found) {
            zoneTarget = null;
            return true;
        }
        zoneTarget = new BlockPos(x, y, z);
        return true;
    }

    private static void tick(Minecraft minecraft) {
        if (minecraft.player == null) {
            reset();
            return;
        }
        if (minecraft.level != lastLevel) {
            reset();
            lastLevel = minecraft.level;
        }
        if (!isHeld(minecraft.player)) {
            reset();
            return;
        }
        if (!ManaDetectorSettings.zoneEnabled()) {
            // 关掉富集区探测后旧目标不再保留，重新开启必须重新右键
            zoneTarget = null;
            zoneMissing = false;
            notFoundTextTicks = 0;
            pendingSeq = 0;
            zonePending = false;
        }
        boolean highOnly = ManaDetectorSettings.highOnly();
        if (highOnly != lastHighOnly) {
            // W35：切换“仅高魔力值区域”后旧目标可能不再符合条件，清掉等下一次右键
            lastHighOnly = highOnly;
            zoneTarget = null;
            zoneMissing = false;
            notFoundTextTicks = 0;
            pendingSeq = 0;
            zonePending = false;
        }
        wasHeld = true;
        if (notFoundTextTicks > 0) {
            notFoundTextTicks--;
        }
        if (!ManaDetectorSettings.hudEnabled()) {
            // W25：HUD 总开关关闭 —— 不显示、不发请求；富集区指向保留
            clearValues();
            countdown = 0;
            return;
        }
        if (countdown > 0) {
            countdown--;
            return;
        }
        countdown = REQUEST_INTERVAL_TICKS;
        ChunkPos center = minecraft.player.chunkPosition();
        ClientPlayNetworking.send(new ManaDetectorRequestPayload(center.x(), center.z()));
    }

    private static void clearValues() {
        Arrays.fill(VALUES, NO_VALUE);
    }

    private static boolean isHeld(Player player) {
        return player.getMainHandItem().is(MagicItems.manaDetector)
                || player.getOffhandItem().is(MagicItems.manaDetector);
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.options.hideGui || !isHeld(minecraft.player)) {
            return;
        }
        if (ManaDetectorSettings.hudEnabled()) {
            renderGrid(graphics, minecraft);
        }
        renderZone(graphics, minecraft);
    }

    private static void renderGrid(GuiGraphicsExtractor graphics, Minecraft minecraft) {
        int x = (graphics.guiWidth() - TOTAL_W) / 2;
        int y = graphics.guiHeight() - 22 - TOTAL_H - 4 - EXTRA_LIFT;
        graphics.fill(x - 2, y - 2, x + TOTAL_W + 2, y + TOTAL_H + 2, BACKGROUND);
        // 中心格（玩家所在区块）浅色高亮，便于对照
        graphics.fill(x + 2 * CELL_W, y + 2 * CELL_H,
                x + 3 * CELL_W, y + 3 * CELL_H, CENTER_HIGHLIGHT);
        Direction facing = Direction.fromYRot(minecraft.player.getYRot());
        for (int row = 0; row < ROWS; row++) {
            for (int col = 0; col < COLS; col++) {
                int value = VALUES[sourceIndex(row, col, facing)];
                String text = value < 0 ? "--" : Integer.toString(value);
                graphics.centeredText(minecraft.font, Component.literal(text),
                        x + col * CELL_W + CELL_W / 2, y + row * CELL_H + 1, COLOR_TEXT);
            }
        }
    }

    /**
     * W25：屏幕格 {@code (row, col)} 对应的原始数组索引（NW→SE）。
     *
     * <ul>
     *   <li>北 0°：{@code row*5 + col}；南 180°：{@code (4-row)*5 + (4-col)}；</li>
     *   <li>东 90° 逆时针：{@code col*5 + (4-row)}；西 270° 逆时针：{@code (4-col)*5 + row}。</li>
     * </ul>
     * 中心格在四种朝向下都是同一个索引，旋转只改排列。
     */
    static int sourceIndex(int row, int col, Direction facing) {
        return switch (facing) {
            case SOUTH -> (4 - row) * COLS + (4 - col);
            case EAST -> col * COLS + (4 - row);
            case WEST -> (4 - col) * COLS + row;
            default -> row * COLS + col;
        };
    }

    private static void renderZone(GuiGraphicsExtractor graphics, Minecraft minecraft) {
        if (!ManaDetectorSettings.zoneEnabled() || minecraft.player == null || zonePending) {
            return;
        }
        Player player = minecraft.player;
        BlockPos target = zoneTarget;
        if (target == null) {
            // W34：没找到 —— 准星上方显示红色 X，文字在准星下方限时显示
            if (zoneMissing) {
                graphics.centeredText(minecraft.font, Component.literal("X"),
                        graphics.guiWidth() / 2,
                        graphics.guiHeight() / 2 - 4 - ZONE_MARKER_LIFT, COLOR_MISSING);
            }
            if (notFoundTextTicks > 0) {
                String key = ManaDetectorSettings.highOnly()
                        ? "message.mugewrayce-mod.mana_detector.zone_not_found_high"
                        : "message.mugewrayce-mod.mana_detector.zone_not_found";
                Component text = Component.translatable(key,
                        ManaDetectorZoneRequestPayload.SEARCH_RADIUS);
                graphics.centeredText(minecraft.font, text,
                        graphics.guiWidth() / 2,
                        graphics.guiHeight() / 2 + NOT_FOUND_TEXT_BELOW,
                        COLOR_MISSING_TEXT);
            }
            return;
        }
        double dx = target.getX() + 0.5D - player.getX();
        double dz = target.getZ() + 0.5D - player.getZ();
        double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double diff = Mth.wrapDegrees(targetYaw - player.getYRot());
        double abs = Math.abs(diff);
        String symbol;
        if (abs <= 10.0D) {
            symbol = "A";
        } else if (abs < 45.0D) {
            symbol = "^";
        } else if (abs <= 135.0D) {
            Vec3 look = player.getLookAngle();
            double cross = look.x * dz - look.z * dx;
            symbol = cross > 0.0D ? ">" : "<";
        } else {
            symbol = "V";
        }
        // W26：基线在屏幕中心上方 28 px，不再压在准星上
        graphics.centeredText(minecraft.font, Component.literal(symbol),
                graphics.guiWidth() / 2,
                graphics.guiHeight() / 2 - 4 - ZONE_MARKER_LIFT, COLOR_TEXT);
    }
}
