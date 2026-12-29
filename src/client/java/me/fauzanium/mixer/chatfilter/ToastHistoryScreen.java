package me.fauzanium.mixer.chatfilter;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Displays recent Chat Filter toasts top-to-down in the center of the screen.
 */
public final class ToastHistoryScreen extends Screen {
    private static final int TOP_PADDING = 34;
    private static final int BOTTOM_PADDING = 36;
    private static final int CARD_GAP = 4;
    private static final int SCROLLBAR_WIDTH = 6;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    private final Screen parent;
    private final long lastCheckedAtOpen;
    private double scrollOffset;
    private int contentHeight;
    private boolean draggingScrollbar;

    public ToastHistoryScreen(Screen parent) {
        super(Component.translatable("mixer.chat_filter.history.title"));
        this.parent = parent;
        this.lastCheckedAtOpen = ToastHistory.getLastCheckedMillis();
    }

    @Override
    protected void init() {
        int buttonY = this.height - 26;
        int buttonWidth = 90;
        int gap = 8;
        int startX = (this.width - (buttonWidth * 2 + gap)) / 2;

        addRenderableWidget(Button.builder(Component.translatable("mixer.chat_filter.history.clear"), btn -> {
                    ToastHistory.clear();
                    scrollOffset = 0;
                })
                .bounds(startX, buttonY, buttonWidth, 20)
                .build());

        addRenderableWidget(Button.builder(Component.translatable("gui.done"), btn -> onClose())
                .bounds(startX + buttonWidth + gap, buttonY, buttonWidth, 20)
                .build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);

        graphics.centeredText(this.font, this.title, this.width / 2, 12, 0xFFFFFFFF);

        List<Toast> entries = ToastHistory.getEntries();
        if (entries.isEmpty()) {
            graphics.centeredText(this.font, Component.translatable("mixer.chat_filter.history.empty"), this.width / 2, this.height / 2 - 4, 0xFFAAAAAA);
            contentHeight = 0;
            return;
        }

        int viewportTop = TOP_PADDING;
        int viewportBottom = this.height - BOTTOM_PADDING;
        int viewportHeight = Math.max(1, viewportBottom - viewportTop);

        int y = viewportTop - (int) Math.round(scrollOffset);
        int totalHeight = 0;
        int maxCardWidth = 0;

        graphics.enableScissor(0, viewportTop, this.width, viewportBottom);
        for (Toast toast : entries) {
            int cardWidth = ToastHudRenderer.computeCardWidth(this.font, toast.subtitle());
            maxCardWidth = Math.max(maxCardWidth, cardWidth);
            int maxTextWidth = cardWidth - ToastHudRenderer.PADDING_X * 2;
            List<FormattedCharSequence> subtitleLines = this.font.split(Component.literal(toast.subtitle()), maxTextWidth);
            int visibleLines = Math.min(2, Math.max(1, subtitleLines.size()));
            int cardHeight = 20 + visibleLines * 10;

            if (y + cardHeight >= viewportTop && y <= viewportBottom) {
                int x = (this.width - cardWidth) / 2;
                ToastHudRenderer.drawCard(graphics, this.font, x, y, cardWidth, cardHeight, 1.0f, subtitleLines, visibleLines);
                String timeText = Instant.ofEpochMilli(toast.createdAtMillis())
                        .atZone(ZoneId.systemDefault())
                        .format(TIME_FORMAT);
                int timeX = x + cardWidth - ToastHudRenderer.PADDING_X - this.font.width(timeText);
                graphics.text(this.font, timeText, timeX, y + 5, 0xFFAAAAAA);
                if (toast.createdAtMillis() > lastCheckedAtOpen) {
                    String newTag = "NEW";
                    int newW = this.font.width(newTag);
                    graphics.text(this.font, newTag, timeX - newW - 4, y + 5, 0xFF55FF77);
                }
            }

            y += cardHeight + CARD_GAP;
            totalHeight += cardHeight + CARD_GAP;
        }
        graphics.disableScissor();

        contentHeight = Math.max(0, totalHeight - CARD_GAP);
        double maxScroll = Math.max(0, contentHeight - viewportHeight);
        if (scrollOffset > maxScroll) {
            scrollOffset = maxScroll;
        }

        if (maxScroll > 0) {
            int trackX = Math.min((this.width + maxCardWidth) / 2 + 8, this.width - SCROLLBAR_WIDTH - 4);
            int thumbHeight = Math.max(20, (int) ((viewportHeight / (double) contentHeight) * viewportHeight));
            int thumbY = viewportTop + (int) ((scrollOffset / maxScroll) * (viewportHeight - thumbHeight));
            int thumbColor = draggingScrollbar ? 0xFFCCCCCC : 0xFF999999;

            graphics.fill(trackX, viewportTop, trackX + SCROLLBAR_WIDTH, viewportBottom, 0x80222222);
            graphics.fill(trackX, thumbY, trackX + SCROLLBAR_WIDTH, thumbY + thumbHeight, thumbColor);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            int viewportTop = TOP_PADDING;
            int viewportBottom = this.height - BOTTOM_PADDING;
            int viewportHeight = Math.max(1, viewportBottom - viewportTop);
            double maxScroll = Math.max(0, contentHeight - viewportHeight);
            if (maxScroll > 0 && event.y() >= viewportTop && event.y() <= viewportBottom) {
                int trackX = Math.min(this.width / 2 + 95, this.width - SCROLLBAR_WIDTH - 4);
                if (event.x() >= trackX - 4 && event.x() <= trackX + SCROLLBAR_WIDTH + 4) {
                    draggingScrollbar = true;
                    updateScrollFromMouse(event.y(), viewportTop, viewportHeight, maxScroll);
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (draggingScrollbar && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            int viewportTop = TOP_PADDING;
            int viewportHeight = Math.max(1, (this.height - BOTTOM_PADDING) - TOP_PADDING);
            double maxScroll = Math.max(0, contentHeight - viewportHeight);
            if (maxScroll > 0) {
                updateScrollFromMouse(event.y(), viewportTop, viewportHeight, maxScroll);
            }
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingScrollbar && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            draggingScrollbar = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    private void updateScrollFromMouse(double mouseY, int viewportTop, int viewportHeight, double maxScroll) {
        int thumbHeight = Math.max(20, (int) ((viewportHeight / (double) contentHeight) * viewportHeight));
        int scrollableTrack = Math.max(1, viewportHeight - thumbHeight);
        double ratio = Math.clamp((mouseY - viewportTop - thumbHeight / 2.0) / scrollableTrack, 0.0, 1.0);
        scrollOffset = ratio * maxScroll;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int viewportHeight = Math.max(1, (this.height - BOTTOM_PADDING) - TOP_PADDING);
        double maxScroll = Math.max(0, contentHeight - viewportHeight);
        double step = net.minecraft.client.Minecraft.getInstance().hasShiftDown() ? 16.0 : 48.0;
        scrollOffset = Math.clamp(scrollOffset - scrollY * step, 0.0, maxScroll);
        return true;
    }

    @Override
    public void removed() {
        ToastHistory.markChecked();
        super.removed();
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreenAndShow(parent);
        }
    }
}
