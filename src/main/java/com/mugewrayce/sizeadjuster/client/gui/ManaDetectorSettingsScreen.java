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
 * <p>W35：三个开关，自上而下为 HUD 总开关（默认开）、“探测魔法水晶富集区”（默认关）、
 * “仅高魔力值区域”（默认关，放在前两个开关下面）。点按钮立即发 C2S；服务端按当前存档保存
 * 后回发状态，客户端以回写为准。开关状态用 {@code common.on / off}，不新增“开 / 关”两套键。</p>
 */
public class ManaDetectorSettingsScreen extends Screen {

    private Button hudButton;
    private Button zoneButton;
    private Button highOnlyButton;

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
        this.highOnlyButton = this.addRenderableWidget(Button.builder(highOnlyLabel(),
                        b -> {
                            ManaDetectorSettings.setHighOnly(!ManaDetectorSettings.highOnly());
                            this.refreshLabels();
                        })
                .bounds(centerX - 110, this.height / 2 + 20, 220, 20)
                .build());
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.mugewrayce-mod.common.close"),
                        b -> this.onClose())
                .bounds(centerX - 60, this.height / 2 + 50, 120, 20)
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

    private Component highOnlyLabel() {
        return Component.translatable("gui.mugewrayce-mod.mana_detector.high_only",
                onOff(ManaDetectorSettings.highOnly()));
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
        if (this.highOnlyButton != null) {
            this.highOnlyButton.setMessage(highOnlyLabel());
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
                this.width / 2, this.height / 2 - 80, 0xFFFFFFFF);
    }
}
