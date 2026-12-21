package com.mugewrayce.sizeadjuster.client;

import com.mugewrayce.sizeadjuster.client.gui.BackButton;
import com.mugewrayce.sizeadjuster.payload.SizeActionPayload;
import com.mugewrayce.sizeadjuster.util.SizeAttributes;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 玩家尺寸属性 GUI（无背景贴图）：
 * - 中间：身高(cm)输入框（键盘数字输入，限 4 位）+ 下方"确定应用"按钮；
 * - 左侧：显示当前全部属性值（先取本地已同步的玩家属性，服务端回发后刷新）；
 * - 右侧：特殊组合选项，最上面是"重置"，其下是各特殊组（目前一个："特殊尺寸：icefair"），
 *   点击即应用。
 * 打开时自动向服务端查询一次当前状态（保证与服务端一致）。
 *
 * 注意：26.1 中 GuiGraphicsExtractor 的文本绘制要求颜色 alpha 非 0
 * （ARGB.alpha(color)==0 时直接跳过绘制），自定义文本颜色必须用 0xFF 开头。
 */
public class SizeAdjustScreen extends Screen {

    private static final int MIN_HEIGHT = 10;
    private static final int MAX_HEIGHT = 1000;

    /** 身高输入（仅数字）。 */
    private String input = "";

    /** 身高输入框（标准 EditBox，负责聚焦、光标、文本输入与 IME）。 */
    private EditBox inputBox;

    /** 当前属性状态文本（本地玩家属性 + 服务端回发刷新；文本组件按客户端语言渲染）。 */
    private List<Component> status = List.of();

    /** 输入框区域（init 时按窗口尺寸计算）。 */
    private int boxX, boxY;

    /** 上一级界面；为空表示一级入口，不显示返回键。 */
    private final Screen parent;

    public SizeAdjustScreen() {
        this(null);
    }

    public SizeAdjustScreen(Screen parent) {
        super(Minecraft.getInstance(), Minecraft.getInstance().font, Component.literal("player_size"));
        this.parent = parent;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        super.init();
        // W17：二级界面左上角补明显返回键（一级入口 parent 为空则不显示）
        if (this.parent != null) {
            this.addRenderableWidget(new BackButton(5, 5, this::goBack));
        }
        int cx = this.width / 2;
        this.boxX = cx - 60;
        this.boxY = this.height / 2 - 6;

        // 26.4 改用 SDL 文本输入：只有获得焦点的 EditBox 才会开启文本输入，
        // 因此这里不能再用自绘输入框 + Screen.charTyped 的旧写法。
        this.inputBox = new EditBox(this.font, this.boxX, this.boxY, 120, 20,
                Component.translatable("gui.mugewrayce-mod.size.title"));
        this.inputBox.setMaxLength(4);
        this.inputBox.setCentered(true);
        this.inputBox.setTextColor(0xFFFFFFFF);
        this.inputBox.setHint(Component.translatable("gui.mugewrayce-mod.size.input_hint")
                .copy().withStyle(ChatFormatting.GRAY));
        this.inputBox.setResponder(this::onInputChanged);
        this.inputBox.setValue(this.input);
        this.addRenderableWidget(this.inputBox);
        this.setInitialFocus(this.inputBox);

        // 中间：确定应用（输入框下方）
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.mugewrayce-mod.size.apply"), b -> confirmInput())
                .bounds(cx - 60, this.height / 2 + 26, 120, 20)
                .build());

        // 右侧：重置（最上面）→ 特殊组（目前一个：icefair）
        int rx = this.width * 3 / 4 - 75;
        int ry = this.height / 2 - 70;
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.mugewrayce-mod.size.reset"),
                        b -> applyAction(SizeActionPayload.ACTION_RESET, 0))
                .bounds(rx, ry, 150, 20)
                .build());
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.mugewrayce-mod.size.special_icefair"),
                        b -> applyAction(SizeActionPayload.ACTION_APPLY_SPECIAL, 0))
                .bounds(rx, ry + 28, 150, 20)
                .build());

        // 本地玩家的属性值已同步到客户端，先直接显示当前状态（保证左侧一定有内容）
        if (this.minecraft != null && this.minecraft.player != null) {
            this.status = SizeAttributes.getStatusLines(this.minecraft.player);
        }
        // 向服务端查询一次，确保与服务端一致（回发会刷新 status）
        ClientPlayNetworking.send(new SizeActionPayload(SizeActionPayload.ACTION_QUERY_STATUS, 0));
    }

    /** 打开 / 重建界面时优先聚焦身高输入框（键盘打开时也不让 Screen 把焦点移给按钮）。 */
    @Override
    protected void setInitialFocus() {
        if (this.inputBox != null) {
            this.setInitialFocus(this.inputBox);
        } else {
            super.setInitialFocus();
        }
    }

    /** 服务端状态回发回调（客户端接收器调用）。 */
    public void setStatus(List<Component> status) {
        this.status = status;
    }

    /** 输入框只保留最多 4 位 ASCII 数字；过滤掉其他字符并同步到 input。 */
    private void onInputChanged(String value) {
        String digits = value.replaceAll("[^0-9]", "");
        if (digits.length() > 4) {
            digits = digits.substring(0, 4);
        }
        this.input = digits;
        if (this.inputBox != null && !digits.equals(value)) {
            this.inputBox.setValue(digits);
        }
    }

    private void goBack() {
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(this.parent);
        }
    }

    private void confirmInput() {
        try {
            int value = Integer.parseInt(this.input);
            if (value >= MIN_HEIGHT && value <= MAX_HEIGHT) {
                applyAction(SizeActionPayload.ACTION_APPLY_HEIGHT, value);
            }
        } catch (NumberFormatException ignored) {
            // 输入非法：忽略
        }
    }

    private void applyAction(int action, int height) {
        ClientPlayNetworking.send(new SizeActionPayload(action, height));
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.isConfirmation()) {
            this.confirmInput();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        super.extractRenderState(graphics);
        int cx = this.width / 2;

        // 标题
        graphics.centeredText(this.font,
                Component.translatable("gui.mugewrayce-mod.size.title"),
                cx, this.height / 2 - 92, 0xFFFFFFFF);

        // 左侧：当前全部属性值（同 /mugewrayce size status 输出内容）
        graphics.centeredText(this.font,
                Component.translatable("gui.mugewrayce-mod.size.current_attributes"),
                this.width / 4, this.height / 2 - 92, 0xFFFFAA00);
        int lx = this.width / 4 - 110;
        int ly = this.height / 2 - 70;
        for (int i = 0; i < this.status.size(); i++) {
            graphics.text(this.font, this.status.get(i), lx, ly + i * 10, 0xFFFFFFFF);
        }
    }
}
