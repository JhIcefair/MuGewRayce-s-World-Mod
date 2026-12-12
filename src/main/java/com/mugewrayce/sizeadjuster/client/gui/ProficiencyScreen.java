package com.mugewrayce.sizeadjuster.client.gui;

import com.mugewrayce.sizeadjuster.magic.proficiency.ProficiencyPool;
import com.mugewrayce.sizeadjuster.payload.ProficiencySnapshotPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * 玩家魔法熟练度界面（W25；感知水晶右键打开，无背景贴图；W36 五池）。
 *
 * <p>只读五行：点式、单发线式、持续线式、魔法阵、技能 / 起源；每行只显示累计值，
 * 不再显示当前档位。{@code infinity=true}（icefair）时五行显示 ∞，并追加一行
 * “当前角色不累计熟练度”。</p>
 */
public class ProficiencyScreen extends Screen {

    private static final int LINE_GAP = 18;
    private static final int COLOR = 0xFFFFFFFF;
    private static final int COLOR_HINT = 0xFFFFAA00;

    private final ProficiencySnapshotPayload snapshot;
    private Button closeButton;

    public ProficiencyScreen(ProficiencySnapshotPayload snapshot) {
        super(Minecraft.getInstance(), Minecraft.getInstance().font,
                Component.translatable("gui.mugewrayce-mod.proficiency.title"));
        this.snapshot = snapshot;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        super.init();
        this.closeButton = this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.mugewrayce-mod.common.close"),
                        b -> this.onClose())
                .bounds(this.width / 2 - 60, this.height / 2 + 60, 120, 20)
                .build());
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER
                || key == GLFW.GLFW_KEY_ESCAPE) {
            this.onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        int centerX = this.width / 2;
        int top = this.height / 2 - 70;

        graphics.centeredText(this.font,
                Component.translatable("gui.mugewrayce-mod.proficiency.title"),
                centerX, top, COLOR);

        int[] values = {
                this.snapshot.point(),
                this.snapshot.lineSingle(),
                this.snapshot.lineSustained(),
                this.snapshot.formation(),
                this.snapshot.skill()
        };
        ProficiencyPool[] pools = ProficiencyPool.values();
        int y = top + 24;
        for (int i = 0; i < pools.length; i++) {
            Component name = Component.translatable(
                    "gui.mugewrayce-mod.proficiency.name." + pools[i].langSuffix());
            Component line;
            if (this.snapshot.infinity()) {
                line = Component.translatable("gui.mugewrayce-mod.proficiency.line_infinity", name);
            } else {
                line = Component.translatable("gui.mugewrayce-mod.proficiency.line",
                        name, Integer.toString(values[i]));
            }
            graphics.centeredText(this.font, line, centerX, y, COLOR);
            y += LINE_GAP;
        }

        if (this.snapshot.infinity()) {
            graphics.centeredText(this.font,
                    Component.translatable("gui.mugewrayce-mod.proficiency.infinity"),
                    centerX, y + 4, COLOR_HINT);
        }
    }
}
