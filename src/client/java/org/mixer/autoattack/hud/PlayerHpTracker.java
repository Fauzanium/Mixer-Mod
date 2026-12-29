package org.mixer.autoattack.hud;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.mixer.autoattack.skill.WeaponSkillManager;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

/**
 * Tracks custom server HP reported via action bar overlays and provides animated HP bar snapshots.
 */
public final class PlayerHpTracker {
    private static final Pattern HP_TOKEN_PATTERN = Pattern.compile("(?i)(?:[\u2764\u2665\u2661]\\s*)?(?:hp\\s*:?\\s*)?([0-9]+(?:[.,][0-9]+)*)\\s*/\\s*([0-9]+(?:[.,][0-9]+)*)\\s*(?:[\u2764\u2665\u2661]|\\bhp\\b)");
    private static final Pattern LEFTOVER_SEPARATOR_PATTERN = Pattern.compile("^[\\s|\u2022\\-\u2013\u2014:/]+|[\\s|\u2022\\-\u2013\u2014:/]+$");
    private static final long SERVER_HP_TIMEOUT_MS = 20000L;

    private double serverCurrentHp = 0.0;
    private double serverMaxHp = 0.0;
    private long lastServerHpMs = 0L;
    private ClientLevel trackedLevel = null;
    private float animatedTrailRatio = 1.0f;
    private long lastAnimFrameMs = 0L;
    private double previousObservedHp = -1.0;
    private long damageFlashUntilMs = 0L;

    public FilterOutcome inspectOverlayMessage(Component message, boolean customHpBarEnabled) {
        if (message == null) {
            return new FilterOutcome(false, false, null);
        }
        String plain = WeaponSkillManager.cleanText(message.getString());
        if (plain.isEmpty() || plain.contains("[Auto-Attack]") || plain.contains("[Auto Attack]")) {
            return new FilterOutcome(false, false, null);
        }
        Matcher matcher = HP_TOKEN_PATTERN.matcher(plain);
        if (!matcher.find()) {
            return new FilterOutcome(false, false, null);
        }
        double parsedCur = parseFlexibleNumber(matcher.group(1));
        double parsedMax = parseFlexibleNumber(matcher.group(2));
        if (parsedMax <= 0.0 || Double.isNaN(parsedCur) || Double.isNaN(parsedMax)) {
            return new FilterOutcome(false, false, null);
        }
        this.updateServerHp(parsedCur, parsedMax);
        if (!customHpBarEnabled) {
            return new FilterOutcome(true, false, null);
        }
        String remaining = LEFTOVER_SEPARATOR_PATTERN.matcher(matcher.replaceFirst("").trim()).replaceAll("").trim();
        if (remaining.isEmpty()) {
            return new FilterOutcome(true, true, null);
        }
        return new FilterOutcome(true, false, Component.literal(remaining));
    }

    private void updateServerHp(double current, double max) {
        long now = System.currentTimeMillis();
        if (this.previousObservedHp > 0.0 && current < this.previousObservedHp - 0.01) {
            this.damageFlashUntilMs = now + 180L;
        }
        this.previousObservedHp = current;
        this.serverCurrentHp = Math.max(0.0, current);
        this.serverMaxHp = Math.max(1.0, max);
        this.lastServerHpMs = now;
    }

    public boolean hasActiveServerHp() {
        return this.lastServerHpMs > 0L && System.currentTimeMillis() - this.lastServerHpMs <= SERVER_HP_TIMEOUT_MS && this.serverMaxHp > 0.0;
    }

    public HpSnapshot getSnapshot(LocalPlayer player, ClientLevel level) {
        long now = System.currentTimeMillis();
        if (level != this.trackedLevel) {
            this.trackedLevel = level;
            this.lastServerHpMs = 0L;
            this.previousObservedHp = -1.0;
            this.animatedTrailRatio = 1.0f;
        }
        boolean hasRecentServerHp = this.lastServerHpMs > 0L && now - this.lastServerHpMs <= SERVER_HP_TIMEOUT_MS && this.serverMaxHp > 0.0;
        double curHp;
        double maxHp;
        if (hasRecentServerHp) {
            maxHp = this.serverMaxHp;
            curHp = player != null && !player.isAlive() ? 0.0 : this.serverCurrentHp;
        } else if (player != null) {
            maxHp = Math.max(1.0, player.getMaxHealth());
            curHp = Math.max(0.0, player.getHealth() + player.getAbsorptionAmount());
            if (this.previousObservedHp > 0.0 && curHp < this.previousObservedHp - 0.05) {
                this.damageFlashUntilMs = now + 180L;
            }
            this.previousObservedHp = curHp;
        } else {
            curHp = 170.0;
            maxHp = 170.0;
        }
        float fillRatio = (float) Math.clamp(curHp / maxHp, 0.0, 1.0);
        float overhealRatio = curHp > maxHp ? (float) Math.clamp((curHp - maxHp) / maxHp, 0.0, 1.0) : 0.0f;
        float dt = this.lastAnimFrameMs == 0L ? 0.016f : Math.min(0.1f, (float) (now - this.lastAnimFrameMs) / 1000.0f);
        this.lastAnimFrameMs = now;
        this.animatedTrailRatio = fillRatio >= this.animatedTrailRatio ? fillRatio : Math.max(fillRatio, this.animatedTrailRatio - dt * 0.85f);
        String label = formatHpValue(curHp) + "/" + formatHpValue(maxHp);
        return new HpSnapshot(curHp, maxHp, fillRatio, this.animatedTrailRatio, overhealRatio, now < this.damageFlashUntilMs, label);
    }

    private static String formatHpValue(double val) {
        long rounded = Math.round(val);
        if (Math.abs(val - (double) rounded) < 0.05) {
            return Long.toString(rounded);
        }
        return String.format(Locale.ROOT, "%.1f", val);
    }

    private static double parseFlexibleNumber(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Double.NaN;
        }
        String s = raw.trim();
        s = s.matches("^[0-9]{1,3}([.,][0-9]{3})+$") ? s.replace(".", "").replace(",", "") : s.replace(",", ".");
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    public record FilterOutcome(boolean matchedHp, boolean suppressCompletely, Component cleanedComponent) {
    }

    public record HpSnapshot(double currentHp, double maxHp, float fillRatio, float trailRatio, float overhealRatio, boolean damageFlashing, String formattedLabel) {
    }
}
