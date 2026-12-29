package me.fauzanium.mixer.vaultoverview;

/**
 * Settings for Vault Overview, stored under {@code "vault_overview"} in {@code config/mixer.json}.
 */
public final class VaultOverviewConfig {
    public boolean enabled = true;
    public int initialPageCount = 9;
    public int showMoreStep = 9;
    public int maxPageCount = 50;
    public int commandDelayMillis = 500;
    public int timeoutMillis = 3000;

    public VaultOverviewConfig() {
    }

    /**
     * Clamps all settings to their valid ranges.
     */
    public void sanitize() {
        maxPageCount = Math.clamp(maxPageCount, 1, 50);
        initialPageCount = Math.clamp(initialPageCount, 1, maxPageCount);
        showMoreStep = Math.clamp(showMoreStep, 1, 18);
        commandDelayMillis = Math.clamp(commandDelayMillis, 250, 5000);
        timeoutMillis = Math.clamp(timeoutMillis, 1000, 10000);
    }
}
