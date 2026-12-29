package org.mixer.autoattack.guard;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.mixer.autoattack.config.AutoAttackConfig;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

/**
 * Anti-AFK and macro guard active only in the {@code minecraft:dungeon} dimension while Auto-Attack is enabled.
 */
public final class AntiAfkMacroGuard {
    private static final long AFK_TIMEOUT_MS = 240000L;
    private static final long AFK_WARNING_MS = 210000L;
    private static final long ACTIVE_COMBAT_RECENCY_MS = 25000L;
    private static final Identifier DUNGEON_DIMENSION_ID = Identifier.fromNamespaceAndPath("minecraft", "dungeon");

    private final AutoAttackConfig config;
    private final Runnable onDisableAndSave;
    private ClientLevel trackedLevel = null;
    private boolean initializedTickState = false;
    private boolean warningShownForCurrentIdle = false;
    private long lastAnyVoluntaryActivityMs = 0L;
    private long lastNonJumpActivityMs = 0L;
    private long lastRichGameplayActivityMs = 0L;
    private final Deque<Long> autoAttackMobStrikeTimes = new ArrayDeque<>();
    private float prevYaw = 0.0f;
    private float prevPitch = 0.0f;
    private int prevSelectedSlot = -1;
    private boolean wasJumpDown = false;
    private int activeMoveDir = 0;
    private long activeMoveStartMs = 0L;
    private double activeMoveStartX = 0.0;
    private double activeMoveStartZ = 0.0;
    private double cameraRotAccumDuringMove = 0.0;
    private final List<Long> jumpTimestamps = new ArrayList<>();
    private final List<MovementPress> movementHistory = new ArrayList<>();
    private float prevAngularSpeed = 0.0f;
    private boolean wasFastCursorFlick = false;
    private float flickPeakSpeed = 0.0f;
    private double roboticSnapScore = 0.0;
    private final List<AimWaypoint> recentAimWaypoints = new ArrayList<>();
    private final Deque<Boolean> recentZeroPitchHorizontalTicks = new ArrayDeque<>();
    private final Deque<Boolean> recentConstantSpeedTicks = new ArrayDeque<>();
    private double anchorCheckX = 0.0;
    private double anchorCheckZ = 0.0;
    private long anchorCheckResetMs = 0L;

    public AntiAfkMacroGuard(AutoAttackConfig config, Runnable onDisableAndSave) {
        this.config = config;
        this.onDisableAndSave = onDisableAndSave;
    }

    public boolean isInDungeonWorld(Minecraft client) {
        if (client == null || client.level == null) {
            return false;
        }
        Identifier currentDim = client.level.dimension().identifier();
        return DUNGEON_DIMENSION_ID.equals(currentDim);
    }

    public void resetAll(long now) {
        this.initializedTickState = false;
        this.warningShownForCurrentIdle = false;
        this.lastAnyVoluntaryActivityMs = now;
        this.lastNonJumpActivityMs = now;
        this.lastRichGameplayActivityMs = now;
        this.autoAttackMobStrikeTimes.clear();
        this.jumpTimestamps.clear();
        this.movementHistory.clear();
        this.recentAimWaypoints.clear();
        this.recentZeroPitchHorizontalTicks.clear();
        this.recentConstantSpeedTicks.clear();
        this.activeMoveDir = 0;
        this.prevAngularSpeed = 0.0f;
        this.wasFastCursorFlick = false;
        this.roboticSnapScore = 0.0;
        this.anchorCheckResetMs = now;
    }

    public void onManualChatOrCommand() {
        if (!this.isInDungeonWorld(Minecraft.getInstance())) {
            return;
        }
        this.markRichHumanActivity(System.currentTimeMillis());
    }

    public void recordAutoAttackMobStrike(Entity targetMob) {
        if (!this.config.enabled || !this.isInDungeonWorld(Minecraft.getInstance())) {
            return;
        }
        long now = System.currentTimeMillis();
        this.autoAttackMobStrikeTimes.addLast(now);
        while (!this.autoAttackMobStrikeTimes.isEmpty() && now - this.autoAttackMobStrikeTimes.peekFirst() > 270000L) {
            this.autoAttackMobStrikeTimes.removeFirst();
        }
    }

