package me.fauzanium.mixer.itemhighlight;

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
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.BeaconBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Detects specific ground items matching configured {@code Name + namespace:item_id} rules
 * (e.g. {@code Summoning Eye + minecraft:ender_eye}), renders floating labels or Icon-Only markers,
 * and triggers Toast Notifications (always with icon + name), optional chat alerts, and sound alerts.
 */
public final class ItemHighlightFeature implements Feature {
    public static final String ID = "item_highlighter";
    private static final ItemHighlightFeature INSTANCE = new ItemHighlightFeature();

    private static final Pattern LEGACY_COLOR_PATTERN = Pattern.compile("(?i)\u00a7[0-9A-FK-ORX]");
    private static final Pattern PUA_GLYPH_PATTERN = Pattern.compile("[\\uE000-\\uF8FF]");
    private static final Pattern TRAILING_QTY_PATTERN = Pattern.compile("(?i)^(.+?)\\s+(?:x\\s*\\d+|\\d+\\s*x|\\(\\d+x?\\))$");
    private static final Pattern LEADING_QTY_PATTERN = Pattern.compile("(?i)^(?:\\d+\\s*x|x\\s*\\d+)\\s+(.+)$");
    private static final Pattern MOB_HP_BAR_PATTERN = Pattern.compile(".*\\d+\\s*/\\s*\\d+.*[\u2764\u2665].*|.*\\[\\s*(?:lv|lvl|level)\\.?\\s*\\d+\\s*\\].*", Pattern.CASE_INSENSITIVE);
    private static final Pattern STATION_HOLOGRAM_PATTERN = Pattern.compile(
            "(?i).*\\b(?:altar|enchanter|pedestal|shrine|crate|shop|merchant|npc|klik\\s+untuk|click\\s+to|syarat|requirement|summon\\s+boss|extinction)\\b.*|^[^:]{2,32}:\\s*\\d+\\s*x\\s+.+$"
    );

    private static final EquipmentSlot[] CHECKED_STAND_SLOTS = {
            EquipmentSlot.HEAD,
            EquipmentSlot.MAINHAND,
            EquipmentSlot.OFFHAND,
            EquipmentSlot.CHEST,
            EquipmentSlot.LEGS,
            EquipmentSlot.FEET
    };

    private record RecentSpottedLocation(Vec3 pos, String lowerRuleKey, long timestampMs) {
    }

    private record RawHologram(Entity entity, List<String> cleanLines) {
    }

    private record PhysicalDrop(
            Entity entity,
            ItemStack stack,
            int count,
            double labelYOffset
    ) {
    }

    private record MatchResult(String displayName, String ruleKey, ItemStack iconStack) {
    }

    private ItemHighlightConfig config;
    private List<ItemHighlightRule> compiledRules = List.of();
    private List<HighlightedGroundItem> trackedItems = List.of();
    private final Map<Integer, Long> firstSpottedByEntityId = new HashMap<>();
    private final Set<Integer> alertedEntityIds = new HashSet<>();
    private final List<RecentSpottedLocation> recentAlertLocations = new ArrayList<>();
    private ClientLevel lastLevel;
    private boolean pendingPreviewAlert;

    private ItemHighlightFeature() {
    }

    public static ItemHighlightFeature getInstance() {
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

    public ItemHighlightConfig getConfig() {
        return config;
    }

    public List<HighlightedGroundItem> getTrackedItems() {
        return trackedItems;
    }

    @Override
    public void register() {
        config = ModConfig.getSection(ID, ItemHighlightConfig.class, ItemHighlightConfig::new);
        config.sanitize();
        rebuildRules();
        ModConfig.setSection(ID, config);

        HudElementRegistry.addLast(Mixer.id("item_highlighter_labels"), ItemHighlightHudRenderer::render);
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndClientTick);
    }

