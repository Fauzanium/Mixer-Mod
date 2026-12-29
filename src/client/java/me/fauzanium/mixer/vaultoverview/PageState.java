package me.fauzanium.mixer.vaultoverview;

/**
 * Lifecycle state of a single vault page in the overview.
 */
public enum PageState {
    NOT_LOADED,
    LOADING,
    LIVE,
    CACHED,
    LOCKED,
    FAILED
}
