package me.fauzanium.mixer.chatfilter;

import me.fauzanium.mixer.Mixer;
import me.fauzanium.mixer.config.ModConfig;
import me.fauzanium.mixer.core.Feature;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import me.shedaniel.clothconfig2.impl.builders.SubCategoryBuilder;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Filters {@code [Dungeon]} drop broadcasts from chat and queues toast notifications.
 */
public final class ChatFilterFeature implements Feature {
    public static final String ID = "chat_filter";
    private static final String DUNGEON_PREFIX = "[Dungeon]";
    private static final List<String> CORE_XTALL_KEYWORDS = List.of("RARE XTALL", "PITY XTALL");
    private static final Pattern DROP_PATTERN = Pattern.compile(
            "^\\[Dungeon\\] (?<title>.+?!) (?<player>\\S+) mendapatkan (?<qty>\\d+)x (?<item>.+) \\((?<chance>[^)]+)\\) dari (?<boss>.+?)!(?:\\s*\\[[^\\]]*\\])?$"
    );

    private static final ChatFilterFeature INSTANCE = new ChatFilterFeature();

    private ChatFilterConfig config;
    private final ToastQueue toastQueue = new ToastQueue();
    private boolean pendingOpenHistory;

    private ChatFilterFeature() {
    }

    public static ChatFilterFeature getInstance() {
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
        config = ModConfig.getSection(ID, ChatFilterConfig.class, ChatFilterConfig::new);
        config.sanitize();
        ModConfig.setSection(ID, config);
        ToastHistory.load();
        HudElementRegistry.addLast(Mixer.id("chat_filter_toasts"), ToastHudRenderer::render);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!pendingOpenHistory) {
                return;
            }
            pendingOpenHistory = false;
            client.setScreenAndShow(new ToastHistoryScreen(null));
        });
    }

    @Override
    public void buildConfig(ConfigBuilder builder) {
        ConfigCategory category = builder.getOrCreateCategory(Component.translatable("mixer.config.category.chat_filter"));
        ConfigEntryBuilder entryBuilder = builder.entryBuilder();

        category.addEntry(entryBuilder.startTextDescription(
                        Component.translatable("mixer.config.chat_filter.description"))
                .build());

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.chat_filter.enabled"),
                        config.enabled)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.enabled = val;
                    saveConfig();
                })
                .build());

        SubCategoryBuilder filterSub = entryBuilder.startSubCategory(
                        Component.translatable("mixer.config.chat_filter.sub.filtering"))
                .setExpanded(true);

        filterSub.add(entryBuilder.startEnumSelector(
                        Component.translatable("mixer.config.chat_filter.mode"),
                        FilterMode.class,
                        config.filterMode)
                .setDefaultValue(FilterMode.TOAST)
                .setEnumNameProvider(mode -> Component.translatable("mixer.config.chat_filter.mode." + mode.name().toLowerCase(Locale.ROOT)))
                .setSaveConsumer(val -> {
                    config.filterMode = val;
                    saveConfig();
                })
                .build());

        filterSub.add(entryBuilder.startStrField(
                        Component.translatable("mixer.config.chat_filter.keywords"),
                        String.join(", ", config.filterKeywords))
                .setDefaultValue("")
                .setSaveConsumer(val -> {
                    List<String> parsed = new ArrayList<>();
                    for (String part : val.split(",")) {
                        String trimmed = part.trim();
                        if (!trimmed.isEmpty()) {
                            parsed.add(trimmed);
                        }
                    }
                    config.filterKeywords = parsed;
                    saveConfig();
                })
                .build());

        category.addEntry(filterSub.build());

        SubCategoryBuilder toastSub = entryBuilder.startSubCategory(
                        Component.translatable("mixer.config.chat_filter.sub.toast"))
                .setExpanded(true);

        toastSub.add(entryBuilder.startEnumSelector(
                        Component.translatable("mixer.config.chat_filter.transition"),
                        ToastTransition.class,
                        config.toastTransition)
                .setDefaultValue(ToastTransition.SLIDE)
                .setEnumNameProvider(t -> Component.translatable("mixer.config.chat_filter.transition." + t.name().toLowerCase(Locale.ROOT)))
                .setSaveConsumer(val -> {
                    config.toastTransition = val;
                    saveConfig();
                })
                .build());

        toastSub.add(entryBuilder.startEnumSelector(
                        Component.translatable("mixer.config.chat_filter.position"),
                        ToastPosition.class,
                        config.toastPosition)
                .setDefaultValue(ToastPosition.BOTTOM_RIGHT)
                .setEnumNameProvider(p -> Component.translatable("mixer.config.chat_filter.position." + p.name().toLowerCase(Locale.ROOT)))
                .setSaveConsumer(val -> {
                    config.toastPosition = val;
                    saveConfig();
                })
                .build());

        toastSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.chat_filter.duration"),
                        config.toastDurationMs,
                        ChatFilterConfig.MIN_DURATION_MS,
                        ChatFilterConfig.MAX_DURATION_MS)
                .setDefaultValue(3000)
                .setSaveConsumer(val -> {
                    config.toastDurationMs = val;
                    saveConfig();
                })
                .build());

        toastSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.chat_filter.max_visible"),
                        config.maxVisibleToasts,
                        ChatFilterConfig.MIN_VISIBLE_TOASTS,
                        ChatFilterConfig.MAX_VISIBLE_TOASTS)
                .setDefaultValue(3)
                .setSaveConsumer(val -> {
                    config.maxVisibleToasts = val;
                    saveConfig();
                })
                .build());

        toastSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.chat_filter.preview_toast"),
                        false)
                .setDefaultValue(false)
                .setYesNoTextSupplier(val -> Component.translatable(val ? "mixer.config.action.queued" : "mixer.config.action.trigger"))
                .setSaveConsumer(val -> {
                    if (val) {
                        String playerName = Minecraft.getInstance().getUser().getName();
                        toastQueue.enqueue("[Dungeon]", playerName + ": 1x Jeff Xtall (8%)");
                    }
                })
                .build());

        toastSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.chat_filter.open_history"),
                        false)
                .setDefaultValue(false)
                .setYesNoTextSupplier(val -> Component.translatable(val ? "mixer.config.action.queued" : "mixer.config.action.open"))
                .setSaveConsumer(val -> {
                    if (val) {
                        pendingOpenHistory = true;
                    }
                })
                .build());

        category.addEntry(toastSub.build());
    }

    private void saveConfig() {
        config.sanitize();
        ModConfig.setSection(ID, config);
    }

    public ChatFilterConfig getConfig() {
        return config;
    }

    public ToastQueue getToastQueue() {
        return toastQueue;
    }

    /**
     * Evaluates an incoming system chat message on the client thread.
     *
     * @return {@code true} if the message should be suppressed from chat
     */
    public boolean handleSystemChat(Component content) {
        Minecraft client = Minecraft.getInstance();
        if (!isEnabled() || client.player == null || client.getConnection() == null || content == null) {
            return false;
        }

        String stripped = ChatFormatting.stripFormatting(content.getString());
        if (stripped == null) {
            return false;
        }
        stripped = stripped.trim();
        if (!stripped.startsWith(DUNGEON_PREFIX)) {
            return false;
        }

        String matchedKeyword = findMatchingKeyword(stripped);
        if (matchedKeyword == null) {
            return false;
        }

        boolean suppressed;
        Matcher matcher = DROP_PATTERN.matcher(stripped);
        if (matcher.matches()) {
            String title = matcher.group("title");
            DropMessage drop = parseDrop(matcher);
            if (drop != null) {
                suppressed = applyFilter(title, drop, client.getUser().getName());
            } else {
                suppressed = applyFallbackFilter(matchedKeyword, stripped);
            }
        } else {
            suppressed = applyFallbackFilter(matchedKeyword, stripped);
        }

        if (suppressed) {
            Mixer.LOGGER.debug("Suppressed: {}", stripped.replaceAll("\\p{Cntrl}", " "));
        }
        return suppressed;
    }

    private String findMatchingKeyword(String message) {
        String lowerMessage = message.toLowerCase(Locale.ROOT);
        for (String core : CORE_XTALL_KEYWORDS) {
            if (lowerMessage.contains(core.toLowerCase(Locale.ROOT))) {
                return core;
            }
        }
        for (String keyword : config.filterKeywords) {
            if (keyword != null && !keyword.isBlank()
                    && lowerMessage.contains(keyword.toLowerCase(Locale.ROOT))) {
                return keyword;
            }
        }
        return null;
    }

    private DropMessage parseDrop(Matcher matcher) {
        try {
            int qty = Integer.parseInt(matcher.group("qty"));
            return new DropMessage(
                    matcher.group("player"),
                    qty,
                    matcher.group("item"),
                    matcher.group("chance"),
                    matcher.group("boss")
            );
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private boolean applyFilter(String title, DropMessage drop, String accountName) {
        return switch (config.filterMode) {
            case TOAST -> {
                String subtitle = drop.player() + ": " + drop.quantity() + "x " + drop.item() + " (" + drop.chance() + ")";
                toastQueue.enqueue(title, subtitle);
                ToastHistory.record(title, subtitle);
                yield true;
            }
            case HIDE_OTHERS -> {
                boolean hide = !drop.player().equals(accountName);
                if (hide) {
                    String subtitle = drop.player() + ": " + drop.quantity() + "x " + drop.item() + " (" + drop.chance() + ")";
                    ToastHistory.record(title, subtitle);
                }
                yield hide;
            }
            case HIDE_ALL -> {
                String subtitle = drop.player() + ": " + drop.quantity() + "x " + drop.item() + " (" + drop.chance() + ")";
                ToastHistory.record(title, subtitle);
                yield true;
            }
            case SHOW_CHAT -> false;
        };
    }

    private boolean applyFallbackFilter(String keyword, String stripped) {
        return switch (config.filterMode) {
            case TOAST -> {
                String rest = stripped.substring(DUNGEON_PREFIX.length()).trim();
                if (rest.toLowerCase(Locale.ROOT).startsWith(keyword.toLowerCase(Locale.ROOT))) {
                    rest = rest.substring(keyword.length()).trim();
                }
                if (rest.isEmpty()) {
                    rest = stripped.substring(DUNGEON_PREFIX.length()).trim();
                }
                toastQueue.enqueue("Dungeon Drop", rest);
                ToastHistory.record("Dungeon Drop", rest);
                yield true;
            }
            case HIDE_OTHERS, SHOW_CHAT -> false;
            case HIDE_ALL -> {
                String rest = stripped.substring(DUNGEON_PREFIX.length()).trim();
                ToastHistory.record(keyword, rest);
                yield true;
            }
        };
    }
}
