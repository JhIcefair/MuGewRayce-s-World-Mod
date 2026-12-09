package com.mugewrayce.sizeadjuster.client.gui;

import com.mugewrayce.sizeadjuster.magic.proficiency.ProficiencyPool;
import com.mugewrayce.sizeadjuster.magic.proficiency.ProficiencyTier;
import com.mugewrayce.sizeadjuster.payload.ProficiencySnapshotPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * 玩家魔法熟练度界面（W25；感知水晶右键打开，无背景贴图）。
 *
 * <p>只读三行：点式 / 单发线式、持续线式、魔法阵 / 技能；每行显示累计值与档位。
 * {@code infinity=true}（icefair）时三行显示 ∞，并追加一行“当前角色不累计熟练度”。</p>
 */
public class ProficiencyScreen extends Screen {

    private static final int LINE_GAP = 20;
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
                .bounds(this.width / 2 - 60, this.height / 2 + 56, 120, 20)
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
        int top = this.height / 2 - 58;

        graphics.centeredText(this.font,
                Component.translatable("gui.mugewrayce-mod.proficiency.title"),
                centerX, top, COLOR);

        int[] values = {
                this.snapshot.pointLine(),
                this.snapshot.sustained(),
                this.snapshot.formationSkill()
        };
        ProficiencyPool[] pools = ProficiencyPool.values();
        int y = top + 28;
        for (int i = 0; i < pools.length; i++) {
            Component name = Component.translatable(
                    "gui.mugewrayce-mod.proficiency.name." + pools[i].langSuffix());
            Component line;
            if (this.snapshot.infinity()) {
                line = Component.translatable("gui.mugewrayce-mod.proficiency.line_infinity", name);
            } else {
                ProficiencyTier tier = ProficiencyTier.forValue(values[i]);
                line = Component.translatable("gui.mugewrayce-mod.proficiency.line",
                        name, Integer.toString(values[i]), Integer.toString(tier.level()));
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
