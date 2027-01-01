package me.fauzanium.mixer.tradeguard;

import me.fauzanium.mixer.config.ModConfig;
import me.fauzanium.mixer.core.Feature;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.DispenserMenu;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.ItemCombinerMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Prevents accidentally trading an already-Blessed primary item into a Blessed result item
 * in both Villager/Merchant trade GUIs and custom Trader container GUIs.
 */
public final class TradeGuardFeature implements Feature {
    public static final String ID = "trade_guard";
    private static final TradeGuardFeature INSTANCE = new TradeGuardFeature();

    private static final int MERCHANT_PRIMARY_INPUT_SLOT = 0;
    private static final int MERCHANT_RESULT_SLOT = 2;
    private static final int PLAYER_INVENTORY_SLOT_COUNT = 36;
    private static final long ALERT_COOLDOWN_MS = 400L;
    private static final long BANNER_DURATION_MS = 2800L;

    private static final Pattern LEGACY_COLOR_PATTERN = Pattern.compile("(?i)\u00a7[0-9A-FK-ORX]");
    private static final Pattern PUA_GLYPH_PATTERN = Pattern.compile("[\\uE000-\\uF8FF]");
    private static final Pattern BLESSED_PATTERN = Pattern.compile("(?i)\\bblessed\\b");
    private static final Pattern NEGATED_BLESSED_PATTERN = Pattern.compile(
            "(?i)\\b(?:not|non|un|belum|tanpa|upgrade\\s+to|menjadi)\\s+blessed\\b|\\bblessed\\s*[:=]\\s*(?:no|false|none|0|-|belum|tidak)\\b"
    );
    private static final Pattern TRADER_TITLE_PATTERN = Pattern.compile("(?i)\\b(?:trader|trade|penukar)\\b");
    private static final Pattern CONFIRM_BUTTON_PATTERN = Pattern.compile(
            "(?i)^(?:confirm|confirm\\s+trade|accept|accept\\s+trade|click\\s+to\\s+trade|klik\\s+untuk\\s+trade|tukar|trade\\s+now|trade)$"
    );
    private static final Pattern DIVIDER_NAME_PATTERN = Pattern.compile(
            "^(?:[-=>\u2192\u21d2\u27a1\u00bb\u25b6\\s]+)$"
    );

    private TradeGuardConfig config;
    private long lastAlertTimeMs = 0L;
    private long warningBannerUntilMs = 0L;

    private TradeGuardFeature() {
    }

