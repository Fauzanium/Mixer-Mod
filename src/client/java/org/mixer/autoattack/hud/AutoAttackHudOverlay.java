package org.mixer.autoattack.hud;

import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.mixer.autoattack.config.AutoAttackConfig;
import org.mixer.autoattack.gui.HudPositionEditorScreen;
import org.mixer.autoattack.skill.WeaponSkillManager;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

/**
 * Renders the Auto-Attack custom HP bar, buff/debuff icons, weapon skill cooldown cards, and optional status indicator.
 */
public final class AutoAttackHudOverlay {
    public static final int BUFF_ICON_SIZE = 18;
    public static final int BUFF_ICON_GAP = 2;
    public static final int BUFF_ICONS_PER_ROW = 4;
    public static final int BUFF_GROUP_WIDTH = 78;
    public static final int SKILL_CARD_HEIGHT = 29;
    public static final int SKILL_CARD_GAP = 5;
    public static final int HP_HUD_WIDTH = 82;
    public static final int HP_TEXT_HEIGHT = 10;
    public static final int HP_BAR_HEIGHT = 9;
    public static final int HP_HUD_HEIGHT = 19;
    public static final int SCREEN_PADDING = 4;

    private final AutoAttackConfig config;
    private final WeaponSkillManager skillManager;
    private final PlayerHpTracker hpTracker;
    private long lastHudRenderTimeMs = 0L;

    public AutoAttackHudOverlay(AutoAttackConfig config, WeaponSkillManager skillManager, PlayerHpTracker hpTracker) {
        this.config = config;
        this.skillManager = skillManager;
        this.hpTracker = hpTracker;
    }

