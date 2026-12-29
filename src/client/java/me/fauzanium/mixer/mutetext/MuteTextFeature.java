package me.fauzanium.mixer.mutetext;

import me.fauzanium.mixer.Mixer;
import me.fauzanium.mixer.config.ModConfig;
import me.fauzanium.mixer.core.Feature;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Mutes custom Indonesian and vanilla English death messages while logging them.
 */
public final class MuteTextFeature implements Feature {
    public static final String ID = "mute_text";
    private static final Pattern CUSTOM_DEATH_PATTERN = Pattern.compile(
            "^([A-Za-z0-9_]{3,16})\\s+(?:dibunuh|terbunuh|ditelan|tertelan|dibakar|terbakar|disantap|dihancurkan|tewas|mati|terjatuh)(?:\\s+oleh)?\\b.*$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern VANILLA_DEATH_PATTERN = Pattern.compile(
            "^([A-Za-z0-9_]{3,16})\\s+(?:was slain by|was shot by|was killed by|was blown up by|was burnt to a crisp whilst fighting|was squished too much|was pricked to death|was impaled|fell from|fell off|fell out of|hit the ground too hard|drowned|burned to death|went up in flames|walked into fire|tried to swim in lava|blew up|suffocated in a wall|starved to death|withered away|froze to death|died).*$",
            Pattern.CASE_INSENSITIVE
    );
    private static final MuteTextFeature INSTANCE = new MuteTextFeature();

    private MuteTextConfig config;

    private MuteTextFeature() {
    }

    public static MuteTextFeature getInstance() {
        return INSTANCE;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean isEnabled() {
        return config != null && config.enabled;
    }

    @Override
    public void register() {
        config = ModConfig.getSection(ID, MuteTextConfig.class, MuteTextConfig::new);
        config.sanitize();
        ModConfig.setSection(ID, config);
    }

    @Override
    public void buildConfig(ConfigBuilder builder) {
        ConfigCategory category = builder.getOrCreateCategory(Component.translatable("mixer.config.category.mute_text"));
        ConfigEntryBuilder entryBuilder = builder.entryBuilder();

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.mute_text.enabled"),
                        config.enabled)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.enabled = val;
                    saveConfig();
                })
                .build());

        category.addEntry(entryBuilder.startEnumSelector(
                        Component.translatable("mixer.config.mute_text.death_mode"),
                        DeathMuteMode.class,
                        config.deathMuteMode)
                .setDefaultValue(DeathMuteMode.OFF)
                .setEnumNameProvider(m -> Component.translatable("mixer.config.mute_text.death_mode." + m.name().toLowerCase(Locale.ROOT)))
                .setSaveConsumer(val -> {
                    config.deathMuteMode = val;
                    saveConfig();
                })
                .build());
    }

    private void saveConfig() {
        config.sanitize();
        ModConfig.setSection(ID, config);
    }

    /**
     * Evaluates an incoming system chat message on the client thread.
     *
     * @return {@code true} if the death message should be hidden from chat
     */
    public boolean handleSystemChat(Component content) {
        Minecraft client = Minecraft.getInstance();
        if (!isEnabled() || config.deathMuteMode == DeathMuteMode.OFF
                || client.player == null || client.getConnection() == null || content == null) {
            return false;
        }

        String stripped = ChatFormatting.stripFormatting(content.getString());
        if (stripped == null) {
            return false;
        }
        String trimmed = stripped.trim();
        if (trimmed.startsWith("[")) {
            return false;
        }

        String player = extractDeadPlayer(trimmed);
        if (player == null || client.getConnection().getPlayerInfo(player) == null) {
            return false;
        }

        boolean shouldHide = switch (config.deathMuteMode) {
            case OFF -> false;
            case HIDE_OTHERS -> !player.equals(client.getUser().getName());
            case HIDE_ALL -> true;
        };

        if (shouldHide) {
            Mixer.LOGGER.debug("Suppressed: {}", stripped.replaceAll("\\p{Cntrl}", " "));
        }
        return shouldHide;
    }

    private String extractDeadPlayer(String trimmed) {
        var m1 = CUSTOM_DEATH_PATTERN.matcher(trimmed);
        if (m1.matches()) {
            return m1.group(1);
        }
        var m2 = VANILLA_DEATH_PATTERN.matcher(trimmed);
        if (m2.matches()) {
            return m2.group(1);
        }
        return null;
    }
}
