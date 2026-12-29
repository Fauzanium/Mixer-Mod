package me.fauzanium.mixer.core;

import me.fauzanium.mixer.Mixer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import org.mixer.autoattack.AutoAttackFeature;
import org.mixer.autoattack.config.AutoAttackConfig;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Prevents automated and premature server commands from firing immediately after joining
 * or logging into a server (which causes profile-sync / anti-spam disconnects).
 *
 * <p>Authentication commands ({@code /login}, {@code /l}, {@code /register}, {@code /reg}, etc.)
 * are always allowed immediately and reset the post-login settle delay. Any manual gameplay
 * command typed during the post-join/login cooldown is safely queued and auto-sent once the
 * delay finishes.
 */
public final class ServerJoinCommandGuard {
    public static final int DEFAULT_DELAY_SECONDS = 5;
    private static final long DIMENSION_SWITCH_AUTO_DELAY_MS = 2000L;
    private static final long MAX_AUTH_WAIT_MS = 90_000L;

    private static final Set<String> IMMEDIATE_AUTH_COMMANDS = Set.of(
            "login", "l", "log",
            "register", "reg",
            "changepassword", "changepass", "cp",
            "pin", "2fa", "totp", "auth", "verify", "captcha", "email"
    );

    private static final Pattern AUTH_PROMPT_PATTERN = Pattern.compile(
            "(?i).*(?:/login\\b|/register\\b|\\bsilahkan\\s+login\\b|\\bplease\\s+(?:log\\s*in|register)\\b).*"
    );

    private static ClientPacketListener trackedConnection;
    private static ClientLevel trackedLevel;
    private static volatile long joinOrLoginReadyAtMs = 0L;
    private static volatile long automatedReadyAtMs = 0L;
    private static volatile boolean awaitingAuthPromptLogin = false;
    private static volatile long authPromptDetectedAtMs = 0L;

    private static String queuedManualCommand = null;
    private static boolean dispatchingQueuedCommand = false;

    private ServerJoinCommandGuard() {
    }

    /**
     * Registers command interception and tick flushing. Must be called before features that
     * intercept {@link ClientSendMessageEvents#ALLOW_COMMAND} (such as Vault Overview).
     */
    public static void register() {
        ClientSendMessageEvents.ALLOW_COMMAND.register(ServerJoinCommandGuard::onAllowCommand);
        ClientTickEvents.END_CLIENT_TICK.register(ServerJoinCommandGuard::onEndClientTick);
    }

    /**
     * Called when {@code ClientboundLoginPacket} arrives (initial server join or proxy sub-server transfer).
     */
    public static void onServerJoinOrTransfer() {
        long now = System.currentTimeMillis();
        long delayMs = getConfiguredDelayMs();
        joinOrLoginReadyAtMs = now + delayMs;
        automatedReadyAtMs = now + delayMs;
        awaitingAuthPromptLogin = false;
        authPromptDetectedAtMs = 0L;
        queuedManualCommand = null;
        Mixer.LOGGER.debug("[CommandGuard] Server join/transfer detected; delaying commands for {} ms", delayMs);
    }

    /**
     * Inspects incoming system chat messages to detect {@code /login} or {@code /register} prompts,
     * keeping automated commands (like Auto {@code /feed}) paused until the player logs in.
     */
    public static void onSystemChatMessage(Component content) {
        if (content == null) {
            return;
        }
        String stripped = ChatFormatting.stripFormatting(content.getString());
        if (stripped == null || stripped.isBlank()) {
            return;
        }
        if (AUTH_PROMPT_PATTERN.matcher(stripped).matches()) {
            awaitingAuthPromptLogin = true;
            authPromptDetectedAtMs = System.currentTimeMillis();
        }
    }

    /**
     * Called when any command packet is about to be sent on the network connection.
     * Never logs or stores command arguments (so passwords in {@code /login} are never touched).
     */
    public static void onOutgoingCommandSent(String command) {
        if (isAuthCommand(command)) {
            long now = System.currentTimeMillis();
            long delayMs = getConfiguredDelayMs();
            awaitingAuthPromptLogin = false;
            authPromptDetectedAtMs = 0L;
            joinOrLoginReadyAtMs = now + delayMs;
            automatedReadyAtMs = now + delayMs;
            Mixer.LOGGER.debug("[CommandGuard] Auth command sent; post-login command delay set to {} ms", delayMs);
        }
    }

    /**
     * Returns {@code true} when automated background commands (like Auto {@code /feed}) may safely run.
     */
    public static boolean canSendAutomatedCommands(Minecraft client) {
        if (client == null || client.player == null || client.level == null || client.getConnection() == null) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (awaitingAuthPromptLogin) {
            if (now - authPromptDetectedAtMs < MAX_AUTH_WAIT_MS) {
                return false;
            }
            awaitingAuthPromptLogin = false;
        }
        return now >= joinOrLoginReadyAtMs && now >= automatedReadyAtMs;
    }