    @Override
    public void buildConfig(ConfigBuilder builder) {
        ConfigCategory category = builder.getOrCreateCategory(Component.translatable("mixer.config.category.item_highlighter"));
        ConfigEntryBuilder entryBuilder = builder.entryBuilder();

        category.addEntry(entryBuilder.startTextDescription(
                        Component.translatable("mixer.config.item_highlighter.description"))
                .build());

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.enabled"),
                        config.enabled)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.enabled = val;
                    saveConfig();
                })
                .build());

        category.addEntry(entryBuilder.startStrList(
                        Component.translatable("mixer.config.item_highlighter.targets"),
                        new ArrayList<>(config.targetItems))
                .setDefaultValue(List.of(ItemHighlightConfig.DEFAULT_TARGET_ENTRY))
                .setSaveConsumer(val -> {
                    List<String> expanded = new ArrayList<>();
                    if (val != null) {
                        for (String entry : val) {
                            if (entry == null) {
                                continue;
                            }
                            for (String part : entry.split(",")) {
                                String trimmed = part.trim();
                                if (!trimmed.isEmpty()) {
                                    expanded.add(trimmed);
                                }
                            }
                        }
                    }
                    config.targetItems = expanded;
                    saveConfig();
                })
                .build());

        category.addEntry(entryBuilder.startEnumSelector(
                        Component.translatable("mixer.config.item_highlighter.match_mode"),
                        ItemHighlightMatchMode.class,
                        config.matchMode)
                .setDefaultValue(ItemHighlightMatchMode.CONTAINS)
                .setEnumNameProvider(mode -> Component.translatable("mixer.config.item_highlighter.match_mode." + mode.name().toLowerCase(Locale.ROOT)))
                .setSaveConsumer(val -> {
                    config.matchMode = val;
                    saveConfig();
                })
                .build());

        category.addEntry(entryBuilder.startDoubleField(
                        Component.translatable("mixer.config.item_highlighter.max_range"),
                        config.maxRange)
                .setDefaultValue(64.0)
                .setMin(ItemHighlightConfig.MIN_RANGE)
                .setMax(ItemHighlightConfig.MAX_RANGE)
                .setSaveConsumer(val -> {
                    config.maxRange = val;
                    saveConfig();
                })
                .build());

        SubCategoryBuilder labelSub = entryBuilder.startSubCategory(
                        Component.translatable("mixer.config.item_highlighter.sub.label"))
                .setExpanded(true);

        labelSub.add(entryBuilder.startColorField(
                        Component.translatable("mixer.config.item_highlighter.color"),
                        config.highlightColor)
                .setDefaultValue(ItemHighlightConfig.DEFAULT_HIGHLIGHT_COLOR)
                .setSaveConsumer(val -> {
                    config.highlightColor = val & 0xFFFFFF;
                    saveConfig();
                })
                .build());

        labelSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.icon_only"),
                        config.iconOnly)
                .setDefaultValue(false)
                .setSaveConsumer(val -> {
                    config.iconOnly = val;
                    saveConfig();
                })
                .build());

        labelSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.show_distance"),
                        config.showDistance)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.showDistance = val;
                    saveConfig();
                })
                .build());

        labelSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.show_icon"),
                        config.showItemIcon)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.showItemIcon = val;
                    saveConfig();
                })
                .build());

        labelSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.offscreen_indicator"),
                        config.showOffscreenIndicator)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.showOffscreenIndicator = val;
                    saveConfig();
                })
                .build());

        labelSub.add(entryBuilder.startIntSlider(
                        Component.translatable("mixer.config.item_highlighter.label_scale"),
                        config.labelScalePercent,
                        ItemHighlightConfig.MIN_SCALE_PERCENT,
                        ItemHighlightConfig.MAX_SCALE_PERCENT)
                .setDefaultValue(100)
                .setSaveConsumer(val -> {
                    config.labelScalePercent = val;
                    saveConfig();
                })
                .build());

        category.addEntry(labelSub.build());

        SubCategoryBuilder detectionSub = entryBuilder.startSubCategory(
                        Component.translatable("mixer.config.item_highlighter.sub.detection_alerts"))
                .setExpanded(true);

        detectionSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.detect_armor_stands"),
                        config.detectArmorStandAndHolograms)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.detectArmorStandAndHolograms = val;
                    saveConfig();
                })
                .build());

        detectionSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.check_lore"),
                        config.checkItemLore)
                .setDefaultValue(false)
                .setSaveConsumer(val -> {
                    config.checkItemLore = val;
                    saveConfig();
                })
                .build());

        detectionSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.toast_notification"),
                        config.toastNotification)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.toastNotification = val;
                    saveConfig();
                })
                .build());

        detectionSub.add(entryBuilder.startEnumSelector(
                        Component.translatable("mixer.config.item_highlighter.toast_position"),
                        ItemHighlightToastPosition.class,
                        config.toastPosition)
                .setDefaultValue(ItemHighlightToastPosition.TOP_RIGHT)
                .setEnumNameProvider(pos -> Component.translatable("mixer.config.item_highlighter.toast_position." + pos.name().toLowerCase(Locale.ROOT)))
                .setSaveConsumer(val -> {
                    config.toastPosition = val;
                    saveConfig();
                })
                .build());

        detectionSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.chat_notification"),
                        config.chatNotification)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.chatNotification = val;
                    saveConfig();
                })
                .build());

        detectionSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.alert_sound"),
                        config.alertSound)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.alertSound = val;
                    saveConfig();
                })
                .build());

        detectionSub.add(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.item_highlighter.preview_alert"),
                        false)
                .setDefaultValue(false)
                .setYesNoTextSupplier(val -> Component.translatable(val ? "mixer.config.action.queued" : "mixer.config.action.trigger"))
                .setSaveConsumer(val -> {
                    if (val) {
                        pendingPreviewAlert = true;
                    }
                })
                .build());

        category.addEntry(detectionSub.build());
    }

    public void saveConfig() {
        config.sanitize();
        rebuildRules();
        ModConfig.setSection(ID, config);
    }

    public void saveConfigAndFlush() {
        saveConfig();
        ModConfig.save();
    }

    private void rebuildRules() {
        List<ItemHighlightRule> built = new ArrayList<>(config.targetItems.size());
        for (String raw : config.targetItems) {
            ItemHighlightRule rule = ItemHighlightRule.parse(raw);
            if (rule != null) {
                built.add(rule);
            }
        }
        compiledRules = Collections.unmodifiableList(built);
    }

    public boolean addTargetItem(String ruleText) {
        if (ruleText == null || ruleText.isBlank()) {
            return false;
        }
        String trimmed = ruleText.trim();
        for (String existing : config.targetItems) {
            if (existing.equalsIgnoreCase(trimmed)) {
                return false;
            }
        }
        config.targetItems.add(trimmed);
        saveConfigAndFlush();
        return true;
    }

    /**
     * Formats an {@link ItemStack} into {@code <CleanHoverName> + <namespace:item_id>} (e.g. {@code Summoning Eye + minecraft:ender_eye}).
     */
    public static String formatRuleFromStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Identifier itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String cleanName = cleanText(stack.getHoverName().getString());
        if (cleanName.isEmpty()) {
            return itemId.toString();
        }
        return cleanName + " + " + itemId;
    }

    public boolean removeTargetItem(String ruleText) {
        if (ruleText == null || ruleText.isBlank()) {
            return false;
        }
        String trimmed = ruleText.trim();
        boolean removed = config.targetItems.removeIf(existing -> existing.equalsIgnoreCase(trimmed));
        if (!removed) {
            // Also allow removing by just the name portion (e.g. "/mixer hl remove Summoning Eye" removes "Summoning Eye + minecraft:ender_eye")
            removed = config.targetItems.removeIf(existing -> {
                ItemHighlightRule parsed = ItemHighlightRule.parse(existing);
                return parsed != null && parsed.nameFilter() != null && parsed.nameFilter().equalsIgnoreCase(trimmed);
            });
        }
        if (removed) {
            saveConfigAndFlush();
        }
        return removed;
    }

    public void clearTargetItems() {
        config.targetItems.clear();
        compiledRules = List.of();
        trackedItems = List.of();
        saveConfigAndFlush();
    }

    private void resetTrackingState() {
        trackedItems = List.of();
        firstSpottedByEntityId.clear();
        alertedEntityIds.clear();
        recentAlertLocations.clear();
        ItemHighlightHudRenderer.clearToasts();
    }

    private void onEndClientTick(Minecraft client) {
        if (pendingPreviewAlert && client.player != null) {
            pendingPreviewAlert = false;
            ItemHighlightRule firstRule = compiledRules.isEmpty() ? null : compiledRules.get(0);
            String sampleName = (firstRule != null && firstRule.requiresName())
                    ? firstRule.nameFilter()
                    : (firstRule != null ? firstRule.rawRule() : "Summoning Eye");
            ItemStack sampleIcon = firstRule != null ? firstRule.fallbackIconStack() : new ItemStack(Items.ENDER_EYE);
            triggerAlertEffects(client, sampleName, 12.4, sampleIcon);
        }

        if (client.player == null || client.level == null || client.getConnection() == null) {
            if (lastLevel != null || !trackedItems.isEmpty()) {
                lastLevel = null;
                resetTrackingState();
            }
            return;
        }

        if (client.level != lastLevel) {
            lastLevel = client.level;
            resetTrackingState();
        }

        if (!isEnabled() || compiledRules.isEmpty()) {
            trackedItems = List.of();
            return;
        }

        scanGroundItems(client, client.player, client.level);
    }

    private void scanGroundItems(Minecraft client, LocalPlayer player, ClientLevel level) {
        long now = System.currentTimeMillis();
        double maxRange = config.maxRange;
        double scanRangeSq = (maxRange + 3.0) * (maxRange + 3.0);
        Vec3 playerPos = player.position();

        recentAlertLocations.removeIf(loc -> now - loc.timestampMs() > 3500L);

        List<PhysicalDrop> physicalDrops = new ArrayList<>();
        List<RawHologram> holograms = new ArrayList<>();

        for (Entity entity : level.entitiesForRendering()) {
            if (entity == null || entity == player || !entity.isAlive() || entity.isRemoved()) {
                continue;
            }
            if (entity instanceof Player || entity.isPassenger()) {
                // Real ground drops never ride vehicles; hologram #ICON items ride invisible ArmorStands
                continue;
            }
            if (entity.distanceToSqr(playerPos) > scanRangeSq) {
                continue;
            }

            if (entity instanceof ItemEntity itemEntity) {
                if (isOverAltarOrEnchanterBlock(level, itemEntity, true)) {
                    continue;
                }
                ItemStack stack = itemEntity.getItem();
                if (stack != null && !stack.isEmpty()) {
                    physicalDrops.add(new PhysicalDrop(
                            itemEntity,
                            stack,
                            Math.max(1, stack.getCount()),
                            itemEntity.getBbHeight() + 0.45
                    ));
                }
                continue;
            }

            if (!config.detectArmorStandAndHolograms) {
                continue;
            }

            if (entity instanceof Display.ItemDisplay itemDisplay) {
                if (isOverAltarOrEnchanterBlock(level, itemDisplay, false)) {
                    continue;
                }
                Display.ItemDisplay.ItemRenderState renderState = itemDisplay.itemRenderState();
                ItemStack stack = renderState != null ? renderState.itemStack() : ItemStack.EMPTY;
                if (stack != null && !stack.isEmpty()) {
                    physicalDrops.add(new PhysicalDrop(
                            itemDisplay,
                            stack,
                            Math.max(1, stack.getCount()),
                            Math.max(0.65, itemDisplay.getBbHeight() + 0.35)
                    ));
                }
                continue;
            }

            if (entity instanceof Display.TextDisplay textDisplay) {
                Display.TextDisplay.TextRenderState textState = textDisplay.textRenderState();
                Component textComp = textState != null ? textState.text() : textDisplay.getCustomName();
                List<String> lines = extractCleanLines(textComp);
                if (!lines.isEmpty()) {
                    holograms.add(new RawHologram(textDisplay, lines));
                }
                continue;
            }

            if (entity instanceof ArmorStand stand) {
                List<ItemStack> equippedStacks = new ArrayList<>(2);
                for (EquipmentSlot slot : CHECKED_STAND_SLOTS) {
                    ItemStack equipped = stand.getItemBySlot(slot);
                    if (equipped != null && !equipped.isEmpty()) {
                        equippedStacks.add(equipped);
                    }
                }

                if (!equippedStacks.isEmpty()) {
                    if (isOverAltarOrEnchanterBlock(level, stand, false)) {
                        continue;
                    }
                    // Pick an equipped stack that matches a rule's item ID if possible, otherwise first equipped stack
                    ItemStack chosenStack = equippedStacks.get(0);
                    for (ItemStack candidateStack : equippedStacks) {
                        if (anyRuleMatchesItemType(candidateStack)) {
                            chosenStack = candidateStack;
                            break;
                        }
                    }
                    double yOffset = stand.isSmall() ? 1.15 : (stand.isInvisible() ? 1.95 : stand.getBbHeight() + 0.35);
                    physicalDrops.add(new PhysicalDrop(
                            stand,
                            chosenStack,
                            Math.max(1, chosenStack.getCount()),
                            yOffset
                    ));
                } else {
                    List<String> lines = extractCleanLines(stand.getCustomName());
                    if (!lines.isEmpty()) {
                        holograms.add(new RawHologram(stand, lines));
                    }
                }
            }
        }

        boolean[] stationHolograms = classifyStationHolograms(level, holograms);
        boolean[] consumedHolograms = new boolean[holograms.size()];
        for (int i = 0; i < stationHolograms.length; i++) {
            if (stationHolograms[i]) {
                consumedHolograms[i] = true;
            }
        }
        Set<Integer> activeIdsThisTick = new HashSet<>();
        List<HighlightedGroundItem> results = new ArrayList<>();
        double maxRangeSq = maxRange * maxRange;

        // 1. Evaluate physical drops (paired with any nearby floating holograms directly above them)
        for (PhysicalDrop drop : physicalDrops) {
            if (isPartOfStationHologramColumn(drop.entity(), holograms, stationHolograms)) {
                continue;
            }
            List<Integer> nearbyHoloIndices = findAssociatedHolograms(drop.entity(), holograms, consumedHolograms);
            MatchResult match = evaluatePhysicalDrop(drop, holograms, nearbyHoloIndices);
            if (match == null) {
                continue;
            }

            int mergedHologramId = -1;
            for (int holoIdx : nearbyHoloIndices) {
                consumedHolograms[holoIdx] = true;
                int hid = holograms.get(holoIdx).entity().getId();
                activeIdsThisTick.add(hid);
                if (mergedHologramId == -1) {
                    mergedHologramId = hid;
                }
            }

            double distSq = drop.entity().distanceToSqr(playerPos);
            if (distSq > maxRangeSq) {
                continue;
            }

            int primaryId = drop.entity().getId();
            activeIdsThisTick.add(primaryId);

            long spottedAt = resolveFirstSpottedTime(primaryId, mergedHologramId, now);
            double distanceMeters = Math.sqrt(distSq);
            HighlightedGroundItem highlighted = new HighlightedGroundItem(
                    primaryId,
                    drop.entity(),
                    drop.labelYOffset(),
                    match.displayName(),
                    match.ruleKey(),
                    match.iconStack(),
                    drop.count(),
                    distanceMeters,
                    spottedAt
            );
            results.add(highlighted);
            maybeAlertNewDrop(client, highlighted, mergedHologramId, now);
        }

        // 2. Evaluate standalone text holograms (only eligible for Name-only rules that do not require an item ID)
        for (int i = 0; i < holograms.size(); i++) {
            if (consumedHolograms[i]) {
                continue;
            }
            RawHologram holo = holograms.get(i);
            Entity holoEntity = holo.entity();
            double distSq = holoEntity.distanceToSqr(playerPos);
            if (distSq > maxRangeSq) {
                continue;
            }

            MatchResult match = evaluateStandaloneHologram(holo);
            if (match == null) {
                continue;
            }
            if (isLikelyMobNametag(level, player, holoEntity, match.displayName())) {
                continue;
            }

            int primaryId = holoEntity.getId();
            activeIdsThisTick.add(primaryId);
            long spottedAt = firstSpottedByEntityId.computeIfAbsent(primaryId, k -> now);
            double yOffset = holoEntity instanceof ArmorStand stand && stand.isMarker()
                    ? 0.35
                    : Math.min(0.85, holoEntity.getBbHeight() * 0.5 + 0.3);
            double distanceMeters = Math.sqrt(distSq);

            HighlightedGroundItem highlighted = new HighlightedGroundItem(
                    primaryId,
                    holoEntity,
                    yOffset,
                    match.displayName(),
                    match.ruleKey(),
                    match.iconStack(),
                    1,
                    distanceMeters,
                    spottedAt
            );
            results.add(highlighted);
            maybeAlertNewDrop(client, highlighted, -1, now);
        }

        pruneInactiveIds(firstSpottedByEntityId.keySet(), level, activeIdsThisTick);
        pruneInactiveIds(alertedEntityIds, level, activeIdsThisTick);

        trackedItems = results.isEmpty() ? List.of() : Collections.unmodifiableList(results);
    }

    private boolean anyRuleMatchesItemType(ItemStack stack) {
        for (ItemHighlightRule rule : compiledRules) {
            if (rule.requiresItem() && rule.matchesItemStackType(stack)) {
                return true;
            }
        }
        return false;
    }

    private MatchResult evaluatePhysicalDrop(PhysicalDrop drop, List<RawHologram> holograms, List<Integer> nearbyHoloIndices) {
        ItemStack stack = drop.stack();
        String customStackName = extractCleanComponent(stack.get(DataComponents.CUSTOM_NAME));
        String hoverStackName = extractCleanComponent(stack.getHoverName());
        String entityCustomName = extractCleanComponent(drop.entity().getCustomName());

        List<String> candidateNames = new ArrayList<>(4);
        if (!customStackName.isEmpty()) {
            candidateNames.add(customStackName);
        }
        if (config.detectArmorStandAndHolograms) {
            for (int holoIdx : nearbyHoloIndices) {
                for (String line : holograms.get(holoIdx).cleanLines()) {
                    if (!MOB_HP_BAR_PATTERN.matcher(line).matches()) {
                        candidateNames.add(line);
                    }
                }
            }
        }
        if (!entityCustomName.isEmpty()) {
            candidateNames.add(entityCustomName);
        }
        if (!hoverStackName.isEmpty()) {
            candidateNames.add(hoverStackName);
        }

        List<String> loreLines = List.of();
        if (config.checkItemLore) {
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null && !lore.lines().isEmpty()) {
                loreLines = new ArrayList<>(lore.lines().size());
                for (Component line : lore.lines()) {
                    String clean = extractCleanComponent(line);
                    if (!clean.isEmpty()) {
                        loreLines.add(clean);
                    }
                }
            }
        }

        for (ItemHighlightRule rule : compiledRules) {
            if (!rule.matchesItemStackType(stack)) {
                continue;
            }

            if (!rule.requiresName()) {
                // Item-ID-only rule (e.g. "minecraft:ender_eye")
                String bestDisplay = !candidateNames.isEmpty() ? candidateNames.get(0) : rule.rawRule();
                return new MatchResult(bestDisplay, rule.rawRule(), stack.copyWithCount(1));
            }

            String targetName = rule.nameFilter();
            for (String candidate : candidateNames) {
                if (matchesNameText(candidate, targetName)) {
                    return new MatchResult(candidate, rule.rawRule(), stack.copyWithCount(1));
                }
            }

            for (String loreLine : loreLines) {
                if (matchesNameText(loreLine, targetName)) {
                    String bestDisplay = !customStackName.isEmpty() ? customStackName
                            : (!hoverStackName.isEmpty() ? hoverStackName : loreLine);
                    return new MatchResult(bestDisplay, rule.rawRule(), stack.copyWithCount(1));
                }
            }
        }

        return null;
    }

    private MatchResult evaluateStandaloneHologram(RawHologram holo) {
        for (ItemHighlightRule rule : compiledRules) {
            // If a rule explicitly requires an item ID (e.g. "Summoning Eye + minecraft:ender_eye"),
            // a text-only hologram with no matching physical item drop must NOT match on text alone.
            if (rule.requiresItem() || !rule.requiresName()) {
                continue;
            }
            for (String line : holo.cleanLines()) {
                if (matchesNameText(line, rule.nameFilter())) {
                    return new MatchResult(line, rule.rawRule(), rule.fallbackIconStack());
                }
            }
        }
        return null;
    }

    private boolean matchesNameText(String cleanedCandidate, String targetName) {
        if (STATION_HOLOGRAM_PATTERN.matcher(cleanedCandidate).matches()) {
            return false;
        }
        String candidateLower = cleanedCandidate.toLowerCase(Locale.ROOT);
        String targetLower = targetName.trim().toLowerCase(Locale.ROOT);

        // Reject requirement / boss-cost lines such as "Void Boss: 5x Summoning Eye" or "Syarat: 5x Summoning Eye"
        int matchIdx = candidateLower.indexOf(targetLower);
        if (matchIdx > 0 && candidateLower.substring(0, matchIdx).contains(":")) {
            return false;
        }

        if (config.matchMode == ItemHighlightMatchMode.EXACT) {
            String normalized = stripLeadingQuantity(stripTrailingQuantity(candidateLower));
            return candidateLower.equals(targetLower) || normalized.equals(targetLower);
        }
        return matchIdx >= 0;
    }

    private static void pruneInactiveIds(Set<Integer> trackedSet, ClientLevel level, Set<Integer> activeThisTick) {
        Iterator<Integer> it = trackedSet.iterator();
        while (it.hasNext()) {
            int id = it.next();
            if (!activeThisTick.contains(id) && level.getEntity(id) == null) {
                it.remove();
            }
        }
    }

    private long resolveFirstSpottedTime(int primaryId, int secondaryId, long now) {
        Long primaryTime = firstSpottedByEntityId.get(primaryId);
        Long secondaryTime = secondaryId != -1 ? firstSpottedByEntityId.get(secondaryId) : null;
        long resolved;
        if (primaryTime != null && secondaryTime != null) {
            resolved = Math.min(primaryTime, secondaryTime);
        } else if (primaryTime != null) {
            resolved = primaryTime;
        } else if (secondaryTime != null) {
            resolved = secondaryTime;
        } else {
            resolved = now;
        }
        firstSpottedByEntityId.put(primaryId, resolved);
        if (secondaryId != -1) {
            firstSpottedByEntityId.put(secondaryId, resolved);
        }
        return resolved;
    }

    private void maybeAlertNewDrop(Minecraft client, HighlightedGroundItem item, int mergedSecondaryId, long now) {
        boolean alreadyAlerted = alertedEntityIds.contains(item.primaryEntityId())
                || (mergedSecondaryId != -1 && alertedEntityIds.contains(mergedSecondaryId));
        alertedEntityIds.add(item.primaryEntityId());
        if (mergedSecondaryId != -1) {
            alertedEntityIds.add(mergedSecondaryId);
        }
        if (alreadyAlerted) {
            return;
        }

        Vec3 pos = item.anchorEntity().position();
        String lowerRule = item.matchedKeyword().toLowerCase(Locale.ROOT);
        for (RecentSpottedLocation recent : recentAlertLocations) {
            if (recent.lowerRuleKey().equals(lowerRule) && recent.pos().distanceToSqr(pos) <= 4.0) {
                return;
            }
        }
        recentAlertLocations.add(new RecentSpottedLocation(pos, lowerRule, now));

        String alertLabel = item.count() > 1 ? (item.displayName() + " x" + item.count()) : item.displayName();
        triggerAlertEffects(client, alertLabel, item.distanceMeters(), item.iconStack());
    }

    private void triggerAlertEffects(Minecraft client, String itemLabel, double distanceMeters, ItemStack iconStack) {
        if (config.alertSound) {
            client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 1.35f, 1.0f));
        }

        // Toast Notification ALWAYS includes both item icon and item name (even when Icon Only ground mode is enabled)
        if (config.toastNotification) {
            ItemHighlightHudRenderer.enqueueSpottedToast(itemLabel, distanceMeters, iconStack);
        }

        if (config.chatNotification && client.player != null) {
            int accent = config.highlightColor & 0xFFFFFF;
            MutableComponent msg = Component.literal("[Mixer] ").withStyle(ChatFormatting.GOLD)
                    .append(Component.literal("\u2726 Spotted ").withStyle(ChatFormatting.YELLOW))
                    .append(Component.literal(itemLabel).withStyle(style -> style.withColor(accent).withBold(true)))
                    .append(Component.literal(String.format(Locale.ROOT, " on ground (%.1fm away)!", distanceMeters))
                            .withStyle(ChatFormatting.GRAY));
            client.player.sendSystemMessage(msg);
        }
    }

    private static List<Integer> findAssociatedHolograms(Entity dropEntity, List<RawHologram> holograms, boolean[] consumed) {
        Vec3 dropPos = dropEntity.position();
        List<Integer> matched = new ArrayList<>(2);
        for (int i = 0; i < holograms.size(); i++) {
            if (consumed[i]) {
                continue;
            }
            Vec3 holoPos = holograms.get(i).entity().position();
            double dx = holoPos.x - dropPos.x;
            double dz = holoPos.z - dropPos.z;
            double horizSq = dx * dx + dz * dz;
            double dy = holoPos.y - dropPos.y;
            if (horizSq <= 2.56 && dy >= -1.2 && dy <= 3.0) {
                matched.add(i);
            }
        }
        return matched;
    }

    /**
     * Checks whether an entity is positioned directly on or hovering above an Enchanter / Boss Altar / Station block.
     */
    private static boolean isOverAltarOrEnchanterBlock(ClientLevel level, Entity entity, boolean isItemEntity) {
        Vec3 pos = entity.position();
        BlockPos base = BlockPos.containing(pos.x, pos.y, pos.z);
        for (int dy = 0; dy <= 3; dy++) {
            BlockPos checkPos = base.below(dy);
            Block block = level.getBlockState(checkPos).getBlock();
            if (isAltarStationBlock(block)) {
                double dx = Math.abs(pos.x - (checkPos.getX() + 0.5));
                double dz = Math.abs(pos.z - (checkPos.getZ() + 0.5));
                double relY = pos.y - checkPos.getY();
                if (dx <= 1.05 && dz <= 1.05 && relY >= -0.25 && relY <= 3.8) {
                    if (!isItemEntity || block instanceof EnchantingTableBlock || entity.isNoGravity()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isAltarStationBlock(Block block) {
        return block instanceof EnchantingTableBlock
                || block instanceof EndPortalFrameBlock
                || block instanceof BeaconBlock
                || block instanceof EnderChestBlock
                || block instanceof LecternBlock
                || block instanceof RespawnAnchorBlock;
    }

    /**
     * Identifies holograms belonging to static world stations (e.g. Void Altar, Enchanters, Crates, Shops)
     * and propagates station classification to all hologram lines sharing the same vertical column.
     */
    private static boolean[] classifyStationHolograms(ClientLevel level, List<RawHologram> holograms) {
        int n = holograms.size();
        boolean[] station = new boolean[n];
        if (n == 0) {
            return station;
        }

        for (int i = 0; i < n; i++) {
            RawHologram h = holograms.get(i);
            if (isOverAltarOrEnchanterBlock(level, h.entity(), false)) {
                station[i] = true;
                continue;
            }
            for (String line : h.cleanLines()) {
                if (STATION_HOLOGRAM_PATTERN.matcher(line).matches()) {
                    station[i] = true;
                    break;
                }
            }
        }

        // Group holograms aligned on the same (X, Z) vertical column:
        // 3+ stacked hologram lines or any column containing a station line marks the entire column as a station board.
        for (int i = 0; i < n; i++) {
            Vec3 pi = holograms.get(i).entity().position();
            int columnLineCount = holograms.get(i).cleanLines().size();
            boolean columnHasStationFlag = station[i];
            for (int j = 0; j < n; j++) {
                if (i == j) {
                    continue;
                }
                Vec3 pj = holograms.get(j).entity().position();
                double dx = pi.x - pj.x;
                double dz = pi.z - pj.z;
                if (dx * dx + dz * dz <= 0.81 && Math.abs(pi.y - pj.y) <= 4.5) {
                    columnLineCount += holograms.get(j).cleanLines().size();
                    if (station[j]) {
                        columnHasStationFlag = true;
                    }
                }
            }
            if (columnHasStationFlag || columnLineCount >= 3) {
                station[i] = true;
            }
        }
        return station;
    }

    private static boolean isPartOfStationHologramColumn(Entity entity, List<RawHologram> holograms, boolean[] stationHolograms) {
        Vec3 pos = entity.position();
        for (int i = 0; i < holograms.size(); i++) {
            if (!stationHolograms[i]) {
                continue;
            }
            Vec3 hPos = holograms.get(i).entity().position();
            double dx = pos.x - hPos.x;
            double dz = pos.z - hPos.z;
            if (dx * dx + dz * dz <= 1.56 && Math.abs(pos.y - hPos.y) <= 4.0) {
                return true;
            }
        }
        return false;
    }

    private static String stripLeadingQuantity(String text) {
        var matcher = LEADING_QTY_PATTERN.matcher(text);
        if (matcher.matches()) {
            return matcher.group(1).trim();
        }
        return text;
    }

    private static boolean isLikelyMobNametag(ClientLevel level, LocalPlayer localPlayer, Entity holoEntity, String cleanText) {
        if (MOB_HP_BAR_PATTERN.matcher(cleanText).matches()) {
            return true;
        }
        Vec3 pos = holoEntity.position();
        AABB belowBox = new AABB(pos.x - 0.9, pos.y - 2.6, pos.z - 0.9, pos.x + 0.9, pos.y + 0.35, pos.z + 0.9);
        List<Entity> nearby = level.getEntities(holoEntity, belowBox,
                e -> e != localPlayer && e.isAlive() && (e instanceof Mob || e instanceof Player));
        return !nearby.isEmpty();
    }

    private static List<String> extractCleanLines(Component component) {
        if (component == null) {
            return List.of();
        }
        String raw = component.getString();
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>(2);
        for (String line : raw.split("\\R")) {
            String cleaned = cleanText(line);
            if (!cleaned.isEmpty()) {
                lines.add(cleaned);
            }
        }
        return lines;
    }

    private static String extractCleanComponent(Component component) {
        return component == null ? "" : cleanText(component.getString());
    }

    private static String stripTrailingQuantity(String text) {
        var matcher = TRAILING_QTY_PATTERN.matcher(text);
        if (matcher.matches()) {
            return matcher.group(1).trim();
        }
        return text;
    }

    public static String cleanText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String stripped = ChatFormatting.stripFormatting(raw);
        if (stripped == null) {
            stripped = raw;
        }
        String noLegacy = LEGACY_COLOR_PATTERN.matcher(stripped).replaceAll("");
        return PUA_GLYPH_PATTERN.matcher(noLegacy).replaceAll("").replaceAll("\\s+", " ").trim();
    }
}