    private void markRichHumanActivity(long now) {
        this.lastAnyVoluntaryActivityMs = now;
        this.lastNonJumpActivityMs = now;
        this.lastRichGameplayActivityMs = now;
        this.warningShownForCurrentIdle = false;
        this.movementHistory.clear();
        if (this.jumpTimestamps.size() > 2) {
            this.jumpTimestamps.clear();
        }
    }

    public void tick(Minecraft client, Entity currentAimedMob) {
        LocalPlayer player = client.player;
        ClientLevel level = client.level;
        long now = System.currentTimeMillis();
        if (player == null || level == null || !player.isAlive()) {
            this.trackedLevel = level;
            this.resetAll(now);
            return;
        }
        if (level != this.trackedLevel) {
            this.trackedLevel = level;
            this.resetAll(now);
        }
        if (!this.isInDungeonWorld(client) || !this.config.enabled) {
            this.resetAll(now);
            return;
        }
        if (!this.initializedTickState) {
            this.initializedTickState = true;
            this.prevYaw = player.getYRot();
            this.prevPitch = player.getXRot();
            this.prevSelectedSlot = player.getInventory().getSelectedSlot();
            this.anchorCheckX = player.getX();
            this.anchorCheckZ = player.getZ();
            this.anchorCheckResetMs = now;
            this.lastAnyVoluntaryActivityMs = now;
            this.lastNonJumpActivityMs = now;
            this.lastRichGameplayActivityMs = now;
            return;
        }

        Options options = client.options;
        Screen activeScreen = client.gui.screen();
        float curYaw = player.getYRot();
        float curPitch = player.getXRot();
        float dYaw = Mth.wrapDegrees(curYaw - this.prevYaw);
        float dPitch = curPitch - this.prevPitch;
        float angularSpeed = (float) Math.hypot(dYaw, dPitch);
        this.prevYaw = curYaw;
        this.prevPitch = curPitch;

        boolean cursorMoved = angularSpeed > 0.03f;
        if (cursorMoved) {
            this.lastAnyVoluntaryActivityMs = now;
            this.warningShownForCurrentIdle = false;
            if (angularSpeed > 1.5f) {
                this.lastNonJumpActivityMs = now;
            }
            this.cameraRotAccumDuringMove += angularSpeed;
        }

        int currentSlot = player.getInventory().getSelectedSlot();
        boolean slotChanged = currentSlot != this.prevSelectedSlot;
        this.prevSelectedSlot = currentSlot;
        boolean otherManualAction = activeScreen != null || slotChanged || options.keyUse.isDown() || options.keyDrop.isDown() || options.keySwapOffhand.isDown() || options.keyAttack.isDown();
        if (otherManualAction) {
            this.markRichHumanActivity(now);
        }
        if (options.keyShift.isDown() || options.keySprint.isDown()) {
            this.lastAnyVoluntaryActivityMs = now;
            this.lastNonJumpActivityMs = now;
            this.warningShownForCurrentIdle = false;
        }
        boolean jumpDown = options.keyJump.isDown();
        if (jumpDown) {
            this.lastAnyVoluntaryActivityMs = now;
            this.warningShownForCurrentIdle = false;
        }
        if (jumpDown && !this.wasJumpDown) {
            this.movementHistory.clear();
            this.recordJumpAndCheckMacro(client, now);
        }
        this.wasJumpDown = jumpDown;

        int moveDir = resolveSingleAxisMoveCode(options);
        if (options.keyUp.isDown() || options.keyDown.isDown() || options.keyLeft.isDown() || options.keyRight.isDown()) {
            this.lastAnyVoluntaryActivityMs = now;
            this.lastNonJumpActivityMs = now;
            this.warningShownForCurrentIdle = false;
        }
        this.trackMovementAndCheckMacro(client, player, moveDir, now);

        double distFromAnchor = Math.hypot(player.getX() - this.anchorCheckX, player.getZ() - this.anchorCheckZ);
        if (distFromAnchor > 4.5) {
            this.anchorCheckX = player.getX();
            this.anchorCheckZ = player.getZ();
            this.anchorCheckResetMs = now;
            this.lastRichGameplayActivityMs = now;
            this.movementHistory.clear();
            this.recentAimWaypoints.clear();
            this.recentZeroPitchHorizontalTicks.clear();
            this.recentConstantSpeedTicks.clear();
            this.roboticSnapScore = Math.max(0.0, this.roboticSnapScore - 2.0);
        }

        this.analyzeCursorForRoboticAim(client, player, currentAimedMob, curYaw, curPitch, dYaw, dPitch, angularSpeed, distFromAnchor, now);
        this.checkPureAfkFourMinuteTimeout(client, player, now);
        if (now - this.lastNonJumpActivityMs >= 245000L && !this.jumpTimestamps.isEmpty() && this.isContinuouslyHittingMobs(now, AFK_TIMEOUT_MS, 10)) {
            this.triggerTimeoutDisconnect(client, "Detected Anti-AFK macro pattern (jumping in place without other movement/cursor activity for over 4 minutes while Auto-Attack is hitting mobs).");
        }
    }

