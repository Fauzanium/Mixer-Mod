package me.fauzanium.mixer.vaultoverview;

/**
 * Mutable UI/session state for the Vault Overview.
 */
public final class OverviewState {
    public int visiblePageCount = 9;
    public Integer livePage;
    public int liveContainerId = -1;
    public PendingRequest pending;
    public double scrollOffset;
    public long lastCommandSentAtMillis;
    public boolean overviewOpen;

    public void reset() {
        livePage = null;
        liveContainerId = -1;
        pending = null;
        scrollOffset = 0;
        overviewOpen = false;
    }
}
