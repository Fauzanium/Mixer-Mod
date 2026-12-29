package me.fauzanium.mixer.vaultoverview;

import me.fauzanium.mixer.Mixer;
import me.fauzanium.mixer.config.ModConfig;
import me.fauzanium.mixer.core.Feature;
import me.fauzanium.mixer.core.ServerJoinCommandGuard;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Vault Overview feature: silent page loading (VO-US-002 prototype) and overview management.
 */
public final class VaultOverviewFeature implements Feature {
    public static final String ID = "vault_overview";
    private static final Pattern VAULT_TITLE_PATTERN = Pattern.compile("^Vault #(\\d+)$");
    private static final Pattern PV_COMMAND_PATTERN = Pattern.compile("^pv(?:\\s+(\\d+))?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SPC_PV_ECHO_PATTERN = Pattern.compile("^\\[SPC Vaults\\]:\\s*/pv\\s+\\d+.*$");
    private static final String SPC_NO_PERMISSION = "[SPC Vaults]: You don't have permission for that!";
    private static final Map<String, Integer> RANK_VAULT_LIMITS = Map.ofEntries(
            Map.entry("Pemain", 1),
            Map.entry("Adventurer", 1),
            Map.entry("FFF", 2),
            Map.entry("Master", 3),
            Map.entry("Captain", 4),
            Map.entry("Duelist", 5),
            Map.entry("Admiral", 6),
            Map.entry("Producer", 7),
            Map.entry("NEET", 8),
            Map.entry("NoLife", 9),
            Map.entry("Tenshi", 10),
            Map.entry("Bangsawan", 20),
            Map.entry("BloodOrb", 30),
            Map.entry("Silhouette", 40),
            Map.entry("CEO", 50),
            Map.entry("CustomRank", 50)
    );
    private static final VaultOverviewFeature INSTANCE = new VaultOverviewFeature();

    private VaultOverviewConfig config;
    private final OverviewState state = new OverviewState();
    private final NavigableMap<Integer, Page> pages = new TreeMap<>();
    private VaultCache cache;
    private int pendingContainerId = -1;
    private Integer abandonedPage;
    private long abandonedAtMillis;
    private int pendingDelayTicks;
    private boolean pendingOpenOverview;
    private Integer pendingOpenPage;
    private boolean sendingInternalCommand;

    private VaultOverviewFeature() {
    }

    public static VaultOverviewFeature getInstance() {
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
        config = ModConfig.getSection(ID, VaultOverviewConfig.class, VaultOverviewConfig::new);
        config.sanitize();
        ModConfig.setSection(ID, config);
        state.visiblePageCount = config.initialPageCount;

        ClientSendMessageEvents.ALLOW_COMMAND.register(command -> {
            if (sendingInternalCommand || !isEnabled()) {
                return true;
            }
            return !tryInterceptPvCommand(command);
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!isEnabled()) {
                pendingOpenOverview = false;
                pendingOpenPage = null;
                return;
            }
            if (client.player == null || client.level == null || client.getConnection() == null) {
                pendingOpenOverview = false;
                pendingOpenPage = null;
                if (cache != null) {
                    cache = null;
                }
                if (state.overviewOpen || state.pending != null || state.livePage != null || !pages.isEmpty()) {
                    state.reset();
                    pages.clear();
                    pendingContainerId = -1;
                    pendingDelayTicks = 0;
                    abandonedPage = null;
                }
                return;
            }
            if (cache == null) {
                String serverAddr = client.getCurrentServer() != null ? client.getCurrentServer().ip : "singleplayer";
                CacheKey key = new CacheKey(serverAddr, client.getUser().getProfileId());
                cache = new VaultCache(key);
                cache.loadAsync(client.level.registryAccess(), pages);
            }
            if (state.livePage != null && client.player.containerMenu.containerId == state.liveContainerId) {
                syncLivePageFromMenu(client.player.containerMenu);
            }
            cache.flushIfNeeded(client.level.registryAccess(), pages, false);
            if (pendingOpenOverview) {
                pendingOpenOverview = false;
                Integer targetPage = pendingOpenPage;
                pendingOpenPage = null;
                openOverview(client, targetPage);
            }
            if (state.pending != null) {
                if (pendingDelayTicks > 0) {
                    pendingDelayTicks--;
                    if (pendingDelayTicks == 0) {
                        long now = System.currentTimeMillis();
                        state.pending = new PendingRequest(state.pending.pageNumber(), now);
                        state.lastCommandSentAtMillis = now;
                        sendPvCommand(client.getConnection(), state.pending.pageNumber());
                    }
                    return;
                }
                long elapsed = System.currentTimeMillis() - state.pending.sentAtMillis();
                if (elapsed >= config.timeoutMillis) {
                    int timedOutPage = state.pending.pageNumber();
                    Mixer.LOGGER.debug("[VaultOverview] Timeout page={} at={}", timedOutPage, System.currentTimeMillis());
                    Page page = getOrCreatePage(timedOutPage);
                    page.state = PageState.FAILED;
                    if (pendingContainerId != -1) {
                        client.getConnection().send(new ServerboundContainerClosePacket(pendingContainerId));
                        if (client.player.containerMenu.containerId == pendingContainerId) {
                            client.player.containerMenu = client.player.inventoryMenu;
                        }
                        if (state.livePage != null) {
                            getOrCreatePage(state.livePage).state = PageState.CACHED;
                            state.livePage = null;
                            state.liveContainerId = -1;
                        }
                    } else {
                        abandonedPage = timedOutPage;
                        abandonedAtMillis = System.currentTimeMillis();
                    }
                    clearPending();
                }
            }
        });
    }

