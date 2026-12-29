package me.fauzanium.mixer.core;

import me.shedaniel.clothconfig2.api.ConfigBuilder;

/**
 * Contract for an independent client-side Mixer feature module.
 */
public interface Feature {
    /**
     * Unique short identifier for this feature (used as config section key).
     */
    String id();

    /**
     * Whether this feature is currently enabled.
     */
    boolean isEnabled();

    /**
     * Registers hooks and listeners for this feature once at client startup.
     */
    void register();

    /**
     * Adds this feature's category and settings to the shared Cloth Config screen.
     */
    void buildConfig(ConfigBuilder builder);
}
