package me.fauzanium.mixer.compactchat;

import me.fauzanium.mixer.config.ModConfig;
import me.fauzanium.mixer.core.Feature;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Replaces the previous matching chat message in-place when a new one arrives.
 */
public final class CompactChatFeature implements Feature {
    public static final String ID = "compact_chat";
    private static final String UPGRADE_KEY = "you successfully";
    private static final String CLEARLAG_KEY = "[janitor clearlag]";
    private static final CompactChatFeature INSTANCE = new CompactChatFeature();

    private CompactChatConfig config;
    private final Map<String, String> lastMessageByRule = new HashMap<>();

    private CompactChatFeature() {
    }

    public static CompactChatFeature getInstance() {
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
        config = ModConfig.getSection(ID, CompactChatConfig.class, CompactChatConfig::new);
        config.sanitize();
        ModConfig.setSection(ID, config);
    }

    @Override
    public void buildConfig(ConfigBuilder builder) {
        ConfigCategory category = builder.getOrCreateCategory(Component.translatable("mixer.config.category.compact_chat"));
        ConfigEntryBuilder entryBuilder = builder.entryBuilder();

        category.addEntry(entryBuilder.startTextDescription(
                        Component.translatable("mixer.config.compact_chat.description"))
                .build());

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.compact_chat.enabled"),
                        config.enabled)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.enabled = val;
                    saveConfig();
                })
                .build());

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.compact_chat.upgrade_hammer"),
                        config.compactUpgradeHammer)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.compactUpgradeHammer = val;
                    saveConfig();
                })
                .build());

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.compact_chat.clearlag"),
                        config.compactClearLag)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.compactClearLag = val;
                    saveConfig();
                })
                .build());

        category.addEntry(entryBuilder.startStrField(
                        Component.translatable("mixer.config.compact_chat.keywords"),
                        String.join(", ", config.keywords))
                .setDefaultValue("")
                .setSaveConsumer(val -> {
                    List<String> parsed = new ArrayList<>();
                    for (String part : val.split(",")) {
                        String trimmed = part.trim();
                        if (!trimmed.isEmpty()) {
                            parsed.add(trimmed);
                        }
                    }
                    config.keywords = parsed;
                    saveConfig();
                })
                .build());
    }

    private void saveConfig() {
        config.sanitize();
        ModConfig.setSection(ID, config);
    }

    /**
     * Checks if {@code content} matches a compact rule; if so, removes the previous message
     * for that rule from {@code allMessages} and returns {@code true} so trimmed lines refresh.
     */
    public boolean onAddMessage(Component content, List<GuiMessage> allMessages) {
        Minecraft client = Minecraft.getInstance();
        if (!isEnabled() || client.player == null || client.getConnection() == null || content == null) {
            return false;
        }

        String stripped = ChatFormatting.stripFormatting(content.getString());
        if (stripped == null || stripped.isBlank()) {
            return false;
        }
        String lower = stripped.toLowerCase(Locale.ROOT);

        String ruleKey = findMatchingRule(lower);
        if (ruleKey == null) {
            return false;
        }

        String previousText = lastMessageByRule.put(ruleKey, stripped);
        if (previousText == null) {
            return false;
        }

        for (int i = 0; i < allMessages.size(); i++) {
            String existing = ChatFormatting.stripFormatting(allMessages.get(i).content().getString());
            if (previousText.equals(existing)) {
                allMessages.remove(i);
                return true;
            }
        }
        return false;
    }

    private String findMatchingRule(String lowerMessage) {
        if (config.compactUpgradeHammer && lowerMessage.matches("^you successfully (upgraded|failed)\\b.*")) {
            return UPGRADE_KEY;
        }
        if (config.compactClearLag && lowerMessage.startsWith(CLEARLAG_KEY)) {
            return CLEARLAG_KEY;
        }
        for (String keyword : config.keywords) {
            if (keyword != null && !keyword.isBlank()) {
                String lowerKw = keyword.toLowerCase(Locale.ROOT);
                if (lowerMessage.contains(lowerKw)) {
                    return "kw:" + lowerKw;
                }
            }
        }
        return null;
    }
}
