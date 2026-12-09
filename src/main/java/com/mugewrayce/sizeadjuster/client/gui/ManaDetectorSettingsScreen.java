package com.mugewrayce.sizeadjuster.client.gui;

import com.mugewrayce.sizeadjuster.client.ManaDetectorSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * 魔力值探测器设置界面（W25；主手探测器按 I 打开，无背景贴图）。
 *
 * <p>两个开关：HUD 总开关（默认开）与“探测魔法水晶富集区”（默认关）。点按钮立即写入
 * 客户端 config 并刷新文案；开关状态用 {@code common.on / off}，不新增“开 / 关”两套键。</p>
 */
public class ManaDetectorSettingsScreen extends Screen {

    private Button hudButton;
    private Button zoneButton;

    public ManaDetectorSettingsScreen() {
        super(Minecraft.getInstance(), Minecraft.getInstance().font,
                Component.translatable("gui.mugewrayce-mod.mana_detector.settings"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        super.init();
        int centerX = this.width / 2;
        this.hudButton = this.addRenderableWidget(Button.builder(hudLabel(),
                        b -> {
                            ManaDetectorSettings.setHudEnabled(!ManaDetectorSettings.hudEnabled());
                            this.refreshLabels();
                        })
                .bounds(centerX - 110, this.height / 2 - 40, 220, 20)
                .build());
        this.zoneButton = this.addRenderableWidget(Button.builder(zoneLabel(),
                        b -> {
                            ManaDetectorSettings.setZoneEnabled(!ManaDetectorSettings.zoneEnabled());
                            this.refreshLabels();
                        })
                .bounds(centerX - 110, this.height / 2 - 10, 220, 20)
                .build());
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.mugewrayce-mod.common.close"),
                        b -> this.onClose())
                .bounds(centerX - 60, this.height / 2 + 40, 120, 20)
                .build());
    }

    private Component hudLabel() {
        return Component.translatable("gui.mugewrayce-mod.mana_detector.hud",
                onOff(ManaDetectorSettings.hudEnabled()));
    }

    private Component zoneLabel() {
        return Component.translatable("gui.mugewrayce-mod.mana_detector.zone",
                onOff(ManaDetectorSettings.zoneEnabled()));
    }

    private static Component onOff(boolean value) {
        return Component.translatable(value
                ? "gui.mugewrayce-mod.common.on"
                : "gui.mugewrayce-mod.common.off");
    }

    private void refreshLabels() {
        if (this.hudButton != null) {
            this.hudButton.setMessage(hudLabel());
        }
        if (this.zoneButton != null) {
            this.zoneButton.setMessage(zoneLabel());
        }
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
        graphics.centeredText(this.font,
                Component.translatable("gui.mugewrayce-mod.mana_detector.settings"),
                this.width / 2, this.height / 2 - 70, 0xFFFFFFFF);
    }
}
