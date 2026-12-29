package me.fauzanium.mixer.itemhighlight;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Renders world-projected floating item highlights (full label or Icon-Only mode),
 * optional off-screen edge indicators, and spotted Toast Notifications (always with icon + name).
 */
public final class ItemHighlightHudRenderer {
    private static final int EDGE_MARGIN = 14;
    private static final int TOAST_MARGIN = 6;
    private static final int TOAST_GAP = 4;
    private static final int MAX_VISIBLE_TOASTS = 3;
    private static final int TOAST_DURATION_MS = 3600;
    private static final int TOAST_ANIM_IN_MS = 220;
    private static final int TOAST_ANIM_OUT_MS = 320;

    private record SpottedToast(String itemName, double distanceMeters, ItemStack iconStack, long createdAtMs) {
    }

    private record PlacedRect(float left, float top, float right, float bottom) {
        boolean overlaps(float l, float t, float r, float b) {
            return l < this.right && r > this.left && t < this.bottom && b > this.top;
        }
    }

    private static final List<SpottedToast> activeToasts = new ArrayList<>();

    private ItemHighlightHudRenderer() {
    }

    /**
     * Enqueues a spotted Toast Notification (always rendered with both item icon and item name).
     */
    public static void enqueueSpottedToast(String itemName, double distanceMeters, ItemStack iconStack) {
        ItemStack snapshot = (iconStack != null && !iconStack.isEmpty())
                ? iconStack.copyWithCount(1)
                : new ItemStack(Items.ENDER_EYE);
        if (activeToasts.size() >= MAX_VISIBLE_TOASTS) {
            activeToasts.remove(0);
        }
        activeToasts.add(new SpottedToast(itemName, distanceMeters, snapshot, System.currentTimeMillis()));
    }

    public static void clearToasts() {
        activeToasts.clear();
    }

