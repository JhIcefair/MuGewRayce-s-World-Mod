package com.mugewrayce.sizeadjuster.client;

import com.mugewrayce.sizeadjuster.SizeAdjusterMod;
import com.mugewrayce.sizeadjuster.item.MagicItems;
import com.mugewrayce.sizeadjuster.magic.mana.ManaProbe;
import com.mugewrayce.sizeadjuster.payload.ManaDetectorRequestPayload;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;

import java.util.Arrays;

/**
 * 魔力值探测器 HUD（W24；取代 W12 的界面版探测）。
 *
 * <p>不打开任何界面：主手<b>或</b>副手持有探测器时，在物品栏正上方显示 5×5 个区块魔力值
 * （行优先 NW→SE，中心格 = 玩家所在区块）。每 20 tick（1 秒）向服务端请求一次，
 * 服务端即时取样回包，因此移动后约 1 秒内网格中心换成新位置；不手持即清空、不再发包。</p>
 *
 * <p>HUD 层用 {@link HudElementRegistry#addLast}（在原版 HUD 之后绘制，保证压在物品栏上方
 * 而不是被覆盖）；只有半透明底 + 中心格浅色高亮，不新增语言键。</p>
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

    /** 每秒更新一次（20 tick）。 */
    private static final int REQUEST_INTERVAL_TICKS = 20;

    private static final int NO_VALUE = -1;
    private static final int BACKGROUND = 0x66000000;
    private static final int CENTER_HIGHLIGHT = 0x33FFFFFF;
    private static final int COLOR_TEXT = 0xFFFFFFFF;

    /** 25 个值，-1 显示 {@code --}（还没收到回包）。 */
    private static final int[] VALUES = new int[ManaProbe.SAMPLE_SIZE];

    static {
        Arrays.fill(VALUES, NO_VALUE);
    }

    private static int countdown;
    private static boolean wasHeld;

    private ManaDetectorHud() {
    }

    /** 客户端初始化：注册 HUD 层 + 每秒请求。 */
    public static void register() {
        HudElementRegistry.addLast(ID, ManaDetectorHud::render);
        ClientTickEvents.END_CLIENT_TICK.register(ManaDetectorHud::tick);
    }

    /** 断开连接时清空，避免跨服务器残留。 */
    public static void reset() {
        Arrays.fill(VALUES, NO_VALUE);
        countdown = 0;
        wasHeld = false;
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

    private static void tick(Minecraft minecraft) {
        if (minecraft.player == null || !isHeld(minecraft.player)) {
            reset();
            return;
        }
        if (!wasHeld) {
            // 刚拿起：立刻探一次，之后每秒一次
            wasHeld = true;
            countdown = 0;
        }
        if (--countdown > 0) {
            return;
        }
        countdown = REQUEST_INTERVAL_TICKS;
        ChunkPos center = minecraft.player.chunkPosition();
        ClientPlayNetworking.send(new ManaDetectorRequestPayload(center.x(), center.z()));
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
        int x = (graphics.guiWidth() - TOTAL_W) / 2;
        int y = graphics.guiHeight() - 22 - TOTAL_H - 4;
        graphics.fill(x - 2, y - 2, x + TOTAL_W + 2, y + TOTAL_H + 2, BACKGROUND);
        // 中心格（玩家所在区块）浅色高亮，便于对照
        graphics.fill(x + 2 * CELL_W, y + 2 * CELL_H,
                x + 3 * CELL_W, y + 3 * CELL_H, CENTER_HIGHLIGHT);
        for (int row = 0; row < ROWS; row++) {
            for (int col = 0; col < COLS; col++) {
                int value = VALUES[row * COLS + col];
                String text = value < 0 ? "--" : Integer.toString(value);
                graphics.centeredText(minecraft.font, Component.literal(text),
                        x + col * CELL_W + CELL_W / 2, y + row * CELL_H + 1, COLOR_TEXT);
            }
        }
    }
}
