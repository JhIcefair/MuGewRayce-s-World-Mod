package com.mugewrayce.sizeadjuster.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 柃之册功能选择 GUI（无背景贴图）：
 * 右键柃之册打开，选择一个功能进入对应的新 GUI（功能列表，自上而下）：
 * ① 角色切换（首位）→ 角色切换 GUI（默认/魔法体/特殊-icefair…）；
 * ② 玩家尺寸属性 → 玩家尺寸属性 GUI；
 * ③ 模组介绍册 → 三栏介绍册 GUI（{@link BookletScreen}）。
 *
 * 注意：26.1 中 GuiGraphicsExtractor 的文本绘制要求颜色 alpha 非 0
 * （ARGB.alpha(color)==0 时直接跳过绘制），自定义文本颜色必须用 0xFF 开头。
 */
public class BookOfLingScreen extends Screen {

    public BookOfLingScreen() {
        super(Minecraft.getInstance(), Minecraft.getInstance().font, Component.literal("book_of_ling"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        super.init();
        int buttonWidth = 160;
        int buttonHeight = 20;
        int gap = 8;
        int x = this.width / 2 - buttonWidth / 2;
        int startY = this.height / 2 - (buttonHeight * 3 + gap * 2) / 2;
        int y1 = startY;                              // 角色切换：首位
        int y2 = startY + buttonHeight + gap;         // 玩家尺寸属性
        int y3 = startY + (buttonHeight + gap) * 2;   // 模组介绍册
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.mugewrayce-mod.book_of_ling.role_switch"),
                        b -> openRoleScreen())
                .bounds(x, y1, buttonWidth, buttonHeight)
                .build());
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.mugewrayce-mod.book_of_ling.size"),
                        b -> openSizeScreen())
                .bounds(x, y2, buttonWidth, buttonHeight)
                .build());
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.mugewrayce-mod.book_of_ling.booklet"),
                        b -> openBookletScreen())
                .bounds(x, y3, buttonWidth, buttonHeight)
                .build());
    }

    private void openRoleScreen() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(new RoleSwitchScreen(this));
        }
    }

    private void openSizeScreen() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(new SizeAdjustScreen(this));
        }
    }

    private void openBookletScreen() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(new BookletScreen(this));
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        graphics.centeredText(this.font,
                Component.translatable("gui.mugewrayce-mod.book_of_ling.title"),
                this.width / 2, this.height / 2 - 66, 0xFFFFFFFF);
    }
}
