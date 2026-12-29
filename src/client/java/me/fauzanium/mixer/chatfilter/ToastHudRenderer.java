package me.fauzanium.mixer.chatfilter;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Renders active Chat Filter drop toasts on the HUD.
 */
public final class ToastHudRenderer {
    private static final int MIN_CARD_WIDTH = 140;
    private static final int MAX_CARD_WIDTH = 175;
    private static final int CARD_GAP = 3;
    private static final int MARGIN_EDGE = 2;
    public static final int PADDING_X = 6;
    private static final int ANIM_IN_MS = 200;
    private static final int ANIM_OUT_MS = 300;
    private static final Component DUNGEON_TITLE = createDungeonTitle();

    private static final List<Toast> activeToasts = new ArrayList<>();

    private ToastHudRenderer() {
    }

    /**
     * Draws visible toasts and promotes queued toasts into available slots.
     */
    public static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        ChatFilterFeature feature = ChatFilterFeature.getInstance();
        if (!feature.isEnabled()) {
            return;
        }

        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.getConnection() == null) {
            activeToasts.clear();
            feature.getToastQueue().clear();
            return;
        }

        ChatFilterConfig config = feature.getConfig();
        long now = System.currentTimeMillis();
        long durationMs = config.toastDurationMs;

        Iterator<Toast> it = activeToasts.iterator();
        while (it.hasNext()) {
            if (now - it.next().createdAtMillis() >= durationMs) {
                it.remove();
            }
        }

        ToastQueue queue = feature.getToastQueue();
        while (activeToasts.size() < config.maxVisibleToasts && !queue.isEmpty()) {
            Toast next = queue.poll();
            if (next != null) {
                activeToasts.add(new Toast(next.title(), next.subtitle(), now));
            }
        }

        if (activeToasts.isEmpty()) {
            return;
        }

        int screenWidth = graphics.guiWidth();
        int screenHeight = graphics.guiHeight();
        Font font = client.font;
        ToastPosition position = config.toastPosition;
        ToastTransition transition = config.toastTransition;

        boolean isRight = position == ToastPosition.BOTTOM_RIGHT || position == ToastPosition.TOP_RIGHT;
        boolean stackUp = position == ToastPosition.BOTTOM_RIGHT || position == ToastPosition.BOTTOM_LEFT;

        int cursorY = switch (position) {
            case BOTTOM_RIGHT, BOTTOM_LEFT -> screenHeight - MARGIN_EDGE;
            case TOP_RIGHT, TOP_LEFT -> MARGIN_EDGE;
            case CENTER_LEFT -> screenHeight / 2;
        };

        for (Toast toast : activeToasts) {
            int cardWidth = computeCardWidth(font, toast.subtitle());
            int maxTextWidth = cardWidth - PADDING_X * 2;

            List<FormattedCharSequence> subtitleLines = font.split(Component.literal(toast.subtitle()), maxTextWidth);
            int visibleLines = Math.min(2, Math.max(1, subtitleLines.size()));
            int cardHeight = 20 + visibleLines * 10;

            int y;
            if (stackUp) {
                y = cursorY - cardHeight;
                if (y < screenHeight / 2) {
                    break;
                }
                cursorY = y - CARD_GAP;
            } else {
                y = cursorY;
                if (position != ToastPosition.CENTER_LEFT && y + cardHeight > screenHeight / 2) {
                    break;
                }
                if (y + cardHeight > screenHeight - MARGIN_EDGE) {
                    break;
                }
                cursorY = y + cardHeight + CARD_GAP;
            }

            long age = now - toast.createdAtMillis();
            long remaining = durationMs - age;
            float inProgress = Math.min(1.0f, age / (float) ANIM_IN_MS);
            float outProgress = remaining < ANIM_OUT_MS ? Math.max(0.0f, remaining / (float) ANIM_OUT_MS) : 1.0f;

            float slideFactor = switch (transition) {
                case SLIDE -> Math.min(inProgress, outProgress);
                case FADE -> 1.0f;
                case SLIDE_AND_FADE -> inProgress;
            };
            float alpha = switch (transition) {
                case SLIDE -> 1.0f;
                case FADE -> Math.min(inProgress, outProgress);
                case SLIDE_AND_FADE -> outProgress;
            };

            int slideDistance = cardWidth + MARGIN_EDGE;
            int slideOffset = Math.round((1.0f - slideFactor) * slideDistance);
            int baseX = isRight ? (screenWidth - MARGIN_EDGE - cardWidth) : MARGIN_EDGE;
            int x = isRight ? (baseX + slideOffset) : (baseX - slideOffset);

            drawCard(graphics, font, x, y, cardWidth, cardHeight, alpha, subtitleLines, visibleLines);
        }
    }

    public static int computeCardWidth(Font font, String subtitle) {
        int titleWidth = font.width(DUNGEON_TITLE);
        int subtitleWidth = font.width(subtitle);
        return Math.clamp(Math.max(titleWidth, subtitleWidth) + PADDING_X * 2, MIN_CARD_WIDTH, MAX_CARD_WIDTH);
    }

    public static void drawCard(GuiGraphicsExtractor graphics, Font font, int x, int y, int cardWidth, int cardHeight,
                                float alpha, List<FormattedCharSequence> subtitleLines, int visibleLines) {
        int bgAlpha = Math.round(0xCC * alpha);
        int borderAlpha = Math.round(0xFF * alpha);
        int textAlpha = Math.round(0xFF * alpha);

        if (textAlpha <= 4) {
            return;
        }

        int bgColor = (bgAlpha << 24) | 0x18181E;
        int borderColor = (borderAlpha << 24) | 0xE04078;
        int subtitleColor = (textAlpha << 24) | 0xFFFFFF;

        graphics.fill(x, y, x + cardWidth, y + cardHeight, bgColor);
        graphics.fill(x, y, x + 2, y + cardHeight, borderColor);

        graphics.text(font, DUNGEON_TITLE, x + PADDING_X, y + 5, (textAlpha << 24) | 0xFFFFFF);

        for (int i = 0; i < visibleLines; i++) {
            graphics.text(font, subtitleLines.get(i), x + PADDING_X, y + 17 + i * 10, subtitleColor);
        }
    }

    private static Component createDungeonTitle() {
        String text = "[Dungeon]";
        MutableComponent result = Component.empty();
        int len = text.length();
        for (int i = 0; i < len; i++) {
            float t = i / (float) (len - 1);
            int r = Math.round(0xB0 + (0xFF - 0xB0) * t);
            int g = Math.round(0x18 + (0x78 - 0x18) * t);
            int b = Math.round(0x28 + (0xC0 - 0x28) * t);
            int rgb = (r << 16) | (g << 8) | b;
            result.append(Component.literal(String.valueOf(text.charAt(i))).withStyle(style -> style.withColor(rgb)));
        }
        return result;
    }
}
