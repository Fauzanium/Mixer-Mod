package me.fauzanium.mixer.itemhighlight;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Settings for the Item Highlighter feature, stored under {@code "item_highlighter"} in {@code config/mixer.json}.
 */
public final class ItemHighlightConfig {
    public static final double MIN_RANGE = 8.0;
    public static final double MAX_RANGE = 128.0;
    public static final int MIN_SCALE_PERCENT = 50;
    public static final int MAX_SCALE_PERCENT = 200;
    public static final int DEFAULT_HIGHLIGHT_COLOR = 0xFFAA00;
    public static final String DEFAULT_TARGET_ENTRY = "Summoning Eye + minecraft:ender_eye";

    public boolean enabled = true;
    public List<String> targetItems = new ArrayList<>(List.of(DEFAULT_TARGET_ENTRY));
    public ItemHighlightMatchMode matchMode = ItemHighlightMatchMode.CONTAINS;
    public double maxRange = 64.0;
    public boolean detectArmorStandAndHolograms = true;
    public boolean checkItemLore = false;

    public int highlightColor = DEFAULT_HIGHLIGHT_COLOR;
    public boolean iconOnly = false;
    public boolean showDistance = true;
    public boolean showItemIcon = true;
    public boolean showOffscreenIndicator = true;
    public int labelScalePercent = 100;

    public boolean toastNotification = true;
    public ItemHighlightToastPosition toastPosition = ItemHighlightToastPosition.TOP_RIGHT;
    public boolean chatNotification = true;
    public boolean alertSound = true;

    public ItemHighlightConfig() {
    }

    /**
     * Clamps out-of-range values, strips blank rules, and deduplicates entries case-insensitively.
     */
    public void sanitize() {
        if (matchMode == null) {
            matchMode = ItemHighlightMatchMode.CONTAINS;
        }
        if (toastPosition == null) {
            toastPosition = ItemHighlightToastPosition.TOP_RIGHT;
        }
        if (Double.isNaN(maxRange) || Double.isInfinite(maxRange)) {
            maxRange = 64.0;
        }
        maxRange = Math.clamp(maxRange, MIN_RANGE, MAX_RANGE);
        labelScalePercent = Math.clamp(labelScalePercent, MIN_SCALE_PERCENT, MAX_SCALE_PERCENT);
        highlightColor = highlightColor & 0xFFFFFF;

        List<String> cleaned = new ArrayList<>();
        Set<String> seenLower = new LinkedHashSet<>();
        if (targetItems != null) {
            for (String raw : targetItems) {
                if (raw == null) {
                    continue;
                }
                String trimmed = raw.trim();
                if (!trimmed.isEmpty()) {
                    String lower = trimmed.toLowerCase(Locale.ROOT);
                    if (seenLower.add(lower)) {
                        cleaned.add(trimmed);
                    }
                }
            }
        }
        targetItems = cleaned;
    }
}