    private void checkPureAfkFourMinuteTimeout(Minecraft client, LocalPlayer player, long now) {
        long idleMs = now - this.lastAnyVoluntaryActivityMs;
        if (!this.warningShownForCurrentIdle && idleMs >= AFK_WARNING_MS && this.isContinuouslyHittingMobs(now, AFK_WARNING_MS, 8)) {
            this.warningShownForCurrentIdle = true;
            player.sendOverlayMessage(Component.literal("[Anti-AFK Warning] ").withStyle(ChatFormatting.RED)
                    .append(Component.literal("No activity for 3m 30s while Auto-Attack is active - disconnecting in 30s!").withStyle(ChatFormatting.YELLOW)));
        }
        if (idleMs >= AFK_TIMEOUT_MS && this.isContinuouslyHittingMobs(now, AFK_TIMEOUT_MS, 10)) {
            this.triggerTimeoutDisconnect(client, "No movement or activity for 4 minutes while Auto-Attack continuously hit mobs.");
        }
    }

    private void recordJumpAndCheckMacro(Minecraft client, long now) {
        this.jumpTimestamps.add(now);
        this.jumpTimestamps.removeIf(ts -> now - ts > 600000L);
        while (this.jumpTimestamps.size() > 10) {
            this.jumpTimestamps.removeFirst();
        }
        if (now - this.lastNonJumpActivityMs < ACTIVE_COMBAT_RECENCY_MS) {
            return;
        }
        if (!this.isContinuouslyHittingMobs(now, 60000L, 5)) {
            return;
        }
        int n = this.jumpTimestamps.size();
        if (n >= 3) {
            long dt1 = this.jumpTimestamps.get(n - 2) - this.jumpTimestamps.get(n - 3);
            long dt2 = this.jumpTimestamps.get(n - 1) - this.jumpTimestamps.get(n - 2);
            if (dt1 >= 15000L && dt1 <= 195000L && dt2 >= 15000L && dt2 <= 195000L) {
                double avg = (double) (dt1 + dt2) / 2.0;
                long diff = Math.abs(dt1 - dt2);
                long tolerance = Math.max(2000L, Math.round(avg * 0.06));
                if (diff <= tolerance && now - this.lastNonJumpActivityMs >= (long) (avg * 1.6)) {
                    long approxSec = Math.round(avg / 1000.0);
                    this.triggerTimeoutDisconnect(client, "Detected periodic jump macro (jumping consistently every ~" + approxSec + "s without real activity while Auto-Attack hits mobs).");
                    return;
                }
            }
        }
        if (n >= 5) {
            long[] intervals = new long[4];
            double sum = 0.0;
            for (int i = 0; i < 4; ++i) {
                intervals[i] = this.jumpTimestamps.get(n - 4 + i) - this.jumpTimestamps.get(n - 5 + i);
                sum += intervals[i];
            }
            double mean = sum / 4.0;
            if (mean >= 800.0 && mean < 15000.0) {
                double varSum = 0.0;
                for (long dt : intervals) {
                    varSum += ((double) dt - mean) * ((double) dt - mean);
                }
                double stdDev = Math.sqrt(varSum / 4.0);
                if (stdDev <= Math.max(110.0, mean * 0.06)) {
                    this.triggerTimeoutDisconnect(client, "Detected constant-interval repeated jump macro while Auto-Attack hits mobs.");
                }
            }
        }
    }