    /**
     * HUD render callback registered via {@code HudElementRegistry}.
     */
    public static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        ItemHighlightFeature feature = ItemHighlightFeature.getInstance();
        if (!feature.isEnabled()) {
            return;
        }

        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null || client.getConnection() == null) {
            activeToasts.clear();
            return;
        }

        ItemHighlightConfig config = feature.getConfig();
        int screenWidth = graphics.guiWidth();
        int screenHeight = graphics.guiHeight();
        Font font = client.font;

        List<HighlightedGroundItem> items = feature.getTrackedItems();
        if (!items.isEmpty()) {
            renderFloatingLabels(graphics, deltaTracker, client, font, config, items, screenWidth, screenHeight);
        }

        if (!activeToasts.isEmpty()) {
            renderSpottedToasts(graphics, font, config, screenWidth, screenHeight);
        }
    }

    private static void renderFloatingLabels(
            GuiGraphicsExtractor graphics,
            DeltaTracker deltaTracker,
            Minecraft client,
            Font font,
            ItemHighlightConfig config,
            List<HighlightedGroundItem> items,
            int screenWidth,
            int screenHeight
    ) {
        Camera camera = client.gameRenderer.mainCamera();
        if (!camera.isInitialized()) {
            return;
        }

        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        Vec3 camPos = camera.position();
        Vec3 playerPos = client.player.getPosition(partialTick);
        Vector3fc fwd = camera.forwardVector();
        Vector3fc left = camera.leftVector();
        Vector3fc up = camera.upVector();

        List<HighlightedGroundItem> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparingDouble(HighlightedGroundItem::distanceMeters));

        List<PlacedRect> placedRects = new ArrayList<>(sorted.size());
        List<Runnable> drawCallsNearToFar = new ArrayList<>(sorted.size());

        long now = System.currentTimeMillis();
        float userScale = config.labelScalePercent / 100.0f;
        int baseRgb = config.highlightColor & 0xFFFFFF;
        boolean iconOnly = config.iconOnly;

        for (HighlightedGroundItem item : sorted) {
            Entity anchor = item.anchorEntity();
            if (anchor == null || anchor.isRemoved() || anchor.level() != client.level) {
                continue;
            }

            Vec3 entityPos = anchor.getPosition(partialTick);
            double liveDistance = playerPos.distanceTo(entityPos);
            if (liveDistance > config.maxRange + 2.0) {
                continue;
            }

            Vec3 targetWorldPos = entityPos.add(0.0, item.anchorYOffset(), 0.0);
            Vec3 toTarget = targetWorldPos.subtract(camPos);
            double forwardDot = toTarget.x * fwd.x() + toTarget.y * fwd.y() + toTarget.z * fwd.z();

            boolean inFront = forwardDot > 0.05;
            double rawScreenX = 0.0;
            double rawScreenY = 0.0;
            boolean onScreen = false;

            if (inFront) {
                Vec3 ndc = client.gameRenderer.projectPointToScreen(targetWorldPos);
                if (!Double.isNaN(ndc.x) && !Double.isNaN(ndc.y)
                        && !Double.isInfinite(ndc.x) && !Double.isInfinite(ndc.y)
                        && ndc.z <= 1.0) {
                    rawScreenX = (ndc.x * 0.5 + 0.5) * screenWidth;
                    rawScreenY = (0.5 - ndc.y * 0.5) * screenHeight;
                    onScreen = ndc.x >= -1.0 && ndc.x <= 1.0 && ndc.y >= -1.0 && ndc.y <= 1.0;
                }
            }

            boolean newlySpotted = (now - item.firstSpottedMs()) < 3000L;
            int accentRgb = newlySpotted ? pulseRgb(baseRgb, now) : baseRgb;

            ItemStack renderIcon = item.iconStack();
            if (iconOnly && (renderIcon == null || renderIcon.isEmpty())) {
                renderIcon = new ItemStack(Items.ENDER_EYE);
            }
            boolean hasIcon = iconOnly || (config.showItemIcon && renderIcon != null && !renderIcon.isEmpty());
            final ItemStack finalIcon = renderIcon;

            if (onScreen) {
                float distFactor = (float) Math.clamp(1.06 - liveDistance * 0.0045, 0.76, 1.04);
                float scale = Math.clamp(distFactor * userScale, 0.45f, 2.25f);

                Component labelText = buildGroundLabelComponent(
                        item.displayName(), item.count(), liveDistance,
                        iconOnly, config.showDistance, accentRgb
                );
                boolean hasText = labelText != null;
                int textWidth = hasText ? font.width(labelText) : 0;

                int cardWidth;
                int cardHeight;
                if (hasIcon && !hasText) {
                    cardWidth = 22;
                    cardHeight = 22;
                } else {
                    int iconSpace = hasIcon ? 18 : 0;
                    cardWidth = iconSpace + textWidth + 10;
                    cardHeight = hasIcon ? 20 : 15;
                }
                int pointerGap = 5;

                float scaledW = cardWidth * scale;
                float scaledH = cardHeight * scale;
                float anchorX = (float) Math.clamp(rawScreenX, scaledW * 0.5f + 4.0f, screenWidth - scaledW * 0.5f - 4.0f);
                float bottomY = (float) rawScreenY - pointerGap * scale;
                float topY = bottomY - scaledH;

                int safety = 0;
                while (safety < 5 && overlapsAny(placedRects, anchorX - scaledW * 0.5f, topY, anchorX + scaledW * 0.5f, bottomY)) {
                    topY -= (scaledH + 3.0f);
                    bottomY -= (scaledH + 3.0f);
                    safety++;
                }
                topY = Math.max(4.0f, topY);
                placedRects.add(new PlacedRect(anchorX - scaledW * 0.5f, topY, anchorX + scaledW * 0.5f, topY + scaledH));

                final float drawCenterX = anchorX;
                final float drawTopY = topY;
                final float pointerTipX = (float) rawScreenX;
                final float pointerTipY = (float) rawScreenY;
                final boolean showPointer = safety == 0 && Math.abs(pointerTipX - drawCenterX) < scaledW * 0.45f;

                drawCallsNearToFar.add(() -> drawFloatingCard(
                        graphics, font, finalIcon, hasIcon, null, labelText,
                        drawCenterX, drawTopY, cardWidth, cardHeight, scale,
                        accentRgb, showPointer, pointerTipX, pointerTipY
                ));
            } else if (config.showOffscreenIndicator) {
                double dirX;
                double dirY;
                if (inFront && (rawScreenX != 0.0 || rawScreenY != 0.0)) {
                    dirX = rawScreenX - screenWidth * 0.5;
                    dirY = rawScreenY - screenHeight * 0.5;
                } else {
                    double rightComp = -(toTarget.x * left.x() + toTarget.y * left.y() + toTarget.z * left.z());
                    double upComp = toTarget.x * up.x() + toTarget.y * up.y() + toTarget.z * up.z();
                    dirX = Math.abs(rightComp) < 1.0E-4 ? 1.0 : rightComp;
                    dirY = -upComp * 0.35;
                }

                String arrow = chooseDirectionArrow(dirX, dirY);
                Component prefixArrow = Component.literal(arrow)
                        .withStyle(style -> style.withColor(accentRgb).withBold(true));
                Component edgeText = buildGroundLabelComponent(
                        item.displayName(), item.count(), liveDistance,
                        iconOnly, config.showDistance, accentRgb
                );

                float scale = Math.clamp(0.88f * userScale, 0.45f, 1.75f);
                int arrowSpace = font.width(prefixArrow) + 4;
                int iconSpace = hasIcon ? 18 : 0;
                int textWidth = edgeText != null ? font.width(edgeText) : 0;
                int cardWidth = arrowSpace + iconSpace + textWidth + (edgeText != null ? 10 : 6);
                int cardHeight = hasIcon ? 20 : 15;

                float scaledW = cardWidth * scale;
                float scaledH = cardHeight * scale;
                float cx = screenWidth * 0.5f;
                float cy = screenHeight * 0.5f;
                float halfBoundW = Math.max(20.0f, cx - EDGE_MARGIN - scaledW * 0.5f);
                float halfBoundH = Math.max(20.0f, cy - EDGE_MARGIN - scaledH * 0.5f);

                double absDx = Math.max(1.0E-4, Math.abs(dirX));
                double absDy = Math.max(1.0E-4, Math.abs(dirY));
                double t = Math.min(halfBoundW / absDx, halfBoundH / absDy);

                float edgeCenterX = (float) (cx + dirX * t);
                float edgeTopY = (float) (cy + dirY * t) - scaledH * 0.5f;

                int safety = 0;
                while (safety < 5 && overlapsAny(placedRects, edgeCenterX - scaledW * 0.5f, edgeTopY, edgeCenterX + scaledW * 0.5f, edgeTopY + scaledH)) {
                    edgeTopY += (edgeTopY < cy ? (scaledH + 3.0f) : -(scaledH + 3.0f));
                    safety++;
                }
                edgeTopY = Math.clamp(edgeTopY, 4.0f, Math.max(4.0f, screenHeight - scaledH - 4.0f));
                placedRects.add(new PlacedRect(edgeCenterX - scaledW * 0.5f, edgeTopY, edgeCenterX + scaledW * 0.5f, edgeTopY + scaledH));

                final float drawCenterX = edgeCenterX;
                final float drawTopY = edgeTopY;
                drawCallsNearToFar.add(() -> drawFloatingCard(
                        graphics, font, finalIcon, hasIcon, prefixArrow, edgeText,
                        drawCenterX, drawTopY, cardWidth, cardHeight, scale,
                        accentRgb, false, 0.0f, 0.0f
                ));
            }
        }

        // Draw far-to-near so closer ground drops render on top
        for (int i = drawCallsNearToFar.size() - 1; i >= 0; i--) {
            graphics.nextStratum();
            drawCallsNearToFar.get(i).run();
        }
    }

    private static void drawFloatingCard(
            GuiGraphicsExtractor graphics,
            Font font,
            ItemStack iconStack,
            boolean hasIcon,
            Component leadingArrow,
            Component labelText,
            float centerX,
            float topY,
            int cardWidth,
            int cardHeight,
            float scale,
            int accentRgb,
            boolean showPointer,
            float pointerTipX,
            float pointerTipY
    ) {
        int bgColor = 0xDC12121A;
        int borderColor = 0xFF000000 | accentRgb;
        int topHighlight = (0x55 << 24) | accentRgb;

        if (showPointer) {
            int tipX = Math.round(pointerTipX);
            int tipY = Math.round(pointerTipY);
            int baseBottomY = Math.round(topY + cardHeight * scale);
            if (tipY > baseBottomY) {
                graphics.fill(tipX - 1, baseBottomY, tipX + 1, tipY, borderColor);
                graphics.fill(tipX - 2, baseBottomY, tipX + 2, Math.min(tipY, baseBottomY + 2), borderColor);
            }
        }

        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(centerX - (cardWidth * scale) * 0.5f, topY);
        pose.scale(scale, scale);

        graphics.fill(0, 0, cardWidth, cardHeight, bgColor);
        graphics.fill(1, 1, cardWidth - 1, 2, topHighlight);
        graphics.outline(0, 0, cardWidth, cardHeight, borderColor);

        boolean pureCenteredIcon = hasIcon && leadingArrow == null && labelText == null;
        if (!pureCenteredIcon) {
            graphics.fill(1, 1, 3, cardHeight - 1, borderColor);
        }

        if (pureCenteredIcon && iconStack != null) {
            graphics.fakeItem(iconStack, (cardWidth - 16) / 2, (cardHeight - 16) / 2);
        } else {
            int contentX = 5;
            int textY = (cardHeight - font.lineHeight) / 2 + 1;
            if (leadingArrow != null) {
                graphics.text(font, leadingArrow, contentX, textY, 0xFFFFFFFF, true);
                contentX += font.width(leadingArrow) + 4;
            }
            if (hasIcon && iconStack != null) {
                graphics.fakeItem(iconStack, contentX, (cardHeight - 16) / 2);
                contentX += 18;
            }
            if (labelText != null) {
                graphics.text(font, labelText, contentX, textY, 0xFFFFFFFF, true);
            }
        }

        pose.popMatrix();
    }

    /**
     * Renders active Toast Notifications. Regardless of {@code config.iconOnly},
     * Toast Notifications ALWAYS render both the item icon AND the item name.
     */
    private static void renderSpottedToasts(
            GuiGraphicsExtractor graphics,
            Font font,
            ItemHighlightConfig config,
            int screenWidth,
            int screenHeight
    ) {
        long now = System.currentTimeMillis();
        Iterator<SpottedToast> it = activeToasts.iterator();
        while (it.hasNext()) {
            if (now - it.next().createdAtMs() >= TOAST_DURATION_MS) {
                it.remove();
            }
        }
        if (activeToasts.isEmpty()) {
            return;
        }

        ItemHighlightToastPosition pos = config.toastPosition;
        boolean stackUp = pos == ItemHighlightToastPosition.BOTTOM_RIGHT || pos == ItemHighlightToastPosition.BOTTOM_LEFT;
        boolean isRight = pos == ItemHighlightToastPosition.TOP_RIGHT || pos == ItemHighlightToastPosition.BOTTOM_RIGHT;
        boolean isLeft = pos == ItemHighlightToastPosition.TOP_LEFT || pos == ItemHighlightToastPosition.BOTTOM_LEFT;

        int cursorY = stackUp ? (screenHeight - TOAST_MARGIN) : (pos == ItemHighlightToastPosition.TOP_CENTER ? 24 : TOAST_MARGIN);
        int baseAccent = config.highlightColor & 0xFFFFFF;
        int accentRgb = pulseRgb(baseAccent, now);

        for (SpottedToast toast : activeToasts) {
            long age = now - toast.createdAtMs();
            long remaining = TOAST_DURATION_MS - age;
            float inProgress = Math.min(1.0f, age / (float) TOAST_ANIM_IN_MS);
            float outProgress = remaining < TOAST_ANIM_OUT_MS ? Math.max(0.0f, remaining / (float) TOAST_ANIM_OUT_MS) : 1.0f;
            float factor = Math.min(inProgress, outProgress);
            int alpha = Math.round(255.0f * factor);
            if (alpha <= 6) {
                continue;
            }

            Component header = Component.literal("\u2726 Item Spotted")
                    .withStyle(style -> style.withColor(accentRgb).withBold(true));
            MutableComponent subtitle = Component.literal(toast.itemName()).withStyle(ChatFormatting.WHITE);
            if (toast.distanceMeters() >= 0.0) {
                subtitle.append(Component.literal(String.format(Locale.ROOT, " (%.1fm)", toast.distanceMeters()))
                        .withStyle(ChatFormatting.AQUA));
            }

            int iconSpace = 22;
            int textWidth = Math.max(font.width(header), font.width(subtitle));
            int cardWidth = Math.clamp(iconSpace + textWidth + 14, 145, 230);
            int cardHeight = 30;

            int y;
            if (stackUp) {
                y = cursorY - cardHeight;
                cursorY = y - TOAST_GAP;
            } else {
                y = cursorY;
                cursorY = y + cardHeight + TOAST_GAP;
            }

            int x;
            int drawY = y;
            if (isRight) {
                int slide = Math.round((1.0f - inProgress) * (cardWidth + TOAST_MARGIN));
                x = screenWidth - TOAST_MARGIN - cardWidth + slide;
            } else if (isLeft) {
                int slide = Math.round((1.0f - inProgress) * (cardWidth + TOAST_MARGIN));
                x = TOAST_MARGIN - slide;
            } else {
                x = (screenWidth - cardWidth) / 2;
                drawY = y + Math.round((1.0f - factor) * -16.0f);
            }

            int bgAlpha = Math.round(0xE0 * outProgress);
            int borderAlpha = Math.round(0xFF * outProgress);
            int textAlpha = Math.round(0xFF * outProgress);
            if (textAlpha <= 6) {
                continue;
            }

            int bgColor = (bgAlpha << 24) | 0x161620;
            int borderColor = (borderAlpha << 24) | accentRgb;
            int textColor = (textAlpha << 24) | 0xFFFFFF;

            graphics.nextStratum();
            graphics.fill(x, drawY, x + cardWidth, drawY + cardHeight, bgColor);
            graphics.outline(x, drawY, cardWidth, cardHeight, borderColor);
            graphics.fill(x + 1, drawY + 1, x + 4, drawY + cardHeight - 1, borderColor);

            if (toast.iconStack() != null && !toast.iconStack().isEmpty() && outProgress > 0.25f) {
                graphics.fakeItem(toast.iconStack(), x + 8, drawY + (cardHeight - 16) / 2);
            }

            int textX = x + 28;
            graphics.text(font, header, textX, drawY + 5, textColor, true);
            graphics.text(font, subtitle, textX, drawY + 17, textColor, true);
        }
    }

    /**
     * Builds the text component for floating ground badges, or {@code null} when {@code iconOnly}
     * is enabled and {@code showDistance} is disabled (pure icon badge).
     */
    private static Component buildGroundLabelComponent(
            String displayName,
            int count,
            double distanceMeters,
            boolean iconOnly,
            boolean showDistance,
            int accentRgb
    ) {
        if (iconOnly) {
            if (!showDistance) {
                return null;
            }
            ChatFormatting distColor = distanceMeters <= 8.0
                    ? ChatFormatting.GREEN
                    : (distanceMeters <= 24.0 ? ChatFormatting.YELLOW : ChatFormatting.AQUA);
            return Component.literal(String.format(Locale.ROOT, "%.1fm", distanceMeters)).withStyle(distColor);
        }

        MutableComponent root = Component.empty();
        root.append(Component.literal("\u2726 ").withStyle(style -> style.withColor(accentRgb)));
        root.append(Component.literal(displayName).withStyle(style -> style.withColor(0xFFFFFF).withBold(true)));

        if (count > 1) {
            root.append(Component.literal(" x" + count).withStyle(ChatFormatting.GOLD));
        }

        if (showDistance) {
            ChatFormatting distColor = distanceMeters <= 8.0
                    ? ChatFormatting.GREEN
                    : (distanceMeters <= 24.0 ? ChatFormatting.YELLOW : ChatFormatting.AQUA);
            root.append(Component.literal(String.format(Locale.ROOT, " [%.1fm]", distanceMeters)).withStyle(distColor));
        }
        return root;
    }

    private static String chooseDirectionArrow(double dx, double dy) {
        if (Math.abs(dx) >= Math.abs(dy) * 1.15) {
            return dx < 0.0 ? "\u25C0" : "\u25B6";
        }
        return dy < 0.0 ? "\u25B2" : "\u25BC";
    }

    private static boolean overlapsAny(List<PlacedRect> placed, float l, float t, float r, float b) {
        for (PlacedRect rect : placed) {
            if (rect.overlaps(l, t, r, b)) {
                return true;
            }
        }
        return false;
    }

    private static int pulseRgb(int baseRgb, long nowMs) {
        double wave = 0.5 + 0.5 * Math.sin(nowMs * 0.012);
        int r = (baseRgb >> 16) & 0xFF;
        int g = (baseRgb >> 8) & 0xFF;
        int b = baseRgb & 0xFF;
        int nr = Math.min(255, (int) Math.round(r + (255 - r) * 0.42 * wave));
        int ng = Math.min(255, (int) Math.round(g + (255 - g) * 0.42 * wave));
        int nb = Math.min(255, (int) Math.round(b + (255 - b) * 0.42 * wave));
        return (nr << 16) | (ng << 8) | nb;
    }
}
