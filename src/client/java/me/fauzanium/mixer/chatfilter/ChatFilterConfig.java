package me.fauzanium.mixer.chatfilter;

import java.util.ArrayList;
import java.util.List;

/**
 * Settings for the Chat Filter feature, stored under {@code "chat_filter"} in {@code config/mixer.json}.
 */
public final class ChatFilterConfig {
    public static final int MIN_DURATION_MS = 1000;
    public static final int MAX_DURATION_MS = 10000;
    public static final int MIN_VISIBLE_TOASTS = 1;
    public static final int MAX_VISIBLE_TOASTS = 5;

    public boolean enabled = true;
    public FilterMode filterMode = FilterMode.TOAST;
    public ToastTransition toastTransition = ToastTransition.SLIDE;
    public ToastPosition toastPosition = ToastPosition.BOTTOM_RIGHT;
    public int toastDurationMs = 3000;
    public int maxVisibleToasts = 3;
    public List<String> filterKeywords = new ArrayList<>(List.of("RARE XTALL"));

    public ChatFilterConfig() {
    }

    /**
     * Clamps out-of-range values and strips blank keywords.
     */
    public void sanitize() {
        if (filterMode == null) {
            filterMode = FilterMode.TOAST;
        }
        if (toastTransition == null) {
            toastTransition = ToastTransition.SLIDE;
        }
        if (toastPosition == null) {
            toastPosition = ToastPosition.BOTTOM_RIGHT;
        }
        toastDurationMs = Math.clamp(toastDurationMs, MIN_DURATION_MS, MAX_DURATION_MS);
        maxVisibleToasts = Math.clamp(maxVisibleToasts, MIN_VISIBLE_TOASTS, MAX_VISIBLE_TOASTS);

        List<String> cleaned = new ArrayList<>();
        if (filterKeywords != null) {
            for (String keyword : filterKeywords) {
                if (keyword != null && !keyword.isBlank()) {
                    cleaned.add(keyword.trim());
                }
            }
        }
        filterKeywords = cleaned;
    }
}