    @Override
    public void buildConfig(ConfigBuilder builder) {
        ConfigCategory category = builder.getOrCreateCategory(Component.translatable("mixer.config.category.vault_overview"));
        ConfigEntryBuilder entryBuilder = builder.entryBuilder();

        category.addEntry(entryBuilder.startBooleanToggle(
                        Component.translatable("mixer.config.vault_overview.enabled"),
                        config.enabled)
                .setDefaultValue(true)
                .setSaveConsumer(val -> {
                    config.enabled = val;
                    saveConfig();
                })
                .build());
    }

    private void saveConfig() {
        config.sanitize();
        ModConfig.setSection(ID, config);
    }

    public boolean tryInterceptPvCommand(String command) {
        if (!isEnabled() || command == null) {
            return false;
        }
        Matcher matcher = PV_COMMAND_PATTERN.matcher(command.trim());
        if (!matcher.matches()) {
            return false;
        }
        String numStr = matcher.group(1);
        if (numStr == null) {
            pendingOpenOverview = true;
            pendingOpenPage = null;
            return true;
        }
        try {
            int pageNum = Integer.parseInt(numStr);
            if (pageNum >= 1 && pageNum <= getAvailablePageCount()) {
                pendingOpenOverview = true;
                pendingOpenPage = pageNum;
                return true;
            }
        } catch (NumberFormatException ignored) {
        }
        return false;
    }

    public void openOverview(Minecraft client, Integer targetPage) {
        state.overviewOpen = true;
        int availablePages = getAvailablePageCount();
        state.visiblePageCount = Math.min(state.visiblePageCount, availablePages);
        if (targetPage != null && targetPage > state.visiblePageCount && targetPage <= availablePages) {
            state.visiblePageCount = targetPage;
        }
        VaultOverviewScreen screen = new VaultOverviewScreen(targetPage);
        client.setScreenAndShow(screen);
        if (targetPage != null) {
            requestPage(targetPage);
        }
    }

    /**
     * Suppresses {@code [SPC Vaults]: /pv <number>} chat echoes while the overview is active.
     */
    public boolean handleSystemChat(Component content) {
        if (!isEnabled() || (!state.overviewOpen && state.pending == null) || content == null) {
            return false;
        }
        String stripped = ChatFormatting.stripFormatting(content.getString());
        if (stripped == null) {
            return false;
        }
        String trimmed = stripped.trim();
        if (state.pending != null) {
            Mixer.LOGGER.debug("[VaultOverview] SystemChat while pending={} at={}",
                    state.pending.pageNumber(), System.currentTimeMillis());
        }
        if (trimmed.equals(SPC_NO_PERMISSION) && state.pending != null) {
            Page page = getOrCreatePage(state.pending.pageNumber());
            page.state = PageState.LOCKED;
            clearPending();
            return true;
        }
        return SPC_PV_ECHO_PATTERN.matcher(trimmed).matches();
    }
    public boolean isCurrentCache(VaultCache other) {
        return this.cache == other;
    }

    private void clearPending() {
        state.pending = null;
        pendingContainerId = -1;
        pendingDelayTicks = 0;
    }

