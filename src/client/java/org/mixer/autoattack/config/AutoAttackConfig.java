package org.mixer.autoattack.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import me.fauzanium.mixer.Mixer;
import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

/**
 * Settings for Auto-Attack, stored under {@code "auto_attack"} in {@code config/mixer.json}.
 */
public final class AutoAttackConfig {
    public static final double MIN_DETECTION_RANGE = 1.0;
    public static final double MAX_DETECTION_RANGE = 65.0;
    public static final int MIN_HUD_SCALE_PERCENT = 50;
    public static final int MAX_HUD_SCALE_PERCENT = 200;

    private static final Gson LEGACY_GSON = new GsonBuilder().create();
    private static final Path LEGACY_CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("autoattack.json");

    public boolean enabled = true;
    public boolean useWeaponCooldown = true;
    public int intervalTicks = 4;
    public double maxRange = 17.0;
    public TargetMode targetMode = TargetMode.ALL_MOBS;
    public boolean pauseWhileUsingItem = true;
    public boolean showHudIndicator = false;

    public SkillNotifyMode skillNotifyMode = SkillNotifyMode.HUD_AND_SOUND;
    public boolean showBuffIconsAboveFood = true;
    public boolean customHpBarEnabled = true;

    public boolean autoFeedEnabled = false;
    public int autoFeedIntervalSeconds = 60;
    public int postJoinCommandDelaySeconds = 5;

    public boolean customSkillHudPos = false;
    public double skillHudRelX = 1.0;
    public double skillHudRelY = 0.5;

    public boolean customBuffHudPos = false;
    public double buffHudRelX = 0.65;
    public double buffHudRelY = 0.85;

    public boolean customHpHudPos = false;
    public double hpHudRelX = 0.35;
    public double hpHudRelY = 0.88;

    public int hpBarZIndex = 1;
    public int buffHudZIndex = 2;
    public int skillHudZIndex = 3;

    public int hpBarScalePercent = 100;
    public int buffHudScalePercent = 100;
    public int skillHudScalePercent = 100;

    public AutoAttackConfig() {
    }

    public void sanitize() {
        if (intervalTicks < 0) {
            intervalTicks = 0;
        } else if (intervalTicks > 40) {
            intervalTicks = 40;
        }
        if (Double.isNaN(maxRange) || maxRange < MIN_DETECTION_RANGE) {
            maxRange = MIN_DETECTION_RANGE;
        } else if (maxRange > MAX_DETECTION_RANGE) {
            maxRange = MAX_DETECTION_RANGE;
        }
        maxRange = Math.round(maxRange * 2.0) / 2.0;

        if (targetMode == null) {
            targetMode = TargetMode.ALL_MOBS;
        }
        if (skillNotifyMode == null) {
            skillNotifyMode = SkillNotifyMode.HUD_AND_SOUND;
        }
        if (autoFeedIntervalSeconds < 5) {
            autoFeedIntervalSeconds = 5;
        } else if (autoFeedIntervalSeconds > 3600) {
            autoFeedIntervalSeconds = 3600;
        }
        postJoinCommandDelaySeconds = Math.clamp(postJoinCommandDelaySeconds, 0, 30);

        skillHudRelX = clamp01(skillHudRelX, 1.0);
        skillHudRelY = clamp01(skillHudRelY, 0.5);
        buffHudRelX = clamp01(buffHudRelX, 0.65);
        buffHudRelY = clamp01(buffHudRelY, 0.85);
        hpHudRelX = clamp01(hpHudRelX, 0.35);
        hpHudRelY = clamp01(hpHudRelY, 0.88);

        hpBarZIndex = Math.clamp(hpBarZIndex, -50, 50);
        buffHudZIndex = Math.clamp(buffHudZIndex, -50, 50);
        skillHudZIndex = Math.clamp(skillHudZIndex, -50, 50);

        hpBarScalePercent = Math.clamp(hpBarScalePercent, MIN_HUD_SCALE_PERCENT, MAX_HUD_SCALE_PERCENT);
        buffHudScalePercent = Math.clamp(buffHudScalePercent, MIN_HUD_SCALE_PERCENT, MAX_HUD_SCALE_PERCENT);
        skillHudScalePercent = Math.clamp(skillHudScalePercent, MIN_HUD_SCALE_PERCENT, MAX_HUD_SCALE_PERCENT);
    }

    private static double clamp01(double value, double fallback) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return fallback;
        }
        return Math.clamp(value, 0.0, 1.0);
    }

    public void resetHudPositions() {
        customSkillHudPos = false;
        skillHudRelX = 1.0;
        skillHudRelY = 0.5;
        customBuffHudPos = false;
        buffHudRelX = 0.65;
        buffHudRelY = 0.85;
        customHpHudPos = false;
        hpHudRelX = 0.35;
        hpHudRelY = 0.88;
        hpBarZIndex = 1;
        buffHudZIndex = 2;
        skillHudZIndex = 3;
        hpBarScalePercent = 100;
        buffHudScalePercent = 100;
        skillHudScalePercent = 100;
    }

    /**
     * Attempts one-time migration from legacy {@code config/autoattack.json} if present.
     */
    public static AutoAttackConfig tryLoadLegacyConfig() {
        if (!Files.exists(LEGACY_CONFIG_PATH)) {
            return null;
        }
        try (BufferedReader reader = Files.newBufferedReader(LEGACY_CONFIG_PATH, StandardCharsets.UTF_8)) {
            AutoAttackConfig loaded = LEGACY_GSON.fromJson(reader, AutoAttackConfig.class);
            if (loaded != null) {
                loaded.sanitize();
                Mixer.LOGGER.info("Migrated legacy autoattack.json settings into mixer.json");
                return loaded;
            }
        } catch (Exception e) {
            Mixer.LOGGER.warn("Failed to migrate legacy {}; using defaults", LEGACY_CONFIG_PATH, e);
        }
        return null;
    }

    public enum TargetMode {
        ALL_MOBS,
        HOSTILE_ONLY,
        ALL_LIVING
    }

    public enum SkillNotifyMode {
        HUD_AND_SOUND,
        HUD_ONLY,
        OFF;

        public boolean showHud() {
            return this != OFF;
        }

        public boolean playSound() {
            return this == HUD_AND_SOUND;
        }
    }
}
