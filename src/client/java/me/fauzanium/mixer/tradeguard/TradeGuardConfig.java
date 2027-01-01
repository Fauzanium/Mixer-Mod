package me.fauzanium.mixer.tradeguard;

/**
 * Settings for Trade Guard, stored under {@code "trade_guard"} in {@code config/mixer.json}.
 */
public final class TradeGuardConfig {
    public boolean enabled = true;
    public boolean showWarningMessage = true;
    public boolean playAlertSound = true;

    public TradeGuardConfig() {
    }

    public void sanitize() {
    }
}