    private static int resolveSingleAxisMoveCode(Options options) {
        boolean w = options.keyUp.isDown();
        boolean s = options.keyDown.isDown();
        boolean a = options.keyLeft.isDown();
        boolean d = options.keyRight.isDown();
        if ((w || s) && (a || d)) {
            // Diagonal multi-axis combat movement (W+A, W+D, S+A, S+D)
            return 100;
        }
        int count = (w ? 1 : 0) + (s ? 1 : 0) + (a ? 1 : 0) + (d ? 1 : 0);
        if (count != 1) {
            // Simultaneous opposite keys (A+D or W+S overlap during fast strafing) -> 99, no keys -> 0
            return count > 1 ? 99 : 0;
        }
        if (w) return 1;
        if (s) return -1;
        if (a) return 2;
        return -2;
    }

    private void trackMovementAndCheckMacro(Minecraft client, LocalPlayer player, int moveDir, long now) {
        if (moveDir == 100) {
            // Diagonal movement breaks pure single-axis back-and-forth macro streaks
            this.movementHistory.clear();
            this.activeMoveDir = 100;
            this.activeMoveStartMs = now;
            this.cameraRotAccumDuringMove = 0.0;
            return;
        }
        if (moveDir != this.activeMoveDir) {
            if (this.activeMoveDir == 0 && (now - this.activeMoveStartMs) > 6000L) {
                this.movementHistory.clear();
            } else if (this.activeMoveDir != 0 && this.activeMoveDir != 99 && this.activeMoveDir != 100) {
                long holdMs = now - this.activeMoveStartMs;
                if (holdMs >= 50L && holdMs <= 10000L) {
                    this.movementHistory.add(new MovementPress(this.activeMoveDir, this.activeMoveStartMs, holdMs, this.activeMoveStartX, this.activeMoveStartZ, player.getX(), player.getZ(), this.cameraRotAccumDuringMove));
                    while (this.movementHistory.size() > 40) {
                        this.movementHistory.removeFirst();
                    }
                    this.evaluateBackAndForthMovementMacro(client, now);
                }
            }
            this.activeMoveDir = moveDir;
            this.activeMoveStartMs = now;
            this.activeMoveStartX = player.getX();
            this.activeMoveStartZ = player.getZ();
            this.cameraRotAccumDuringMove = 0.0;
        }
    }

    private void evaluateBackAndForthMovementMacro(Minecraft client, long now) {
        // Never flag active combat strafing (fast A/D spam); only trigger on prolonged unattended (>2 min) oscillation
        if (now - this.lastRichGameplayActivityMs < 120_000L) {
            return;
        }
        int requiredPresses = 24;
        int size = this.movementHistory.size();
        if (size < requiredPresses || !this.isContinuouslyHittingMobs(now, 120_000L, 12)) {
            return;
        }
        List<MovementPress> window = this.movementHistory.subList(size - requiredPresses, size);
        long windowElapsedMs = (window.getLast().startMs() + window.getLast().durationMs()) - window.getFirst().startMs();
        if (windowElapsedMs < 90_000L) {
            return;
        }
        for (int i = 1; i < window.size(); ++i) {
            if (window.get(i).dirCode() != -window.get(i - 1).dirCode()) {
                return;
            }
        }
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        double totalCamRot = 0.0;
        double sumHold = 0.0;
        for (MovementPress mp : window) {
            minX = Math.min(minX, Math.min(mp.startX(), mp.endX()));
            maxX = Math.max(maxX, Math.max(mp.startX(), mp.endX()));
            minZ = Math.min(minZ, Math.min(mp.startZ(), mp.endZ()));
            maxZ = Math.max(maxZ, Math.max(mp.startZ(), mp.endZ()));
            totalCamRot += mp.cameraRotationDuringPress();
            sumHold += mp.durationMs();
        }
        double spanXZ = Math.hypot(maxX - minX, maxZ - minZ);
        double netDrift = Math.hypot(window.getLast().endX() - window.getFirst().startX(), window.getLast().endZ() - window.getFirst().startZ());
        if (spanXZ > 3.5 || netDrift > 1.5) {
            return;
        }
        double meanHold = sumHold / (double) window.size();
        double varHold = 0.0;
        for (MovementPress mp : window) {
            double diff = (double) mp.durationMs() - meanHold;
            varHold += diff * diff;
        }
        double stdDevHold = Math.sqrt(varHold / (double) window.size());
        // Exclude fast taps (< 500ms) from tick-quantized stdDev checks (50ms client ticks quantize short human taps)
        boolean handsOffMouseMacro = totalCamRot < 3.0;
        boolean roboticLongHoldTiming = meanHold >= 500.0 && totalCamRot < 8.0 && stdDevHold <= Math.max(25.0, meanHold * 0.035);
        if (handsOffMouseMacro || roboticLongHoldTiming) {
            this.triggerTimeoutDisconnect(client, "Detected repeated unattended back-and-forth movement macro while Auto-Attack hits mobs.");
        }
    }