    public static TradeGuardFeature getInstance() {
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
        config = ModConfig.getSection(ID, TradeGuardConfig.class, TradeGuardConfig::new);
        config.sanitize();
        ModConfig.setSection(ID, config);

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (screen instanceof AbstractContainerScreen<?>) {
                ScreenEvents.afterExtract(screen).register(this::renderBlockedBanner);
            }
        });
    }

    @Override
    public void buildConfig(ConfigBuilder builder) {
        ConfigCategory category = builder.getOrCreateCategory(Component.translatable("mixer.config.category.trade_guard"));
        ConfigEntryBuilder entryBuilder = builder.entryBuilder();

        category.addEntry(entryBuilder.startTextDescription(
                        Component.translatable("mixer.config.trade_guard.description"))
                .build());

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.trade_guard.enabled"),
                        config.enabled)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.enabled = val;
                    saveConfig();
                })
                .build());

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.trade_guard.show_warning"),
                        config.showWarningMessage)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.showWarningMessage = val;
                    saveConfig();
                })
                .build());

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.trade_guard.alert_sound"),
                        config.playAlertSound)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.playAlertSound = val;
                    saveConfig();
                })
                .build());
    }

    private void saveConfig() {
        config.sanitize();
        ModConfig.setSection(ID, config);
    }

    /**
     * Evaluates a container slot click before it is processed locally or sent to the server.
     *
     * @return {@code true} if the click is a Blessed-to-Blessed trade output action and must be cancelled
     */
    public boolean shouldBlockContainerClick(
            int containerId,
            int slotNum,
            int buttonNum,
            ContainerInput containerInput,
            Player player
    ) {
        if (!isEnabled() || player == null || slotNum < 0) {
            return false;
        }
        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null || menu.containerId != containerId || slotNum >= menu.slots.size()) {
            return false;
        }

        Minecraft client = Minecraft.getInstance();
        if (menu instanceof MerchantMenu) {
            if (slotNum == MERCHANT_RESULT_SLOT && menu.slots.size() > MERCHANT_RESULT_SLOT) {
                ItemStack primaryInput = menu.getSlot(MERCHANT_PRIMARY_INPUT_SLOT).getItem();
                ItemStack resultStack = menu.getSlot(MERCHANT_RESULT_SLOT).getItem();
                if (isBlessedItem(primaryInput) && isBlessedItem(resultStack)) {
                    triggerBlockedFeedback(client);
                    return true;
                }
            }
            return false;
        }

        Screen currentScreen = client.gui.screen();
        if (currentScreen == null || !isTraderTitle(currentScreen.getTitle())) {
            return false;
        }

        if (menu instanceof ItemCombinerMenu combiner) {
            int resultSlot = combiner.getResultSlot();
            if (slotNum != resultSlot || resultSlot >= menu.slots.size()) {
                return false;
            }
            ItemStack resultStack = menu.getSlot(resultSlot).getItem();
            if (!isBlessedItem(resultStack)) {
                return false;
            }
            ItemStack primaryInput = resolveCombinerPrimaryInput(combiner);
            if (isBlessedItem(primaryInput)) {
                triggerBlockedFeedback(client);
                return true;
            }
            return false;
        }

        int topSlotCount = menu.slots.size() - PLAYER_INVENTORY_SLOT_COUNT;
        if (topSlotCount <= 1 || slotNum >= topSlotCount) {
            return false;
        }
        if (shouldBlockCustomTraderContainerClick(menu, topSlotCount, slotNum)) {
            triggerBlockedFeedback(client);
            return true;
        }
        return false;
    }

    private static ItemStack resolveCombinerPrimaryInput(ItemCombinerMenu combiner) {
        if (combiner instanceof SmithingMenu && combiner.slots.size() > SmithingMenu.BASE_SLOT) {
            ItemStack base = combiner.getSlot(SmithingMenu.BASE_SLOT).getItem();
            if (!base.isEmpty()) {
                return base;
            }
        }
        return combiner.slots.isEmpty() ? ItemStack.EMPTY : combiner.getSlot(0).getItem();
    }

    private static boolean shouldBlockCustomTraderContainerClick(AbstractContainerMenu menu, int topSlotCount, int clickedSlot) {
        ItemStack clickedStack = menu.getSlot(clickedSlot).getItem();
        if (clickedStack.isEmpty()) {
            return false;
        }

        int colsPerRow = resolveColumnsPerRow(menu, topSlotCount);
        boolean clickedBlessed = isBlessedItem(clickedStack);
        boolean clickedConfirm = !clickedBlessed && isConfirmTradeButton(clickedStack);
        if (!clickedBlessed && !clickedConfirm) {
            return false;
        }

        if (clickedBlessed) {
            int rowStart = (clickedSlot / colsPerRow) * colsPerRow;
            int rowEnd = Math.min(topSlotCount, rowStart + colsPerRow);
            List<Integer> rowFunctional = collectFunctionalSlots(menu, rowStart, rowEnd);
            if (rowFunctional.size() >= 2 && rowFunctional.size() <= 3) {
                int lastInRow = rowFunctional.getLast();
                int prevInRow = rowFunctional.get(rowFunctional.size() - 2);
                int lastCol = lastInRow % colsPerRow;
                int prevCol = prevInRow % colsPerRow;
                if (clickedSlot == lastInRow && lastCol - prevCol >= 2) {
                    ItemStack primaryInput = menu.getSlot(rowFunctional.getFirst()).getItem();
                    return isBlessedItem(primaryInput);
                }
            }

            if (rowFunctional.size() == 1) {
                List<Integer> allFunctional = collectFunctionalSlots(menu, 0, topSlotCount);
                if (allFunctional.size() >= 2 && allFunctional.size() <= 3) {
                    int clickedCol = clickedSlot % colsPerRow;
                    int maxOtherCol = -1;
                    for (int idx : allFunctional) {
                        if (idx != clickedSlot) {
                            maxOtherCol = Math.max(maxOtherCol, idx % colsPerRow);
                        }
                    }
                    if (maxOtherCol >= 0 && clickedCol - maxOtherCol >= 2) {
                        int primarySlot = findLeftmostFunctionalSlot(allFunctional, colsPerRow);
                        return primarySlot >= 0 && isBlessedItem(menu.getSlot(primarySlot).getItem());
                    }
                }
            }
            return false;
        }

        List<Integer> allFunctional = collectFunctionalSlots(menu, 0, topSlotCount);
        if (allFunctional.size() >= 2 && allFunctional.size() <= 3) {
            int primarySlot = findLeftmostFunctionalSlot(allFunctional, colsPerRow);
            int resultSlot = findRightmostFunctionalSlot(allFunctional, colsPerRow);
            if (primarySlot >= 0 && resultSlot >= 0 && primarySlot != resultSlot) {
                int primaryCol = primarySlot % colsPerRow;
                int resultCol = resultSlot % colsPerRow;
                if (resultCol - primaryCol >= 2) {
                    return isBlessedItem(menu.getSlot(primarySlot).getItem())
                            && isBlessedItem(menu.getSlot(resultSlot).getItem());
                }
            }
        }
        return false;
    }

    private static int resolveColumnsPerRow(AbstractContainerMenu menu, int topSlotCount) {
        if (menu instanceof ChestMenu) {
            return 9;
        }
        if (menu instanceof HopperMenu || topSlotCount == 5) {
            return 5;
        }
        if (menu instanceof DispenserMenu || topSlotCount == 9) {
            return 3;
        }
        return 9;
    }

    private static List<Integer> collectFunctionalSlots(AbstractContainerMenu menu, int startInclusive, int endExclusive) {
        List<Integer> slots = new ArrayList<>();
        for (int i = startInclusive; i < endExclusive; i++) {
            ItemStack stack = menu.getSlot(i).getItem();
            if (!stack.isEmpty() && !isDecorativeOrDividerSlot(stack) && !isConfirmTradeButton(stack)) {
                slots.add(i);
            }
        }
        return slots;
    }

    private static int findLeftmostFunctionalSlot(List<Integer> slots, int colsPerRow) {
        return slots.stream()
                .min(Comparator.comparingInt((Integer s) -> s % colsPerRow).thenComparingInt(Integer::intValue))
                .orElse(-1);
    }

    private static int findRightmostFunctionalSlot(List<Integer> slots, int colsPerRow) {
        return slots.stream()
                .max(Comparator.comparingInt((Integer s) -> s % colsPerRow).thenComparingInt(Integer::intValue))
                .orElse(-1);
    }

    private static boolean isDecorativeOrDividerSlot(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return true;
        }
        String itemPath = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
        if (itemPath.endsWith("glass_pane")
                || itemPath.equals("iron_bars")
                || itemPath.equals("barrier")
                || itemPath.equals("structure_void")
                || itemPath.equals("light")) {
            return true;
        }
        String cleanName = cleanAndNormalizeText(stack.getHoverName().getString());
        return cleanName.isEmpty() || DIVIDER_NAME_PATTERN.matcher(cleanName).matches();
    }

    private static boolean isConfirmTradeButton(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        String cleanName = cleanAndNormalizeText(stack.getHoverName().getString());
        return !cleanName.isEmpty() && CONFIRM_BUTTON_PATTERN.matcher(cleanName).matches();
    }

    public static boolean isTraderTitle(Component title) {
        if (title == null) {
            return false;
        }
        String clean = cleanAndNormalizeText(title.getString());
        return !clean.isEmpty() && TRADER_TITLE_PATTERN.matcher(clean).find();
    }

    public static boolean isBlessedItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        String cleanName = cleanAndNormalizeText(stack.getHoverName().getString());
        if (containsPositiveBlessedKeyword(cleanName)) {
            return true;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null || lore.lines().isEmpty()) {
            return false;
        }
        for (Component line : lore.lines()) {
            String cleanLine = cleanAndNormalizeText(line.getString());
            if (containsPositiveBlessedKeyword(cleanLine)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsPositiveBlessedKeyword(String cleanText) {
        if (cleanText == null || cleanText.isEmpty()) {
            return false;
        }
        return BLESSED_PATTERN.matcher(cleanText).find() && !NEGATED_BLESSED_PATTERN.matcher(cleanText).find();
    }

    private static String cleanAndNormalizeText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String stripped = ChatFormatting.stripFormatting(raw);
        if (stripped == null) {
            stripped = raw;
        }
        String noLegacy = LEGACY_COLOR_PATTERN.matcher(stripped).replaceAll("");
        String noPua = PUA_GLYPH_PATTERN.matcher(noLegacy).replaceAll("");
        return foldSmallCaps(noPua).trim();
    }

    private static String foldSmallCaps(String text) {
        StringBuilder sb = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char mapped = switch (c) {
                case '\u1d00' -> 'a';
                case '\u0299' -> 'b';
                case '\u1d04' -> 'c';
                case '\u1d05' -> 'd';
                case '\u1d07' -> 'e';
                case '\ua730' -> 'f';
                case '\u0262' -> 'g';
                case '\u029c' -> 'h';
                case '\u026a' -> 'i';
                case '\u1d0a' -> 'j';
                case '\u1d0b' -> 'k';
                case '\u029f' -> 'l';
                case '\u1d0d' -> 'm';
                case '\u0274' -> 'n';
                case '\u1d0f' -> 'o';
                case '\u1d18' -> 'p';
                case '\u0280' -> 'r';
                case '\ua731', '\u0455' -> 's';
                case '\u1d1b' -> 't';
                case '\u1d1c' -> 'u';
                case '\u1d20' -> 'v';
                case '\u1d21' -> 'w';
                case '\u028f' -> 'y';
                case '\u1d22' -> 'z';
                default -> c;
            };
            if (mapped != c && sb == null) {
                sb = new StringBuilder(text.length());
                sb.append(text, 0, i);
            }
            if (sb != null) {
                sb.append(mapped);
            }
        }
        return sb != null ? sb.toString() : text;
    }

    private void triggerBlockedFeedback(Minecraft client) {
        long now = System.currentTimeMillis();
        if (config.showWarningMessage) {
            this.warningBannerUntilMs = now + BANNER_DURATION_MS;
        }
        if (now - this.lastAlertTimeMs < ALERT_COOLDOWN_MS) {
            return;
        }
        this.lastAlertTimeMs = now;

        if (config.playAlertSound) {
            client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.VILLAGER_NO, 1.0f, 1.0f));
        }
        if (config.showWarningMessage && client.player != null) {
            Component warning = Component.literal("[Mixer] ").withStyle(ChatFormatting.GOLD)
                    .append(Component.literal("Trade dicegah: Item utama sudah berstatus Blessed!").withStyle(ChatFormatting.RED));
            client.player.sendOverlayMessage(warning);
            client.player.sendSystemMessage(warning);
        }
    }

    private void renderBlockedBanner(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tickDelta) {
        long now = System.currentTimeMillis();
        if (!isEnabled() || !config.showWarningMessage || now >= this.warningBannerUntilMs) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        Component text = Component.literal("\u26a0 Trade dicegah: Item utama sudah berstatus Blessed!")
                .withStyle(ChatFormatting.RED);
        int textWidth = client.font.width(text);
        int padX = 8;
        int padY = 5;
        int boxWidth = textWidth + padX * 2;
        int boxHeight = client.font.lineHeight + padY * 2;
        int x = Math.max(4, (screen.width - boxWidth) / 2);
        int y = 10;

        graphics.nextStratum();
        graphics.fill(x, y, x + boxWidth, y + boxHeight, 0xEB2A0808);
        graphics.outline(x, y, boxWidth, boxHeight, 0xFFFF5555);
        graphics.text(client.font, text, x + padX, y + padY, 0xFFFFFFFF, true);
    }
}