    /**
     * Returns remaining post-join / post-login cooldown in milliseconds (0 if ready).
     */
    public static long getRemainingJoinOrLoginDelayMs() {
        long rem = joinOrLoginReadyAtMs - System.currentTimeMillis();
        return Math.max(0L, rem);
    }

    /**
     * Returns remaining post-join / post-login cooldown in client ticks (rounded up).
     */
    public static int getRemainingJoinOrLoginDelayTicks() {
        long remMs = getRemainingJoinOrLoginDelayMs();
        if (remMs <= 0L) {
            return 0;
        }
        return (int) Math.ceil(remMs / 50.0);
    }

    public static boolean isAuthCommand(String rawCommand) {
        String root = extractCommandRoot(rawCommand);
        return !root.isEmpty() && IMMEDIATE_AUTH_COMMANDS.contains(root);
    }

    private static String extractCommandRoot(String rawCommand) {
        if (rawCommand == null) {
            return "";
        }
        String trimmed = rawCommand.trim();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        if (trimmed.isEmpty()) {
            return "";
        }
        int spaceIdx = trimmed.indexOf(' ');
        String root = spaceIdx >= 0 ? trimmed.substring(0, spaceIdx) : trimmed;
        int colonIdx = root.indexOf(':');
        if (colonIdx >= 0 && colonIdx < root.length() - 1) {
            root = root.substring(colonIdx + 1);
        }
        return root.toLowerCase(Locale.ROOT);
    }

    private static boolean onAllowCommand(String command) {
        if (dispatchingQueuedCommand) {
            return true;
        }
        if (isAuthCommand(command)) {
            onOutgoingCommandSent(command);
            return true;
        }

        long remMs = getRemainingJoinOrLoginDelayMs();
        if (remMs <= 0L) {
            return true;
        }

        queuedManualCommand = command;
        Minecraft client = Minecraft.getInstance();
        if (client.player != null) {
            String root = extractCommandRoot(command);
            String secText = String.format(Locale.ROOT, "%.1fs", remMs / 1000.0);
            client.player.sendOverlayMessage(
                    Component.literal("[Mixer] ").withStyle(ChatFormatting.GOLD)
                            .append(Component.literal("Delaying /" + root + " for " + secText + " after join/login to prevent disconnect...")
                                    .withStyle(ChatFormatting.YELLOW))
            );
        }
        return false;
    }

    private static void onEndClientTick(Minecraft client) {
        ClientPacketListener connection = client.getConnection();
        ClientLevel level = client.level;

        if (connection == null || client.player == null || level == null) {
            trackedConnection = null;
            trackedLevel = null;
            awaitingAuthPromptLogin = false;
            queuedManualCommand = null;
            return;
        }

        long now = System.currentTimeMillis();
        if (connection != trackedConnection) {
            trackedConnection = connection;
            trackedLevel = level;
            long delayMs = getConfiguredDelayMs();
            joinOrLoginReadyAtMs = Math.max(joinOrLoginReadyAtMs, now + delayMs);
            automatedReadyAtMs = Math.max(automatedReadyAtMs, now + delayMs);
        } else if (level != trackedLevel) {
            trackedLevel = level;
            // Gentle 2s settle delay for automated background commands (e.g. /feed) after dimension teleport
            automatedReadyAtMs = Math.max(automatedReadyAtMs, now + DIMENSION_SWITCH_AUTO_DELAY_MS);
        }

        if (queuedManualCommand != null && now >= joinOrLoginReadyAtMs) {
            String toSend = queuedManualCommand;
            queuedManualCommand = null;
            dispatchingQueuedCommand = true;
            try {
                // Re-send through player.connection.sendUnsignedCommand / sendCommand?
                // Wait: connection.sendCommand bypasses ClientSendMessageEvents, so check VaultOverview intercept first!
                if (!tryDispatchToClientInterceptors(toSend)) {
                    connection.sendCommand(toSend);
                }
            } finally {
                dispatchingQueuedCommand = false;
            }
        }
    }

    private static boolean tryDispatchToClientInterceptors(String command) {
        // Allow VaultOverviewFeature to handle delayed "/pv" commands cleanly just like ALLOW_COMMAND
        return me.fauzanium.mixer.vaultoverview.VaultOverviewFeature.getInstance().tryInterceptPvCommand(command);
    }

    private static long getConfiguredDelayMs() {
        AutoAttackFeature aa = AutoAttackFeature.getInstance();
        AutoAttackConfig cfg = aa != null ? aa.getConfig() : null;
        int secs = cfg != null ? cfg.postJoinCommandDelaySeconds : DEFAULT_DELAY_SECONDS;
        return Math.max(0L, secs) * 1000L;
    }
}