    private void analyzeCursorForRoboticAim(Minecraft client, LocalPlayer player, Entity currentAimedMob, float curYaw, float curPitch, float dYaw, float dPitch, float angularSpeed, double distFromAnchor, long now) {
        this.roboticSnapScore = Math.max(0.0, this.roboticSnapScore - 0.015);
        boolean activelyFarmingMobs = this.isContinuouslyHittingMobs(now, 60000L, 5);
        if (this.wasFastCursorFlick && angularSpeed < 0.02f) {
            if (currentAimedMob != null && activelyFarmingMobs) {
                double centerErrorDeg = computeAimErrorToEntityCenter(player, currentAimedMob, curYaw, curPitch);
                if (centerErrorDeg <= 0.75) {
                    this.roboticSnapScore += centerErrorDeg <= 0.25 ? 1.6 : 1.1;
                }
            }
            this.recordAndCheckRepeatedAimWaypoints(client, curYaw, curPitch, distFromAnchor, activelyFarmingMobs, now);
            this.wasFastCursorFlick = false;
            this.flickPeakSpeed = 0.0f;
        }
        if (angularSpeed >= 7.5f) {
            this.wasFastCursorFlick = true;
            this.flickPeakSpeed = Math.max(this.flickPeakSpeed, angularSpeed);
        } else if (angularSpeed > 0.25f && this.wasFastCursorFlick && angularSpeed < this.flickPeakSpeed * 0.45f) {
            this.roboticSnapScore = Math.max(0.0, this.roboticSnapScore - 0.25);
        }
        if (this.roboticSnapScore >= 6.5 && activelyFarmingMobs) {
            this.triggerTimeoutDisconnect(client, "Detected robotic cursor snapping / aimbot locking onto mobs repeatedly.");
            return;
        }
        if (angularSpeed > 0.55f && distFromAnchor <= 2.5) {
            if (Math.abs(dYaw) > 0.6f) {
                this.recentZeroPitchHorizontalTicks.addLast(Math.abs(dPitch) < 1.0E-4f);
                while (this.recentZeroPitchHorizontalTicks.size() > 75) {
                    this.recentZeroPitchHorizontalTicks.removeFirst();
                }
            }
            if (this.prevAngularSpeed > 0.55f) {
                boolean identicalStep = Math.abs(angularSpeed - this.prevAngularSpeed) < 0.012f;
                this.recentConstantSpeedTicks.addLast(identicalStep);
                while (this.recentConstantSpeedTicks.size() > 65) {
                    this.recentConstantSpeedTicks.removeFirst();
                }
            }
            if (activelyFarmingMobs) {
                if (this.recentZeroPitchHorizontalTicks.size() >= 75 && countTrue(this.recentZeroPitchHorizontalTicks) >= 73) {
                    this.triggerTimeoutDisconnect(client, "Detected robotic horizontal cursor macro (rigid movement without natural vertical pitch variation).");
                    return;
                }
                if (this.recentConstantSpeedTicks.size() >= 65 && countTrue(this.recentConstantSpeedTicks) >= 56) {
                    this.triggerTimeoutDisconnect(client, "Detected constant-speed robotic cursor movement while Auto-Attack hits mobs.");
                    return;
                }
            }
        }
        this.prevAngularSpeed = angularSpeed;
    }