    public Page getOrCreatePage(int number) {
        return pages.computeIfAbsent(number, Page::new);
    }

    public OverviewState getState() {
        return state;
    }

    public VaultOverviewConfig getConfig() {
        return config;
    }

    public int getAvailablePageCount() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) {
            return 1;
        }

        String rank = findRank(client.player.getTeam() == null
                ? ""
                : client.player.getTeam().getPlayerPrefix().getString());
        if (client.getConnection() != null) {
            var playerInfo = client.getConnection().getPlayerInfo(client.player.getUUID());
            if (playerInfo != null && playerInfo.getTabListDisplayName() != null) {
                String tabListRank = findRank(playerInfo.getTabListDisplayName().getString());
                if (!tabListRank.isEmpty()) {
                    rank = tabListRank;
                }
            }
        }

        int rankLimit = RANK_VAULT_LIMITS.getOrDefault(rank, config.maxPageCount);
        return Math.min(config.maxPageCount, rankLimit);
    }

    private String findRank(String formattedText) {
        String rawText = ChatFormatting.stripFormatting(formattedText);
        if (rawText == null) {
            return "";
        }
        String normalizedText = rawText.toLowerCase(Locale.ROOT);
        for (String rank : RANK_VAULT_LIMITS.keySet()) {
            String normalizedRank = rank.toLowerCase(Locale.ROOT);
            int index = normalizedText.indexOf(normalizedRank);
            while (index >= 0) {
                int end = index + normalizedRank.length();
                if ((index == 0 || !Character.isLetterOrDigit(normalizedText.charAt(index - 1)))
                        && (end == normalizedText.length() || !Character.isLetterOrDigit(normalizedText.charAt(end)))) {
                    return rank;
                }
                index = normalizedText.indexOf(normalizedRank, index + 1);
            }
        }
        return "";
    }

    /**
     * Sends {@code /pv <pageNumber>} silently if no request is pending and cooldown has elapsed.
     */
    public boolean requestPage(int pageNumber) {
        Minecraft client = Minecraft.getInstance();
        if (!isEnabled() || client.player == null || client.getConnection() == null
                || pageNumber < 1 || pageNumber > getAvailablePageCount()) {
            return false;
        }
        if (state.pending != null) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - state.lastCommandSentAtMillis < config.commandDelayMillis) {
            return false;
        }

        boolean closedLive = false;
        if (state.liveContainerId != -1) {
            if (client.player.containerMenu.containerId == state.liveContainerId) {
                syncLivePageFromMenu(client.player.containerMenu);
                Mixer.LOGGER.info("[VaultOverview] Close sent containerId={} at={}", state.liveContainerId, System.currentTimeMillis());
                client.getConnection().send(new ServerboundContainerClosePacket(state.liveContainerId));
                client.player.containerMenu = client.player.inventoryMenu;
                closedLive = true;
            }
            if (state.livePage != null) {
                getOrCreatePage(state.livePage).state = PageState.CACHED;
            }
            state.livePage = null;
            state.liveContainerId = -1;
        }

        Page page = getOrCreatePage(pageNumber);
        page.state = PageState.LOADING;
        state.pending = new PendingRequest(pageNumber, now);
        pendingContainerId = -1;

        int guardDelayTicks = ServerJoinCommandGuard.getRemainingJoinOrLoginDelayTicks();
        int totalDelayTicks = Math.max(closedLive ? 4 : 0, guardDelayTicks);
        if (totalDelayTicks > 0) {
            pendingDelayTicks = totalDelayTicks;
        } else {
            state.lastCommandSentAtMillis = now;
            sendPvCommand(client.getConnection(), pageNumber);
        }
        return true;
    }

    private void sendPvCommand(ClientPacketListener connection, int pageNumber) {
        Mixer.LOGGER.debug("[VaultOverview] Sending /pv {} at={}", pageNumber, System.currentTimeMillis());
        sendingInternalCommand = true;
        try {
            connection.sendCommand("pv " + pageNumber);
        } finally {
            sendingInternalCommand = false;
        }
    }

    /**
     * Intercepts {@link ClientboundOpenScreenPacket} to suppress the vanilla vault screen.
     *
     * @return {@code true} if the packet was handled and vanilla screen opening should be cancelled
     */
    public boolean onOpenScreen(ClientboundOpenScreenPacket packet) {
        if (!isEnabled()) {
            return false;
        }
        if (state.overviewOpen || state.pending != null) {
            Mixer.LOGGER.debug("[VaultOverview] OpenScreen title='{}' containerId={} pending={} at={}",
                    packet.getTitle().getString(), packet.getContainerId(), state.pending, System.currentTimeMillis());
        }
        String title = ChatFormatting.stripFormatting(packet.getTitle().getString());
        if (title == null) {
            return false;
        }
        Matcher matcher = VAULT_TITLE_PATTERN.matcher(title.trim());
        if (!matcher.matches()) {
            return false;
        }

        int openedNumber;
        try {
            openedNumber = Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException e) {
            return false;
        }

        if (!state.overviewOpen || state.pending == null || state.pending.pageNumber() != openedNumber) {
            if (abandonedPage != null && abandonedPage == openedNumber
                    && System.currentTimeMillis() - abandonedAtMillis < 10_000L) {
                abandonedPage = null;
                if (state.overviewOpen && state.pending == null) {
                    state.pending = new PendingRequest(openedNumber, System.currentTimeMillis());
                    pendingContainerId = packet.getContainerId();
                    Minecraft client = Minecraft.getInstance();
                    if (client.player != null) {
                        client.player.containerMenu = createChestMenu(packet.getType(), pendingContainerId, client.player);
                    }
                    return true;
                }
                ClientPacketListener connection = Minecraft.getInstance().getConnection();
                if (connection != null) {
                    connection.send(new ServerboundContainerClosePacket(packet.getContainerId()));
                }
                return true;
            }
            return false;
        }

        abandonedPage = null;
        pendingContainerId = packet.getContainerId();
        Minecraft client = Minecraft.getInstance();
        if (client.player != null) {
            client.player.containerMenu = createChestMenu(packet.getType(), pendingContainerId, client.player);
        }
        return true;
    }

    private ChestMenu createChestMenu(MenuType<?> type, int containerId, net.minecraft.client.player.LocalPlayer player) {
        if (type == MenuType.GENERIC_9x1) return ChestMenu.oneRow(containerId, player.getInventory());
        if (type == MenuType.GENERIC_9x2) return ChestMenu.twoRows(containerId, player.getInventory());
        if (type == MenuType.GENERIC_9x3) return ChestMenu.threeRows(containerId, player.getInventory());
        if (type == MenuType.GENERIC_9x4) return ChestMenu.fourRows(containerId, player.getInventory());
        if (type == MenuType.GENERIC_9x5) return ChestMenu.fiveRows(containerId, player.getInventory());
        return ChestMenu.sixRows(containerId, player.getInventory());
    }

    /**
     * Syncs {@link ClientboundContainerSetContentPacket} to the live page without cancelling vanilla menu updates.
     */
    public boolean onContainerSetContent(ClientboundContainerSetContentPacket packet) {
        if (!isEnabled()) {
            return false;
        }
        int containerId = packet.containerId();
        if (state.overviewOpen || state.pending != null) {
            Mixer.LOGGER.debug("[VaultOverview] ContainerContent containerId={} pendingContainerId={} items={} at={}",
                    containerId, pendingContainerId, packet.items().size(), System.currentTimeMillis());
        }
        if (state.pending != null && containerId == pendingContainerId) {
            if (state.livePage != null && state.livePage != state.pending.pageNumber()) {
                Page prev = getOrCreatePage(state.livePage);
                prev.state = PageState.CACHED;
            }

            Page page = getOrCreatePage(state.pending.pageNumber());
            List<ItemStack> allItems = packet.items();
            int containerSlots = Math.max(0, allItems.size() - 36);
            page.rows = Math.clamp(containerSlots / 9, 1, 6);
            page.items = new ArrayList<>(allItems.subList(0, Math.min(containerSlots, allItems.size())));
            page.state = PageState.LIVE;
            page.lastUpdated = Instant.now();

            state.livePage = page.number;
            state.liveContainerId = containerId;
            clearPending();
            if (cache != null) {
                cache.markDirty();
            }
            return false;
        }

        if (state.livePage != null && containerId == state.liveContainerId) {
            Page page = getOrCreatePage(state.livePage);
            List<ItemStack> allItems = packet.items();
            int containerSlots = Math.min(page.rows * 9, allItems.size());
            page.items = new ArrayList<>(allItems.subList(0, containerSlots));
            page.lastUpdated = Instant.now();
            if (cache != null) {
                cache.markDirty();
            }
        }

        return false;
    }

    /**
     * Syncs {@link ClientboundContainerSetSlotPacket} to the live page without cancelling vanilla menu updates.
     */
    public boolean onContainerSetSlot(ClientboundContainerSetSlotPacket packet) {
        if (!isEnabled() || state.livePage == null || packet.getContainerId() != state.liveContainerId) {
            return false;
        }
        Page page = getOrCreatePage(state.livePage);
        int slot = packet.getSlot();
        if (slot >= 0 && slot < page.items.size()) {
            page.items.set(slot, packet.getItem().copy());
            page.lastUpdated = Instant.now();
            if (cache != null) {
                cache.markDirty();
            }
        }
        return false;
    }

    /**
     * Handles server-initiated container close for the live vault.
     */
    public void onContainerClose(ClientboundContainerClosePacket packet) {
        if (!isEnabled()) {
            return;
        }
        if (packet.getContainerId() == state.liveContainerId && state.livePage != null) {
            Page page = getOrCreatePage(state.livePage);
            page.state = PageState.CACHED;
            state.livePage = null;
            state.liveContainerId = -1;
        }
    }

    /**
     * Sends a container click for the live vault or player inventory.
     */
    public void clickSlot(int slotIndex, int button, boolean shift) {
        clickSlot(slotIndex, button, shift ? ContainerInput.QUICK_MOVE : ContainerInput.PICKUP);
    }

    /**
     * Sends a container click with an explicit {@link ContainerInput}.
     */
    public void clickSlot(int slotIndex, int button, ContainerInput input) {
        Minecraft client = Minecraft.getInstance();
        if (!isEnabled() || client.player == null || client.gameMode == null || state.liveContainerId == -1) {
            return;
        }
        client.gameMode.handleContainerInput(state.liveContainerId, slotIndex, button, input, client.player);
        if (cache != null) {
            cache.markDirty();
        }
    }

    /**
     * Returns whether the player's cursor currently holds an item.
     */
    public boolean isHoldingItem() {
        Minecraft client = Minecraft.getInstance();
        return client.player != null && !client.player.containerMenu.getCarried().isEmpty();
    }

    private void syncLivePageFromMenu(net.minecraft.world.inventory.AbstractContainerMenu menu) {
        if (state.livePage == null) {
            return;
        }
        Page page = getOrCreatePage(state.livePage);
        int containerSlots = page.rows * 9;
        List<ItemStack> updated = new ArrayList<>(containerSlots);
        for (int i = 0; i < containerSlots && i < menu.slots.size(); i++) {
            updated.add(menu.getSlot(i).getItem().copy());
        }
        boolean changed = updated.size() != page.items.size();
        for (int i = 0; !changed && i < updated.size(); i++) {
            changed = !ItemStack.matches(updated.get(i), page.items.get(i));
        }
        if (changed) {
            page.items = updated;
            page.lastUpdated = Instant.now();
            if (cache != null) {
                cache.markDirty();
            }
        }
    }

    /**
     * Closes the overview and notifies the server to close the live container.
     */
    public void closeOverview() {
        if (!state.overviewOpen && state.liveContainerId == -1 && state.pending == null) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (state.livePage != null && client.player != null && client.player.containerMenu.containerId == state.liveContainerId) {
            syncLivePageFromMenu(client.player.containerMenu);
        }
        if (state.pending != null && pendingDelayTicks == 0) {
            abandonedPage = state.pending.pageNumber();
            abandonedAtMillis = System.currentTimeMillis();
        }
        if (client.player != null) {
            int activeId = client.player.containerMenu.containerId;
            int idToClose = -1;
            if (state.liveContainerId != -1 && activeId == state.liveContainerId) {
                idToClose = state.liveContainerId;
            } else if (pendingContainerId != -1 && activeId == pendingContainerId) {
                idToClose = pendingContainerId;
            }
            if (idToClose != -1) {
                ClientPacketListener connection = client.getConnection();
                if (connection != null) {
                    connection.send(new ServerboundContainerClosePacket(idToClose));
                }
                client.player.containerMenu = client.player.inventoryMenu;
            }
        }
        if (state.livePage != null) {
            getOrCreatePage(state.livePage).state = PageState.CACHED;
        }
        state.livePage = null;
        state.liveContainerId = -1;
        state.overviewOpen = false;
        clearPending();
        if (cache != null && client.level != null) {
            cache.flushIfNeeded(client.level.registryAccess(), pages, true);
        }
    }
}
