package me.fauzanium.mixer.compactchat;

import java.util.ArrayList;
import java.util.List;

/**
 * Settings for Compact Chat, stored under {@code "compact_chat"} in {@code config/mixer.json}.
 */
public final class CompactChatConfig {
    public boolean enabled = true;
    public boolean compactUpgradeHammer = true;
    public boolean compactClearLag = true;
    public List<String> keywords = new ArrayList<>();

    public CompactChatConfig() {
    }

    /**
     * Strips blank or null keywords.
     */
    public void sanitize() {
        List<String> cleaned = new ArrayList<>();
        if (keywords != null) {
            for (String keyword : keywords) {
                if (keyword != null && !keyword.isBlank()) {
                    cleaned.add(keyword.trim());
                }
            }
        }
        keywords = cleaned;
    }
}