    private void recordAndCheckRepeatedAimWaypoints(Minecraft client, float yaw, float pitch, double distFromAnchor, boolean activelyFarmingMobs, long now) {
        this.recentAimWaypoints.removeIf(wp -> now - wp.timestampMs() > 120000L);
        this.recentAimWaypoints.add(new AimWaypoint(yaw, pitch, now));
        while (this.recentAimWaypoints.size() > 24) {
            this.recentAimWaypoints.removeFirst();
        }
        if (!activelyFarmingMobs || distFromAnchor > 2.2 || this.recentAimWaypoints.size() < 8) {
            return;
        }
        int exactRepeatHits = 0;
        for (int i = 0; i < this.recentAimWaypoints.size(); ++i) {
            AimWaypoint a = this.recentAimWaypoints.get(i);
            for (int j = i + 1; j < this.recentAimWaypoints.size(); ++j) {
                AimWaypoint b = this.recentAimWaypoints.get(j);
                float dy = Math.abs(Mth.wrapDegrees(a.yaw() - b.yaw()));
                float dp = Math.abs(a.pitch() - b.pitch());
                if (dy <= 0.2f && dp <= 0.2f) {
                    ++exactRepeatHits;
                    break;
                }
            }
        }
        if (exactRepeatHits >= 7) {
            this.triggerTimeoutDisconnect(client, "Detected repeated cursor waypoint macro while Auto-Attack hits mobs.");
        }
    }

    private static double computeAimErrorToEntityCenter(LocalPlayer player, Entity target, float yaw, float pitch) {
        Vec3 eye = player.getEyePosition(1.0f);
        Vec3 center = target.getBoundingBox().getCenter();
        double dx = center.x - eye.x;
        double dy = center.y - eye.y;
        double dz = center.z - eye.z;
        double horiz = Math.hypot(dx, dz);
        float idealYaw = (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
        float idealPitch = (float) (-(Mth.atan2(dy, horiz) * (180.0 / Math.PI)));
        float errYaw = Math.abs(Mth.wrapDegrees(yaw - idealYaw));
        float errPitch = Math.abs(pitch - idealPitch);
        return Math.hypot(errYaw, errPitch);
    }

    private static int countTrue(Deque<Boolean> deque) {
        int c = 0;
        for (Boolean b : deque) {
            if (Boolean.TRUE.equals(b)) {
                ++c;
            }
        }
        return c;
    }

    private boolean isContinuouslyHittingMobs(long now, long windowMs, int minStrikes) {
        if (this.autoAttackMobStrikeTimes.isEmpty()) {
            return false;
        }
        long lastStrike = this.autoAttackMobStrikeTimes.peekLast();
        if (now - lastStrike > ACTIVE_COMBAT_RECENCY_MS) {
            return false;
        }
        int count = 0;
        for (Long ts : this.autoAttackMobStrikeTimes) {
            if (now - ts <= windowMs) {
                ++count;
            }
        }
        return count >= minStrikes;
    }

    private void triggerTimeoutDisconnect(Minecraft client, String detailReason) {
        this.onDisableAndSave.run();
        this.resetAll(System.currentTimeMillis());
        MutableComponent title = Component.literal("Auto-Attack \u2014 Security Timeout").withStyle(ChatFormatting.RED);
        MutableComponent disconnectMessage = Component.literal("[Auto-Attack Timeout]\n\n").withStyle(ChatFormatting.RED)
                .append(Component.literal(detailReason).withStyle(ChatFormatting.YELLOW))
                .append(Component.literal("\n\nAuto-Attack has been automatically disabled.").withStyle(ChatFormatting.GRAY));
        if (client.hasSingleplayerServer()) {
            client.disconnectWithSavingScreen();
            client.setScreenAndShow(new DisconnectedScreen(new TitleScreen(), title, disconnectMessage));
            return;
        }
        ClientPacketListener packetListener = client.getConnection();
        if (packetListener != null && packetListener.getConnection() != null) {
            packetListener.getConnection().disconnect(disconnectMessage);
        } else {
            client.disconnectWithProgressScreen();
            client.setScreenAndShow(new DisconnectedScreen(new TitleScreen(), title, disconnectMessage));
        }
    }

    private record MovementPress(int dirCode, long startMs, long durationMs, double startX, double startZ, double endX, double endZ, double cameraRotationDuringPress) {
    }

    private record AimWaypoint(float yaw, float pitch, long timestampMs) {
    }
}
