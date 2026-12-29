package me.fauzanium.mixer.config;

import me.fauzanium.mixer.core.Feature;
import me.fauzanium.mixer.core.FeatureRegistry;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Builds the shared Cloth Config screen for all registered Mixer features.
 */
public final class MixerConfigScreen {
    private MixerConfigScreen() {
    }

    /**
     * Creates a new Mixer config screen with the given parent screen.
     */
    public static Screen create(Screen parent) {
        ConfigBuilder builder = ConfigBuilder.create()
                .setParentScreen(parent)
                .setTitle(Component.translatable("mixer.config.title"))
                .setSavingRunnable(ModConfig::save);

        List<Feature> features = FeatureRegistry.getInstance().getFeatures();
        if (features.isEmpty()) {
            ConfigCategory general = builder.getOrCreateCategory(Component.translatable("mixer.config.category.general"));
            general.addEntry(builder.entryBuilder()
                    .startTextDescription(Component.translatable("mixer.config.no_features"))
                    .build());
        } else {
            for (Feature feature : features) {
                feature.buildConfig(builder);
            }
        }

        return builder.build();
    }
}