    public void renderBackgroundHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        this.renderHudByZFilter(graphics, true);
    }

    public void renderForegroundHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        this.renderHudByZFilter(graphics, false);
        this.renderActiveIndicator(graphics);
    }

    private void renderActiveIndicator(GuiGraphicsExtractor graphics) {
        if (!this.config.enabled || !this.config.showHudIndicator) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null || client.gui.screen() instanceof HudPositionEditorScreen) {
            return;
        }
        graphics.nextStratum();
        Component label = Component.literal("[Auto-Attack: ON]").withStyle(ChatFormatting.GREEN);
        graphics.text(client.font, label, 6, 6, -1, true);
    }

    private void renderHudByZFilter(GuiGraphicsExtractor graphics, boolean negativeZOnly) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            return;
        }
        this.lastHudRenderTimeMs = System.currentTimeMillis();
        if (client.gui.screen() instanceof HudPositionEditorScreen) {
            return;
        }
        int screenWidth = client.getWindow().getGuiScaledWidth();
        int screenHeight = client.getWindow().getGuiScaledHeight();
        List<OrderedLayerTask> tasks = new ArrayList<>(3);
        IconHitBox[] hoveredBuffHolder = new IconHitBox[1];
        int[] freeMouseCoords = new int[]{-1, -1};
        boolean freeCursorOnHud = client.gui.screen() == null && !client.mouseHandler.isMouseGrabbed();
        if (freeCursorOnHud) {
            freeMouseCoords[0] = (int) client.mouseHandler.getScaledXPos(client.getWindow());
            freeMouseCoords[1] = (int) client.mouseHandler.getScaledYPos(client.getWindow());
        }

        boolean hpMatchesPass = negativeZOnly ? this.config.hpBarZIndex < 0 : this.config.hpBarZIndex >= 0;
        if (hpMatchesPass && this.config.customHpBarEnabled && this.shouldShowPlayerHealth(player)) {
            tasks.add(new OrderedLayerTask(this.config.hpBarZIndex, 0, () -> {
                HudBounds hpBounds = this.computeHpHudBounds(screenWidth, screenHeight);
                PlayerHpTracker.HpSnapshot snapshot = this.hpTracker.getSnapshot(player, client.level);
                this.drawHpBarAt(graphics, client.font, snapshot, hpBounds.x(), hpBounds.y());
            }));
        }

        boolean buffMatchesPass = negativeZOnly ? this.config.buffHudZIndex < 0 : this.config.buffHudZIndex >= 0;
        List<BuffIconEntry> buffEntries;
        if (buffMatchesPass && this.config.showBuffIconsAboveFood && !player.isSpectator() && !(buffEntries = this.collectActiveBuffAndDebuffEntries(player)).isEmpty()) {
            tasks.add(new OrderedLayerTask(this.config.buffHudZIndex, 1, () -> {
                List<IconHitBox> boxes = this.layoutBuffIcons(player, buffEntries, screenWidth, screenHeight);
                for (IconHitBox box : boxes) {
                    boolean isHovered = freeCursorOnHud && box.contains(freeMouseCoords[0], freeMouseCoords[1]);
                    if (isHovered) {
                        hoveredBuffHolder[0] = box;
                    }
                    this.drawBuffIconBox(graphics, box, isHovered);
                }
            }));
        }

        boolean skillMatchesPass = negativeZOnly ? this.config.skillHudZIndex < 0 : this.config.skillHudZIndex >= 0;
        List<WeaponSkillManager.HudSkillEntry> skillEntries;
        if (skillMatchesPass && this.config.skillNotifyMode.showHud() && !(skillEntries = this.skillManager.collectRightHudEntries(player)).isEmpty()) {
            tasks.add(new OrderedLayerTask(this.config.skillHudZIndex, 2, () -> {
                HudBounds bounds = this.computeSkillHudBounds(client.font, skillEntries, screenWidth, screenHeight);
                this.drawSkillCardsAt(graphics, client.font, skillEntries, bounds.x(), bounds.y(), bounds.width());
            }));
        }

        if (tasks.isEmpty()) {
            return;
        }
        tasks.sort(Comparator.comparingInt(OrderedLayerTask::zIndex).thenComparingInt(OrderedLayerTask::tieBreaker));
        for (OrderedLayerTask task : tasks) {
            graphics.nextStratum();
            task.drawAction().run();
        }
        if (hoveredBuffHolder[0] != null) {
            graphics.nextStratum();
            this.drawCustomTooltipBox(graphics, client.font, buildTooltipLines(hoveredBuffHolder[0].entry()), freeMouseCoords[0], freeMouseCoords[1], screenWidth, screenHeight);
        }
    }

    private boolean shouldShowPlayerHealth(LocalPlayer player) {
        if (player.isSpectator()) {
            return false;
        }
        return !player.isCreative() || this.hpTracker.hasActiveServerHp();
    }

    public void renderScreenHoverOverlay(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (screen instanceof HudPositionEditorScreen || !this.config.showBuffIconsAboveFood) {
            return;
        }
        if (System.currentTimeMillis() - this.lastHudRenderTimeMs > 500L) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || client.level == null || player.isSpectator()) {
            return;
        }
        List<BuffIconEntry> buffEntries = this.collectActiveBuffAndDebuffEntries(player);
        if (buffEntries.isEmpty()) {
            return;
        }
        int screenWidth = client.getWindow().getGuiScaledWidth();
        int screenHeight = client.getWindow().getGuiScaledHeight();
        List<IconHitBox> boxes = this.layoutBuffIcons(player, buffEntries, screenWidth, screenHeight);
        for (IconHitBox box : boxes) {
            if (box.contains(mouseX, mouseY)) {
                int highlightColor = box.entry().buff() ? -8650838 : -34182;
                graphics.outline(box.x() - 1, box.y() - 1, box.size() + 2, box.size() + 2, highlightColor);
                graphics.setComponentTooltipForNextFrame(client.font, buildTooltipLines(box.entry()), mouseX, mouseY);
                break;
            }
        }
    }

    public PlayerHpTracker.HpSnapshot getEditorHpSnapshot(LocalPlayer player) {
        Minecraft client = Minecraft.getInstance();
        if (player != null && client.level != null) {
            return this.hpTracker.getSnapshot(player, client.level);
        }
        return new PlayerHpTracker.HpSnapshot(170.0, 170.0, 1.0f, 1.0f, 0.0f, false, "170/170");
    }

    public float getHpScale() {
        return Math.clamp(this.config.hpBarScalePercent, AutoAttackConfig.MIN_HUD_SCALE_PERCENT, AutoAttackConfig.MAX_HUD_SCALE_PERCENT) / 100.0f;
    }

    public float getBuffScale() {
        return Math.clamp(this.config.buffHudScalePercent, AutoAttackConfig.MIN_HUD_SCALE_PERCENT, AutoAttackConfig.MAX_HUD_SCALE_PERCENT) / 100.0f;
    }

    public float getSkillScale() {
        return Math.clamp(this.config.skillHudScalePercent, AutoAttackConfig.MIN_HUD_SCALE_PERCENT, AutoAttackConfig.MAX_HUD_SCALE_PERCENT) / 100.0f;
    }

    public HudBounds computeHpHudBounds(int screenWidth, int screenHeight) {
        float scale = this.getHpScale();
        int scaledW = Math.max(1, Math.round(HP_HUD_WIDTH * scale));
        int scaledH = Math.max(1, Math.round(HP_HUD_HEIGHT * scale));
        int x;
        int y;
        if (this.config.customHpHudPos) {
            int maxX = Math.max(SCREEN_PADDING, screenWidth - scaledW - SCREEN_PADDING);
            int maxY = Math.max(SCREEN_PADDING, screenHeight - scaledH - SCREEN_PADDING);
            x = SCREEN_PADDING + (int) Math.round(this.config.hpHudRelX * (double) (maxX - SCREEN_PADDING));
            y = SCREEN_PADDING + (int) Math.round(this.config.hpHudRelY * (double) (maxY - SCREEN_PADDING));
        } else {
            x = screenWidth / 2 - 91;
            y = (screenHeight - 30) - scaledH;
        }
        return new HudBounds(x, y, scaledW, scaledH);
    }

    public void applyCustomHpHudTopLeft(int newX, int newY, int screenWidth, int screenHeight) {
        float scale = this.getHpScale();
        int scaledW = Math.max(1, Math.round(HP_HUD_WIDTH * scale));
        int scaledH = Math.max(1, Math.round(HP_HUD_HEIGHT * scale));
        int maxX = Math.max(5, screenWidth - scaledW - SCREEN_PADDING);
        int maxY = Math.max(5, screenHeight - scaledH - SCREEN_PADDING);
        int clampedX = Math.clamp(newX, SCREEN_PADDING, maxX);
        int clampedY = Math.clamp(newY, SCREEN_PADDING, maxY);
        this.config.customHpHudPos = true;
        this.config.hpHudRelX = (double) (clampedX - SCREEN_PADDING) / (double) Math.max(1, maxX - SCREEN_PADDING);
        this.config.hpHudRelY = (double) (clampedY - SCREEN_PADDING) / (double) Math.max(1, maxY - SCREEN_PADDING);
    }

    public void drawHpBarAt(GuiGraphicsExtractor graphics, Font font, PlayerHpTracker.HpSnapshot snapshot, int x, int y) {
        float scale = this.getHpScale();
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate((float) x, (float) y);
        pose.scale(scale, scale);

        String[] parts = snapshot.formattedLabel().split("/", 2);
        String curPart = parts.length > 0 ? parts[0] : "0";
        String maxPart = parts.length > 1 ? parts[1] : "0";
        ChatFormatting curColor = snapshot.damageFlashing() ? ChatFormatting.WHITE : (snapshot.overhealRatio() > 0.0f ? ChatFormatting.GOLD : ChatFormatting.RED);
        MutableComponent hpText = Component.literal(curPart).withStyle(curColor)
                .append(Component.literal("/" + maxPart).withStyle(ChatFormatting.GRAY))
                .append(Component.literal("\u2764").withStyle(ChatFormatting.RED));
        int textWidth = font.width(hpText);
        int textX = (HP_HUD_WIDTH - textWidth) / 2;
        graphics.text(font, hpText, textX, 1, -1, true);

        int barY = HP_TEXT_HEIGHT;
        int borderColor = snapshot.damageFlashing() ? -1 : -11920350;
        graphics.fill(0, barY, HP_HUD_WIDTH, barY + HP_BAR_HEIGHT, -435351788);
        graphics.outline(0, barY, HP_HUD_WIDTH, HP_BAR_HEIGHT, borderColor);

        int ix = 1;
        int iy = barY + 1;
        int iw = 80;
        int ih = 7;
        graphics.fill(ix, iy, ix + iw, iy + ih, -870445550);
        int trailWidth = Math.round((float) iw * snapshot.trailRatio());
        if (trailWidth > 0) {
            graphics.fill(ix, iy, ix + trailWidth, iy + ih, -1671646);
        }
        int fillWidth = Math.round((float) iw * snapshot.fillRatio());
        if (fillWidth > 0) {
            boolean criticalPulse = snapshot.fillRatio() < 0.22f && System.currentTimeMillis() / 180L % 2L == 0L;
            int topFill = criticalPulse ? -34182 : (snapshot.fillRatio() < 0.35f ? -40120 : -47273);
            int bottomFill = criticalPulse ? -1556200 : -4179669;
            int topHalf = ih / 2 + 1;
            graphics.fill(ix, iy, ix + fillWidth, iy + topHalf, topFill);
            graphics.fill(ix, iy + topHalf, ix + fillWidth, iy + ih, bottomFill);
            graphics.fill(ix, iy, ix + fillWidth, iy + 1, 0x38FFFFFF);
        }
        if (snapshot.overhealRatio() > 0.0f) {
            int shieldWidth = Math.round((float) iw * snapshot.overhealRatio());
            if (shieldWidth > 0) {
                graphics.fill(ix, iy, ix + shieldWidth, iy + ih, -1140862166);
            }
        }
        for (int quarter = 1; quarter <= 3; ++quarter) {
            int notchX = ix + iw * quarter / 4;
            graphics.fill(notchX, iy, notchX + 1, iy + ih, 0x3A000000);
        }

        pose.popMatrix();
    }

    public List<WeaponSkillManager.HudSkillEntry> getEditorSkillEntries(LocalPlayer player) {
        List<WeaponSkillManager.HudSkillEntry> live = player != null ? this.skillManager.collectRightHudEntries(player) : List.of();
        if (!live.isEmpty()) {
            return live;
        }
        return List.of(
                new WeaponSkillManager.HudSkillEntry(WeaponSkillManager.HandSlot.MAIN_HAND, new ItemStack(Items.WOODEN_HOE), "Magical Scarlet", "Cursed Beam", WeaponSkillManager.TriggerType.RIGHT_CLICK, 5.0, 0.0, true, false),
                new WeaponSkillManager.HudSkillEntry(WeaponSkillManager.HandSlot.OFF_HAND, new ItemStack(Items.DIAMOND_HOE), "Desolator", "Weaken Target", WeaponSkillManager.TriggerType.ATTACK, 5.0, 3.2, false, false)
        );
    }

    public int computeBaseSkillCardWidth(Font font, List<WeaponSkillManager.HudSkillEntry> entries) {
        int cardWidth = 148;
        for (WeaponSkillManager.HudSkillEntry entry : entries) {
            String headerPlain = "[" + entry.handSlot().label() + "] " + entry.skillName();
            int needed = font.width(headerPlain) + 32;
            if (needed > cardWidth) {
                cardWidth = Math.min(200, needed);
            }
        }
        return cardWidth;
    }

    public HudBounds computeSkillHudBounds(Font font, List<WeaponSkillManager.HudSkillEntry> entries, int screenWidth, int screenHeight) {
        int baseCardWidth = this.computeBaseSkillCardWidth(font, entries);
        int count = Math.max(1, entries.size());
        int baseTotalHeight = count * SKILL_CARD_HEIGHT + (count - 1) * SKILL_CARD_GAP;
        float scale = this.getSkillScale();
        int scaledW = Math.max(1, Math.round(baseCardWidth * scale));
        int scaledH = Math.max(1, Math.round(baseTotalHeight * scale));
        int x;
        int y;
        if (this.config.customSkillHudPos) {
            int maxX = Math.max(SCREEN_PADDING, screenWidth - scaledW - SCREEN_PADDING);
            int maxY = Math.max(SCREEN_PADDING, screenHeight - scaledH - SCREEN_PADDING);
            x = SCREEN_PADDING + (int) Math.round(this.config.skillHudRelX * (double) (maxX - SCREEN_PADDING));
            y = SCREEN_PADDING + (int) Math.round(this.config.skillHudRelY * (double) (maxY - SCREEN_PADDING));
        } else {
            x = Math.max(SCREEN_PADDING, screenWidth - scaledW - 6);
            y = Math.max(36, (screenHeight - scaledH) / 2);
        }
        return new HudBounds(x, y, scaledW, scaledH);
    }

    public void applyCustomSkillHudTopLeft(int newX, int newY, int boxWidth, int boxHeight, int screenWidth, int screenHeight) {
        int maxX = Math.max(5, screenWidth - boxWidth - SCREEN_PADDING);
        int maxY = Math.max(5, screenHeight - boxHeight - SCREEN_PADDING);
        int clampedX = Math.clamp(newX, SCREEN_PADDING, maxX);
        int clampedY = Math.clamp(newY, SCREEN_PADDING, maxY);
        this.config.customSkillHudPos = true;
        this.config.skillHudRelX = (double) (clampedX - SCREEN_PADDING) / (double) Math.max(1, maxX - SCREEN_PADDING);
        this.config.skillHudRelY = (double) (clampedY - SCREEN_PADDING) / (double) Math.max(1, maxY - SCREEN_PADDING);
    }

    public void drawSkillCardsAt(GuiGraphicsExtractor graphics, Font font, List<WeaponSkillManager.HudSkillEntry> entries, int cardX, int startY, int ignoredScaledWidth) {
        int baseCardWidth = this.computeBaseSkillCardWidth(font, entries);
        float scale = this.getSkillScale();
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate((float) cardX, (float) startY);
        pose.scale(scale, scale);

        long now = System.currentTimeMillis();
        boolean pulseBright = now / 220L % 2L == 0L;
        for (int i = 0; i < entries.size(); ++i) {
            WeaponSkillManager.HudSkillEntry entry = entries.get(i);
            int y = i * (SKILL_CARD_HEIGHT + SKILL_CARD_GAP);
            int bgColor = entry.justBecameReady() ? -669964775 : -871361507;
            int borderColor;
            int accentColor;
            if (entry.ready()) {
                borderColor = entry.justBecameReady() && pulseBright ? -10027145 : -13710223;
                accentColor = -13710223;
            } else {
                borderColor = -1671646;
                accentColor = -812014;
            }
            graphics.fill(0, y, baseCardWidth, y + SKILL_CARD_HEIGHT, bgColor);
            graphics.outline(0, y, baseCardWidth, SKILL_CARD_HEIGHT, borderColor);
            graphics.fill(1, y + 1, 4, y + SKILL_CARD_HEIGHT - 1, accentColor);
            if (entry.iconStack() != null && !entry.iconStack().isEmpty()) {
                graphics.fakeItem(entry.iconStack(), 6, y + 6);
            }
            int textX = 25;
            int maxTextWidth = baseCardWidth - 29;
            ChatFormatting handColor = entry.handSlot() == WeaponSkillManager.HandSlot.MAIN_HAND ? ChatFormatting.AQUA : ChatFormatting.LIGHT_PURPLE;
            String trimmedSkillName = trimToWidth(font, entry.skillName(), maxTextWidth - font.width("[" + entry.handSlot().label() + "] "));
            MutableComponent titleLine = Component.literal("[" + entry.handSlot().label() + "] ").withStyle(handColor)
                    .append(Component.literal(trimmedSkillName).withStyle(ChatFormatting.WHITE));
            graphics.text(font, titleLine, textX, y + 5, -1, true);
            if (entry.ready()) {
                String readyLabel = entry.justBecameReady() ? "\u2714 SKILL READY!" : "\u25cf Skill Ready";
                graphics.text(font, Component.literal(readyLabel), textX, y + 16, -11141291, true);
                continue;
            }
            String cdLabel = String.format(Locale.ROOT, "Cooldown: %.1fs", entry.remainingSeconds());
            graphics.text(font, Component.literal(cdLabel), textX, y + 16, -13244, true);
            if (entry.totalCooldownSeconds() > 0.0) {
                float ratio = (float) Math.clamp(entry.remainingSeconds() / entry.totalCooldownSeconds(), 0.0, 1.0);
                int barFullWidth = baseCardWidth - 8;
                int barFilled = Math.round((float) barFullWidth * ratio);
                int barX = 5;
                int barY = y + SKILL_CARD_HEIGHT - 3;
                graphics.fill(barX, barY, barX + barFullWidth, barY + 2, 0x66000000);
                graphics.fill(barX, barY, barX + barFilled, barY + 2, -812014);
            }
        }

        pose.popMatrix();
    }

    public List<BuffIconEntry> getEditorBuffEntries(LocalPlayer player) {
        List<BuffIconEntry> live = player != null ? this.collectActiveBuffAndDebuffEntries(player) : List.of();
        if (!live.isEmpty()) {
            return live;
        }
        return List.of(
                new BuffIconEntry(Component.literal("Speed II"), true, "00:45 (45.0s)", "Preview Buff", Identifier.withDefaultNamespace("mob_effect/speed"), 0.75f),
                new BuffIconEntry(Component.literal("Strength I"), true, "01:20 (80s)", "Preview Buff", Identifier.withDefaultNamespace("mob_effect/strength"), 0.9f),
                new BuffIconEntry(Component.literal("Weakness I"), false, "00:15 (15.0s)", "Preview Debuff", Identifier.withDefaultNamespace("mob_effect/weakness"), 0.6f),
                new BuffIconEntry(Component.literal("Poison I"), false, "00:08 (8.0s)", "Preview Debuff", Identifier.withDefaultNamespace("mob_effect/poison"), 0.4f)
        );
    }

    private int getScaledBuffIconSize() {
        return Math.max(9, Math.round(BUFF_ICON_SIZE * this.getBuffScale()));
    }

    private int getScaledBuffIconGap() {
        return Math.max(1, Math.round(BUFF_ICON_GAP * this.getBuffScale()));
    }

    private int getScaledBuffGroupWidth() {
        int s = this.getScaledBuffIconSize();
        int g = this.getScaledBuffIconGap();
        return BUFF_ICONS_PER_ROW * s + (BUFF_ICONS_PER_ROW - 1) * g;
    }

    public HudBounds computeBuffAnchorBounds(LocalPlayer player, int screenWidth, int screenHeight) {
        int groupWidth = this.getScaledBuffGroupWidth();
        int iconSize = this.getScaledBuffIconSize();
        int x;
        int y;
        if (this.config.customBuffHudPos) {
            int maxX = Math.max(SCREEN_PADDING, screenWidth - groupWidth - SCREEN_PADDING);
            int maxY = Math.max(SCREEN_PADDING, screenHeight - iconSize - SCREEN_PADDING);
            x = SCREEN_PADDING + (int) Math.round(this.config.buffHudRelX * (double) (maxX - SCREEN_PADDING));
            y = SCREEN_PADDING + (int) Math.round(this.config.buffHudRelY * (double) (maxY - SCREEN_PADDING));
        } else {
            int centerX = screenWidth / 2;
            int foodRightX = centerX + 91;
            int foodTopY = screenHeight - 39;
            if (player != null && player.getAirSupply() < player.getMaxAirSupply()) {
                foodTopY -= 10;
            }
            x = foodRightX - groupWidth;
            y = foodTopY - iconSize - 3;
        }
        return new HudBounds(x, y, groupWidth, iconSize);
    }

    public void applyCustomBuffAnchorTopLeft(int newX, int newY, int screenWidth, int screenHeight) {
        int groupWidth = this.getScaledBuffGroupWidth();
        int iconSize = this.getScaledBuffIconSize();
        int maxX = Math.max(5, screenWidth - groupWidth - SCREEN_PADDING);
        int maxY = Math.max(5, screenHeight - iconSize - SCREEN_PADDING);
        int clampedX = Math.clamp(newX, SCREEN_PADDING, maxX);
        int clampedY = Math.clamp(newY, SCREEN_PADDING, maxY);
        this.config.customBuffHudPos = true;
        this.config.buffHudRelX = (double) (clampedX - SCREEN_PADDING) / (double) Math.max(1, maxX - SCREEN_PADDING);
        this.config.buffHudRelY = (double) (clampedY - SCREEN_PADDING) / (double) Math.max(1, maxY - SCREEN_PADDING);
    }

    public List<IconHitBox> layoutBuffIcons(LocalPlayer player, List<BuffIconEntry> entries, int screenWidth, int screenHeight) {
        if (entries.isEmpty()) {
            return List.of();
        }
        int iconSize = this.getScaledBuffIconSize();
        int gap = this.getScaledBuffIconGap();
        HudBounds anchor = this.computeBuffAnchorBounds(player, screenWidth, screenHeight);
        boolean alignRight = !this.config.customBuffHudPos || this.config.buffHudRelX >= 0.5;
        boolean growUp = !this.config.customBuffHudPos || this.config.buffHudRelY >= 0.5;
        int step = iconSize + gap;
        List<IconHitBox> boxes = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); ++i) {
            int col = i % BUFF_ICONS_PER_ROW;
            int row = i / BUFF_ICONS_PER_ROW;
            int x = alignRight ? anchor.x() + anchor.width() - iconSize - col * step : anchor.x() + col * step;
            int y = growUp ? anchor.y() - row * step : anchor.y() + row * step;
            boxes.add(new IconHitBox(x, y, iconSize, entries.get(i)));
        }
        return boxes;
    }

    public List<BuffIconEntry> collectActiveBuffAndDebuffEntries(LocalPlayer player) {
        List<BuffIconEntry> list = new ArrayList<>();
        List<MobEffectInstance> activeEffects = new ArrayList<>(player.getActiveEffects());
        activeEffects.sort(Comparator.comparing(inst -> inst.getEffect().value().getCategory() == MobEffectCategory.HARMFUL));
        for (MobEffectInstance instance : activeEffects) {
            MobEffect effect = instance.getEffect().value();
            boolean isBuff = effect.getCategory() != MobEffectCategory.HARMFUL;
            MutableComponent fullName = effect.getDisplayName().copy();
            int amp = instance.getAmplifier();
            if (amp >= 1 && amp <= 9) {
                fullName.append(" ").append(toRoman(amp + 1));
            } else if (amp > 9) {
                fullName.append(" " + (amp + 1));
            }
            String durationStr;
            float fraction;
            if (instance.isInfiniteDuration()) {
                durationStr = "Permanent (\u221e)";
                fraction = 1.0f;
            } else {
                double seconds = Math.max(0.0, (double) instance.getDuration() / 20.0);
                durationStr = formatDurationSeconds(seconds);
                fraction = (float) Math.clamp(seconds / 60.0, 0.08, 1.0);
            }
            Identifier spriteId = resolveMobEffectSprite(instance);
            list.add(new BuffIconEntry(fullName, isBuff, durationStr, isBuff ? "Status Buff" : "Status Debuff", spriteId, fraction));
        }
        return list;
    }

    public void drawBuffIconBox(GuiGraphicsExtractor graphics, IconHitBox box, boolean hovered) {
        int s = BUFF_ICON_SIZE;
        float iconScale = (float) box.size() / (float) s;
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate((float) box.x(), (float) box.y());
        pose.scale(iconScale, iconScale);

        BuffIconEntry entry = box.entry();
        int bg = hovered ? -434429134 : -871361249;
        int border = entry.buff() ? (hovered ? -8650838 : -13710223) : (hovered ? -34182 : -1618884);
        int barColor = entry.buff() ? -13710223 : -1618884;
        graphics.fill(0, 0, s, s, bg);
        graphics.outline(0, 0, s, s, border);
        if (entry.effectSprite() != null) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, entry.effectSprite(), 2, 2, s - 4, s - 4);
        }
        int innerWidth = s - 2;
        int filled = Math.max(1, Math.round((float) innerWidth * entry.progressFraction()));
        graphics.fill(1, s - 2, 1 + filled, s - 1, barColor);

        pose.popMatrix();
    }

    public static List<Component> buildTooltipLines(BuffIconEntry entry) {
        List<Component> lines = new ArrayList<>(3);
        MutableComponent badge = entry.buff() ? Component.literal("[BUFF] ").withStyle(ChatFormatting.GREEN) : Component.literal("[DEBUFF] ").withStyle(ChatFormatting.RED);
        lines.add(Component.empty().append(badge).append(entry.displayName().copy().withStyle(ChatFormatting.WHITE)));
        lines.add(Component.literal("Duration: ").withStyle(ChatFormatting.GRAY).append(Component.literal(entry.durationText()).withStyle(ChatFormatting.YELLOW)));
        lines.add(Component.literal("Type: " + entry.sourceLabel()).withStyle(ChatFormatting.DARK_GRAY));
        return lines;
    }

    private void drawCustomTooltipBox(GuiGraphicsExtractor graphics, Font font, List<Component> lines, int mouseX, int mouseY, int screenWidth, int screenHeight) {
        int maxWidth = 0;
        for (Component line : lines) {
            maxWidth = Math.max(maxWidth, font.width(line));
        }
        int padding = 5;
        int lineHeight = 10;
        int boxWidth = maxWidth + padding * 2;
        int boxHeight = lines.size() * lineHeight + padding * 2 - 2;
        int tx = mouseX + 10;
        int ty = mouseY - boxHeight - 6;
        if (tx + boxWidth > screenWidth - SCREEN_PADDING) {
            tx = Math.max(SCREEN_PADDING, mouseX - boxWidth - 8);
        }
        if (ty < SCREEN_PADDING) {
            ty = Math.min(screenHeight - boxHeight - SCREEN_PADDING, mouseY + 12);
        }
        graphics.fill(tx, ty, tx + boxWidth, ty + boxHeight, -267384808);
        graphics.outline(tx, ty, boxWidth, boxHeight, -9675545);
        for (int i = 0; i < lines.size(); ++i) {
            graphics.text(font, lines.get(i), tx + padding, ty + padding + i * lineHeight, -1, true);
        }
    }

    private static Identifier resolveMobEffectSprite(MobEffectInstance instance) {
        String registeredName = instance.getEffect().getRegisteredName();
        if (registeredName == null || registeredName.isEmpty()) {
            return null;
        }
        Identifier id = Identifier.tryParse(registeredName);
        return id != null ? id.withPrefix("mob_effect/") : null;
    }

    private static String formatDurationSeconds(double totalSeconds) {
        int wholeSeconds = (int) Math.ceil(totalSeconds);
        int minutes = wholeSeconds / 60;
        int secs = wholeSeconds % 60;
        if (totalSeconds < 60.0) {
            return String.format(Locale.ROOT, "%02d:%02d (%.1fs)", minutes, secs, totalSeconds);
        }
        return String.format(Locale.ROOT, "%02d:%02d (%ds)", minutes, secs, wholeSeconds);
    }

    private static String toRoman(int number) {
        return switch (number) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            case 6 -> "VI";
            case 7 -> "VII";
            case 8 -> "VIII";
            case 9 -> "IX";
            case 10 -> "X";
            default -> Integer.toString(number);
        };
    }

    private static String trimToWidth(Font font, String text, int maxWidth) {
        if (maxWidth <= 12 || font.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "...";
        int targetWidth = maxWidth - font.width(ellipsis);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); ++i) {
            char c = text.charAt(i);
            if (font.width(sb.toString() + c) > targetWidth) {
                break;
            }
            sb.append(c);
        }
        return sb + ellipsis;
    }

    public record IconHitBox(int x, int y, int size, BuffIconEntry entry) {
        public boolean contains(int mx, int my) {
            return mx >= this.x && mx < this.x + this.size && my >= this.y && my < this.y + this.size;
        }
    }

    private record OrderedLayerTask(int zIndex, int tieBreaker, Runnable drawAction) {
    }

    public record BuffIconEntry(Component displayName, boolean buff, String durationText, String sourceLabel, Identifier effectSprite, float progressFraction) {
    }

    public record HudBounds(int x, int y, int width, int height) {
        public boolean contains(double mx, double my) {
            return mx >= (double) this.x && mx < (double) (this.x + this.width) && my >= (double) this.y && my < (double) (this.y + this.height);
        }
    }
}
