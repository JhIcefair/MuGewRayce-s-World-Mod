package com.mugewrayce.sizeadjuster.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 模组介绍册三栏 GUI（无背景贴图，深色半透明面板）：
 * <ul>
 *   <li>左列：13 份介绍册文件名（纯文字）；</li>
 *   <li>中列：当前文件内的二级标题（Markdown {@code ## }）；</li>
 *   <li>右列：当前二级标题的正文，支持鼠标滚轮滚动，超出面板时用 scissor 裁剪。</li>
 * </ul>
 *
 * <p>左 / 中列可点击切换；底部“关闭”按钮与 ESC 都返回上一级界面：
 * 从柃之册进入时返回功能选择 GUI，从独立“模组介绍册”物品进入时直接返回游戏。
 * 正文是纯文本，不再显示 Markdown 标记；{@code ■} 开头的小标题用黄色显示，
 * 列表使用 {@code •}，表格已预先拆成普通文本行。</p>
 *
 * <p>26.1 中 {@link Screen#extractRenderState} 只负责绘制 renderable widgets，
 * 因此这里先画面板 / 三栏内容，再调用 super 让“关闭”按钮盖在最上层。</p>
 */
public class BookletScreen extends Screen {

    private static final int PANEL_MAX_WIDTH = 760;
    private static final int PANEL_MAX_HEIGHT = 430;
    private static final int HEADER_HEIGHT = 30;
    private static final int SECTION_HEADER_HEIGHT = 18;
    private static final int FILE_ROW_HEIGHT = 20;
    private static final int SECTION_ROW_HEIGHT = 18;
    private static final int SCROLL_STEP = 20;
    private static final int SCROLLBAR_WIDTH = 2;

    private static final int COLOR_PANEL_BORDER = 0xFF3A3A4A;
    private static final int COLOR_PANEL_BG = 0xE614141C;
    private static final int COLOR_DIVIDER = 0xFF30303C;
    private static final int COLOR_HEADER = 0xFF00AAFF;
    private static final int COLOR_SELECTED_BG = 0xFF2A4A6A;
    private static final int COLOR_SELECTED_BAR = 0xFF00AAFF;
    private static final int COLOR_HOVER_BG = 0x30FFFFFF;
    private static final int COLOR_TEXT = 0xFFE8E8E8;
    private static final int COLOR_TEXT_DIM = 0xFFCCCCCC;
    private static final int COLOR_QUOTE = 0xFFAAAAAA;
    private static final int COLOR_CODE = 0xFF9FB8C8;
    private static final int COLOR_SUBHEADING = 0xFFFFD966;
    private static final int COLOR_TABLE = 0xFFC8C8C8;
    private static final int COLOR_EMPTY = 0xFF888888;
    private static final int COLOR_SCROLL_TRACK = 0x40FFFFFF;
    private static final int COLOR_SCROLL_THUMB = 0xFF6A8AB0;

    private static final Pattern LINK_PATTERN = Pattern.compile("\\[([^\\]]*)]\\([^)]*\\)");
    private static final Pattern BOLD_PATTERN = Pattern.compile("\\*\\*|__");
    private static final Pattern BACKTICK_PATTERN = Pattern.compile("`");

    private static final DisplayLine BLANK = new DisplayLine(null, 0, 6, false, 0);
    private static final DisplayLine DIVIDER = new DisplayLine(null, 0, 9, true, 0);

    private final Screen parent;

    private List<BookletRepository.BookletFile> files = List.of();
    private int selectedFile = -1;
    private int selectedSection = -1;

    private int fileScroll;
    private int sectionScroll;
    private int contentScroll;

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;

    private int leftX;
    private int leftW;
    private int midX;
    private int midW;
    private int rightX;
    private int rightW;

    private int headerY;
    private int contentTop;
    private int contentBottom;
    private int rightContentTop;
    private int rightContentBottom;
    private int footerY;

    private List<DisplayLine> contentLines = List.of();
    private int contentHeight;

    public BookletScreen() {
        this(null);
    }

    public BookletScreen(Screen parent) {
        super(Minecraft.getInstance(), Minecraft.getInstance().font,
                Component.translatable("gui.mugewrayce-mod.booklet.title"));
        this.parent = parent;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        super.init();
        this.files = BookletRepository.files();
        this.layout();

        if (this.files.isEmpty()) {
            this.selectedFile = -1;
            this.selectedSection = -1;
        } else {
            if (this.selectedFile < 0) {
                this.selectedFile = 0;
                this.selectedSection = 0;
            }
            if (this.selectedFile >= this.files.size()) {
                this.selectedFile = this.files.size() - 1;
            }
            this.clampSection();
        }

        this.rebuildContent();
        this.clampScrolls();

        int buttonWidth = 120;
        int buttonHeight = 20;
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.mugewrayce-mod.common.close"),
                        b -> this.onClose())
                .bounds(this.panelX + this.panelW / 2 - buttonWidth / 2, this.footerY,
                        buttonWidth, buttonHeight)
                .build());
    }

    private void layout() {
        this.panelW = Math.min(Math.max(1, this.width - 40), PANEL_MAX_WIDTH);
        this.panelH = Math.min(Math.max(1, this.height - 40), PANEL_MAX_HEIGHT);
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;

        int usable = Math.max(60, this.panelW - 2);
        // 正常窗口下固定 140 / 170；窗口很窄时按比例压缩，保证右列仍有可读宽度。
        int left = 140;
        int mid = 170;
        int minRight = Math.max(80, usable / 4);
        if (left + mid + 2 + minRight > usable) {
            int available = Math.max(2, usable - 2 - minRight);
            int total = left + mid;
            left = Math.max(40, available * left / total);
            mid = Math.max(50, available * mid / total);
        }
        this.leftW = Math.min(left, usable - 2);
        this.midW = Math.min(mid, Math.max(1, usable - 2 - this.leftW));

        this.leftX = this.panelX + 1;
        this.midX = this.leftX + this.leftW + 1;
        this.rightX = this.midX + this.midW + 1;
        this.rightW = Math.max(1, this.panelX + this.panelW - 1 - this.rightX);

        this.headerY = this.panelY + 10;
        this.contentTop = this.panelY + HEADER_HEIGHT;
        this.footerY = this.panelY + this.panelH - 26;
        this.contentBottom = this.footerY - 8;
        this.rightContentTop = Math.min(this.contentBottom, this.contentTop + SECTION_HEADER_HEIGHT);
        this.rightContentBottom = this.contentBottom;
    }

    private void clampSection() {
        BookletRepository.BookletFile file = this.currentFile();
        if (file == null || file.sections().isEmpty()) {
            this.selectedSection = -1;
            return;
        }
        if (this.selectedSection < 0) {
            this.selectedSection = 0;
        }
        if (this.selectedSection >= file.sections().size()) {
            this.selectedSection = file.sections().size() - 1;
        }
    }

    private BookletRepository.BookletFile currentFile() {
        if (this.selectedFile < 0 || this.selectedFile >= this.files.size()) {
            return null;
        }
        return this.files.get(this.selectedFile);
    }

    private BookletRepository.Section currentSection() {
        BookletRepository.BookletFile file = this.currentFile();
        if (file == null || this.selectedSection < 0 || this.selectedSection >= file.sections().size()) {
            return null;
        }
        return file.sections().get(this.selectedSection);
    }

    private void selectFile(int index) {
        if (index < 0 || index >= this.files.size() || index == this.selectedFile) {
            return;
        }
        this.selectedFile = index;
        BookletRepository.BookletFile file = this.files.get(index);
        this.selectedSection = file.sections().isEmpty() ? -1 : 0;
        this.sectionScroll = 0;
        this.contentScroll = 0;
        this.rebuildContent();
        this.clampScrolls();
    }

    private void selectSection(int index) {
        BookletRepository.BookletFile file = this.currentFile();
        if (file == null || index < 0 || index >= file.sections().size() || index == this.selectedSection) {
            return;
        }
        this.selectedSection = index;
        this.contentScroll = 0;
        this.rebuildContent();
        this.clampScrolls();
    }

    /** 把当前节的纯文本行转成可绘制的行（已按右列宽度换行）。 */
    private void rebuildContent() {
        List<DisplayLine> out = new ArrayList<>();
        BookletRepository.Section section = this.currentSection();
        int width = Math.max(24, this.rightW - 16);
        if (section != null) {
            boolean inCode = false;
            for (String raw : section.lines()) {
                String line = raw.replace("\t", "    ").stripTrailing();
                String trimmed = line.trim();

                if (trimmed.startsWith("```")) {
                    inCode = !inCode;
                    continue;
                }
                if (inCode) {
                    this.addWrapped(out, line, COLOR_CODE, width, 6);
                    continue;
                }
                if (trimmed.isEmpty()) {
                    out.add(BLANK);
                    continue;
                }
                if (trimmed.matches("-{3,}")) {
                    out.add(DIVIDER);
                    continue;
                }
                if (trimmed.startsWith("■ ")) {
                    this.addWrapped(out, trimmed.substring(2).trim(),
                            COLOR_SUBHEADING, width, 0);
                    continue;
                }
                if (trimmed.startsWith("### ")) {
                    this.addWrapped(out, cleanInline(trimmed.substring(4).trim()),
                            COLOR_SUBHEADING, width, 0);
                    continue;
                }
                if (trimmed.startsWith("## ")) {
                    this.addWrapped(out, cleanInline(trimmed.substring(3).trim()),
                            COLOR_SUBHEADING, width, 0);
                    continue;
                }
                if (trimmed.startsWith("# ")) {
                    // 一级标题已显示在文件列表 / 顶部，正文里不重复。
                    continue;
                }
                if (trimmed.startsWith(">")) {
                    String quoted = trimmed.substring(1).trim();
                    if (quoted.isEmpty()) {
                        out.add(BLANK);
                    } else {
                        this.addWrapped(out, "│ " + cleanInline(quoted), COLOR_QUOTE, width, 0);
                    }
                    continue;
                }
                if (trimmed.startsWith("|") && trimmed.endsWith("|") && trimmed.length() > 2) {
                    String inner = trimmed.substring(1, trimmed.length() - 1);
                    String[] cells = inner.split("\\|", -1);
                    boolean separator = true;
                    for (String cell : cells) {
                        if (!cell.trim().matches(":?-{2,}:?")) {
                            separator = false;
                            break;
                        }
                    }
                    if (separator) {
                        out.add(DIVIDER);
                        continue;
                    }
                    StringBuilder joined = new StringBuilder();
                    for (int i = 0; i < cells.length; i++) {
                        if (i > 0) {
                            joined.append("  |  ");
                        }
                        joined.append(cells[i].trim());
                    }
                    this.addWrapped(out, cleanInline(joined.toString()), COLOR_TABLE, width, 0);
                    continue;
                }
                String text = trimmed;
                if (text.startsWith("- ") || text.startsWith("* ") || text.startsWith("+ ")) {
                    text = "• " + text.substring(2).trim();
                }
                this.addWrapped(out, cleanInline(text), COLOR_TEXT, width, 0);
            }
        }

        int total = 8;
        for (DisplayLine line : out) {
            total += line.height();
        }
        this.contentLines = List.copyOf(out);
        this.contentHeight = total;
    }

    private void addWrapped(List<DisplayLine> out, String text, int color, int width, int indent) {
        if (text.isEmpty()) {
            out.add(BLANK);
            return;
        }
        List<FormattedCharSequence> parts = this.font.split(Component.literal(text),
                Math.max(8, width - indent));
        if (parts.isEmpty()) {
            out.add(BLANK);
            return;
        }
        int lineHeight = this.font.lineHeight + 1;
        for (FormattedCharSequence part : parts) {
            out.add(new DisplayLine(part, color, lineHeight, false, indent));
        }
    }

    private static String cleanInline(String text) {
        String result = LINK_PATTERN.matcher(text).replaceAll("$1");
        result = BOLD_PATTERN.matcher(result).replaceAll("");
        result = BACKTICK_PATTERN.matcher(result).replaceAll("");
        return result;
    }

    private String sectionLabel(BookletRepository.Section section) {
        return section.title().isEmpty()
                ? Component.translatable("gui.mugewrayce-mod.booklet.body").getString()
                : section.title();
    }

    private void clampScrolls() {
        this.fileScroll = clamp(this.fileScroll, 0, this.maxFileScroll());
        this.sectionScroll = clamp(this.sectionScroll, 0, this.maxSectionScroll());
        this.contentScroll = clamp(this.contentScroll, 0, this.maxContentScroll());
    }

    private int bodyHeight() {
        return Math.max(0, this.contentBottom - this.contentTop);
    }

    private int rightBodyHeight() {
        return Math.max(0, this.rightContentBottom - this.rightContentTop);
    }

    private int maxFileScroll() {
        return Math.max(0, this.files.size() * FILE_ROW_HEIGHT - this.bodyHeight());
    }

    private int maxSectionScroll() {
        BookletRepository.BookletFile file = this.currentFile();
        int count = file == null ? 0 : file.sections().size();
        return Math.max(0, count * SECTION_ROW_HEIGHT - this.bodyHeight());
    }

    private int maxContentScroll() {
        return Math.max(0, this.contentHeight - this.rightBodyHeight());
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private String fit(String text, int maxWidth) {
        if (maxWidth <= 0) {
            return "";
        }
        if (this.font.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        int remaining = Math.max(0, maxWidth - this.font.width(ellipsis));
        return this.font.plainSubstrByWidth(text, remaining) + ellipsis;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        this.drawPanel(graphics, mouseX, mouseY);
        // 先画自定义内容，再画 widgets（关闭按钮），避免被面板盖住。
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    private void drawPanel(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        graphics.centeredText(this.font,
                Component.translatable("gui.mugewrayce-mod.booklet.title"),
                this.panelX + this.panelW / 2,
                Math.max(4, this.panelY - 14), 0xFFFFFFFF);

        graphics.fill(this.panelX, this.panelY,
                this.panelX + this.panelW, this.panelY + this.panelH, COLOR_PANEL_BORDER);
        graphics.fill(this.panelX + 1, this.panelY + 1,
                this.panelX + this.panelW - 1, this.panelY + this.panelH - 1, COLOR_PANEL_BG);

        int dividerTop = this.panelY + 2;
        int dividerBottom = this.footerY - 4;
        graphics.fill(this.midX - 1, dividerTop, this.midX, dividerBottom, COLOR_DIVIDER);
        graphics.fill(this.rightX - 1, dividerTop, this.rightX, dividerBottom, COLOR_DIVIDER);
        graphics.fill(this.panelX + 1, this.contentTop - 1,
                this.panelX + this.panelW - 1, this.contentTop, COLOR_DIVIDER);
        graphics.fill(this.panelX + 1, dividerBottom,
                this.panelX + this.panelW - 1, dividerBottom + 1, COLOR_DIVIDER);

        graphics.text(this.font,
                Component.translatable("gui.mugewrayce-mod.booklet.files"),
                this.leftX + 6, this.headerY, COLOR_HEADER);
        graphics.text(this.font,
                Component.translatable("gui.mugewrayce-mod.booklet.sections"),
                this.midX + 6, this.headerY, COLOR_HEADER);
        graphics.text(this.font,
                Component.translatable("gui.mugewrayce-mod.booklet.content"),
                this.rightX + 6, this.headerY, COLOR_HEADER);

        this.drawFileColumn(graphics, mouseX, mouseY);
        this.drawSectionColumn(graphics, mouseX, mouseY);
        this.drawContentColumn(graphics, mouseX, mouseY);
    }

    private void drawFileColumn(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (this.contentBottom <= this.contentTop) {
            return;
        }
        graphics.enableScissor(this.leftX, this.contentTop,
                this.leftX + this.leftW, this.contentBottom);
        int rowY = this.contentTop - this.fileScroll;
        for (int i = 0; i < this.files.size(); i++, rowY += FILE_ROW_HEIGHT) {
            if (rowY + FILE_ROW_HEIGHT <= this.contentTop || rowY >= this.contentBottom) {
                continue;
            }
            boolean selected = i == this.selectedFile;
            boolean hovered = mouseX >= this.leftX && mouseX < this.leftX + this.leftW
                    && mouseY >= rowY && mouseY < rowY + FILE_ROW_HEIGHT;
            if (selected) {
                graphics.fill(this.leftX, rowY,
                        this.leftX + this.leftW - 1, rowY + FILE_ROW_HEIGHT - 1, COLOR_SELECTED_BG);
                graphics.fill(this.leftX, rowY,
                        this.leftX + 2, rowY + FILE_ROW_HEIGHT - 1, COLOR_SELECTED_BAR);
            } else if (hovered) {
                graphics.fill(this.leftX, rowY,
                        this.leftX + this.leftW - 1, rowY + FILE_ROW_HEIGHT - 1, COLOR_HOVER_BG);
            }
            String label = this.fit(this.files.get(i).id(), this.leftW - 12);
            graphics.text(this.font, label, this.leftX + 6,
                    rowY + (FILE_ROW_HEIGHT - this.font.lineHeight) / 2,
                    selected ? 0xFFFFFFFF : COLOR_TEXT_DIM);
        }
        graphics.disableScissor();
        this.drawScrollbar(graphics, this.leftX + this.leftW - 3,
                this.contentTop, this.contentBottom,
                this.files.size() * FILE_ROW_HEIGHT, this.fileScroll);
    }

    private void drawSectionColumn(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (this.contentBottom <= this.contentTop) {
            return;
        }
        BookletRepository.BookletFile file = this.currentFile();
        int count = file == null ? 0 : file.sections().size();

        graphics.enableScissor(this.midX, this.contentTop,
                this.midX + this.midW, this.contentBottom);
        int rowY = this.contentTop - this.sectionScroll;
        for (int i = 0; i < count; i++, rowY += SECTION_ROW_HEIGHT) {
            if (rowY + SECTION_ROW_HEIGHT <= this.contentTop || rowY >= this.contentBottom) {
                continue;
            }
            boolean selected = i == this.selectedSection;
            boolean hovered = mouseX >= this.midX && mouseX < this.midX + this.midW
                    && mouseY >= rowY && mouseY < rowY + SECTION_ROW_HEIGHT;
            if (selected) {
                graphics.fill(this.midX, rowY,
                        this.midX + this.midW - 1, rowY + SECTION_ROW_HEIGHT - 1, COLOR_SELECTED_BG);
                graphics.fill(this.midX, rowY,
                        this.midX + 2, rowY + SECTION_ROW_HEIGHT - 1, COLOR_SELECTED_BAR);
            } else if (hovered) {
                graphics.fill(this.midX, rowY,
                        this.midX + this.midW - 1, rowY + SECTION_ROW_HEIGHT - 1, COLOR_HOVER_BG);
            }
            String label = this.fit(this.sectionLabel(file.sections().get(i)), this.midW - 12);
            graphics.text(this.font, label, this.midX + 6,
                    rowY + (SECTION_ROW_HEIGHT - this.font.lineHeight) / 2,
                    selected ? 0xFFFFFFFF : COLOR_TEXT_DIM);
        }
        graphics.disableScissor();
        this.drawScrollbar(graphics, this.midX + this.midW - 3,
                this.contentTop, this.contentBottom,
                count * SECTION_ROW_HEIGHT, this.sectionScroll);
    }

    private void drawContentColumn(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        BookletRepository.Section section = this.currentSection();
        if (section != null) {
            graphics.fill(this.rightX, this.contentTop,
                    this.rightX + this.rightW, this.rightContentTop, 0x40000000);
            graphics.text(this.font, this.fit(this.sectionLabel(section), this.rightW - 12),
                    this.rightX + 6, this.contentTop + 5, COLOR_SUBHEADING);
            graphics.fill(this.rightX + 1, this.rightContentTop - 1,
                    this.rightX + this.rightW, this.rightContentTop, COLOR_DIVIDER);
        }

        if (this.rightContentBottom <= this.rightContentTop) {
            return;
        }
        graphics.enableScissor(this.rightX, this.rightContentTop,
                this.rightX + this.rightW, this.rightContentBottom);
        if (this.contentLines.isEmpty()) {
            graphics.centeredText(this.font,
                    Component.translatable("gui.mugewrayce-mod.booklet.empty"),
                    this.rightX + this.rightW / 2, this.rightContentTop + 8, COLOR_EMPTY);
        } else {
            int y = this.rightContentTop + 3 - this.contentScroll;
            int textX = this.rightX + 6;
            for (DisplayLine line : this.contentLines) {
                if (line.divider()) {
                    graphics.fill(textX, y + 4,
                            this.rightX + this.rightW - 10, y + 5, 0xFF555566);
                } else if (line.text() != null) {
                    graphics.text(this.font, line.text(), textX + line.indent(), y, line.color());
                }
                y += line.height();
            }
        }
        graphics.disableScissor();
        this.drawScrollbar(graphics, this.rightX + this.rightW - 4,
                this.rightContentTop, this.rightContentBottom,
                this.contentHeight, this.contentScroll);
    }

    private void drawScrollbar(GuiGraphicsExtractor graphics, int x,
                               int top, int bottom, int totalHeight, int scroll) {
        int viewHeight = bottom - top;
        if (viewHeight <= 0 || totalHeight <= viewHeight) {
            return;
        }
        int barHeight = Math.max(12, viewHeight * viewHeight / totalHeight);
        barHeight = Math.min(barHeight, viewHeight);
        int maxScroll = totalHeight - viewHeight;
        int barY = top + (int) ((long) (viewHeight - barHeight)
                * clamp(scroll, 0, maxScroll) / Math.max(1, maxScroll));
        graphics.fill(x, top, x + SCROLLBAR_WIDTH, bottom, COLOR_SCROLL_TRACK);
        graphics.fill(x, barY, x + SCROLLBAR_WIDTH, barY + barHeight, COLOR_SCROLL_THUMB);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0 && event.y() >= this.contentTop && event.y() < this.contentBottom) {
            double x = event.x();
            double y = event.y();
            if (x >= this.leftX && x < this.leftX + this.leftW) {
                int index = (int) ((y - this.contentTop + this.fileScroll) / FILE_ROW_HEIGHT);
                if (index >= 0 && index < this.files.size()) {
                    this.selectFile(index);
                    return true;
                }
            } else if (x >= this.midX && x < this.midX + this.midW) {
                BookletRepository.BookletFile file = this.currentFile();
                if (file != null) {
                    int index = (int) ((y - this.contentTop + this.sectionScroll) / SECTION_ROW_HEIGHT);
                    if (index >= 0 && index < file.sections().size()) {
                        this.selectSection(index);
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int step = (int) Math.round(scrollY * SCROLL_STEP);
        if (mouseY >= this.contentTop && mouseY < this.contentBottom) {
            if (mouseX >= this.leftX && mouseX < this.leftX + this.leftW) {
                this.fileScroll -= step;
                this.clampScrolls();
                return true;
            }
            if (mouseX >= this.midX && mouseX < this.midX + this.midW) {
                this.sectionScroll -= step;
                this.clampScrolls();
                return true;
            }
            if (mouseX >= this.rightX && mouseX < this.rightX + this.rightW) {
                this.contentScroll -= step;
                this.clampScrolls();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
            this.onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    /** 右列中的一行：divider 为分隔线（text 为空），text 为空且非 divider 表示空行。 */
    private record DisplayLine(FormattedCharSequence text, int color, int height,
                               boolean divider, int indent) {
    }
}
