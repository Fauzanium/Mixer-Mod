package me.fauzanium.mixer.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Holds all registered Mixer features and manages their startup registration.
 */
public final class FeatureRegistry {
    private static final FeatureRegistry INSTANCE = new FeatureRegistry();

    private final List<Feature> features = new ArrayList<>();
    private boolean registered;

    private FeatureRegistry() {
    }

    public static FeatureRegistry getInstance() {
        return INSTANCE;
    }

    /**
     * Adds a feature to the registry before {@link #registerAll()} runs.
     */
    public void add(Feature feature) {
        if (registered) {
            throw new IllegalStateException("Cannot add features after registerAll() has run");
        }
        features.add(feature);
    }

    /**
     * Registers all added features once at client startup.
     */
    public void registerAll() {
        if (registered) {
            return;
        }
        registered = true;
        for (Feature feature : features) {
            feature.register();
        }
    }

    /**
     * Returns an unmodifiable view of all registered features.
     */
    public List<Feature> getFeatures() {
        return Collections.unmodifiableList(features);
    }
}
