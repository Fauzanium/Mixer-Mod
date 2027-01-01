package org.mixer.autoattack.command;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.mixer.autoattack.AutoAttackFeature;
import org.mixer.autoattack.config.AutoAttackConfig;

import java.util.Locale;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

/**
 * Registers the {@code /mixer autoattack} and {@code /mixer aa} subcommand trees.
 */
public final class AutoAttackCommand {
    private AutoAttackCommand() {
    }

    public static LiteralArgumentBuilder<FabricClientCommandSource> build(String rootLiteral) {
        AutoAttackFeature feature = AutoAttackFeature.getInstance();
        return ClientCommands.literal(rootLiteral)
                .executes(ctx -> {
                    feature.requestOpenConfig();
                    return 1;
                })
                .then(ClientCommands.literal("config")
                        .executes(ctx -> {
                            feature.requestOpenConfig();
                            return 1;
                        }))
                .then(ClientCommands.literal("hud")
                        .executes(ctx -> {
                            feature.requestOpenHudEditor();
                            return 1;
                        }))
                .then(ClientCommands.literal("toggle")
                        .executes(ctx -> {
                            feature.toggleEnabled(ctx.getSource().getClient());
                            return 1;
                        }))
                .then(ClientCommands.literal("on")
                        .executes(ctx -> {
                            feature.setEnabled(ctx.getSource().getClient(), true);
                            return 1;
                        }))
                .then(ClientCommands.literal("off")
                        .executes(ctx -> {
                            feature.setEnabled(ctx.getSource().getClient(), false);
                            return 1;
                        }))
                .then(ClientCommands.literal("status")
                        .executes(ctx -> {
                            AutoAttackConfig cfg = feature.getConfig();
                            String msg = String.format(
                                    Locale.ROOT,
                                    "State: %s | Range: 0-%.1f | Interval: %dt | Cooldown: %s | Target: %s | Auto-Feed: %s",
                                    cfg.enabled ? "ON" : "OFF",
                                    cfg.maxRange,
                                    cfg.intervalTicks,
                                    cfg.useWeaponCooldown ? "ON" : "OFF",
                                    cfg.targetMode.name(),
                                    cfg.autoFeedEnabled ? ("ON (" + cfg.autoFeedIntervalSeconds + "s)") : "OFF"
                            );
                            sendStatusMessage(ctx.getSource(), msg, ChatFormatting.AQUA);
                            return 1;
                        }))
                .then(ClientCommands.literal("interval")
                        .then(ClientCommands.argument("ticks", IntegerArgumentType.integer(0, 40))
                                .executes(ctx -> {
                                    int ticks = IntegerArgumentType.getInteger(ctx, "ticks");
                                    feature.getConfig().intervalTicks = ticks;
                                    feature.saveConfigAndFlush();
                                    sendStatusMessage(ctx.getSource(),
                                            "Interval set to " + ticks + " ticks (" + String.format(Locale.ROOT, "%.2f", ticks * 0.05) + "s).",
                                            ChatFormatting.GREEN);
                                    return 1;
                                })))
                .then(ClientCommands.literal("range")
                        .then(ClientCommands.argument("blocks", DoubleArgumentType.doubleArg(AutoAttackConfig.MIN_DETECTION_RANGE, AutoAttackConfig.MAX_DETECTION_RANGE))
                                .executes(ctx -> {
                                    double range = DoubleArgumentType.getDouble(ctx, "blocks");
                                    feature.getConfig().maxRange = range;
                                    feature.saveConfigAndFlush();
                                    sendStatusMessage(ctx.getSource(),
                                            String.format(Locale.ROOT, "Detection range set to 0.0 - %.1f blocks.", feature.getConfig().maxRange),
                                            ChatFormatting.GREEN);
                                    return 1;
                                })))
                .then(ClientCommands.literal("cooldown")
                        .then(ClientCommands.argument("enabled", BoolArgumentType.bool())
                                .executes(ctx -> {
                                    boolean useCooldown = BoolArgumentType.getBool(ctx, "enabled");
                                    feature.getConfig().useWeaponCooldown = useCooldown;
                                    feature.saveConfigAndFlush();
                                    sendStatusMessage(ctx.getSource(),
                                            "Follow weapon cooldown: " + (useCooldown ? "YES" : "NO"),
                                            useCooldown ? ChatFormatting.AQUA : ChatFormatting.YELLOW);
                                    return 1;
                                })))
                .then(ClientCommands.literal("feed")
                        .executes(ctx -> {
                            AutoAttackConfig cfg = feature.getConfig();
                            cfg.autoFeedEnabled = !cfg.autoFeedEnabled;
                            feature.saveConfigAndFlush();
                            sendStatusMessage(ctx.getSource(),
                                    cfg.autoFeedEnabled
                                            ? "Auto /feed ON (every " + cfg.autoFeedIntervalSeconds + "s)."
                                            : "Auto /feed OFF.",
                                    cfg.autoFeedEnabled ? ChatFormatting.GREEN : ChatFormatting.RED);
                            return 1;
                        })
                        .then(ClientCommands.argument("seconds", IntegerArgumentType.integer(5, 3600))
                                .executes(ctx -> {
                                    int secs = IntegerArgumentType.getInteger(ctx, "seconds");
                                    AutoAttackConfig cfg = feature.getConfig();
                                    cfg.autoFeedIntervalSeconds = secs;
                                    cfg.autoFeedEnabled = true;
                                    feature.saveConfigAndFlush();
                                    sendStatusMessage(ctx.getSource(),
                                            "Auto /feed ON every " + secs + "s.",
                                            ChatFormatting.GREEN);
                                    return 1;
                                })))
                .then(ClientCommands.literal("zindex")
                        .then(ClientCommands.literal("healthbar")
                                .then(ClientCommands.argument("z", IntegerArgumentType.integer(-50, 50))
                                        .executes(ctx -> {
                                            int z = IntegerArgumentType.getInteger(ctx, "z");
                                            feature.getConfig().hpBarZIndex = z;
                                            feature.saveConfigAndFlush();
                                            sendStatusMessage(ctx.getSource(), "Healthbar Z-Index set to " + z + ".", ChatFormatting.GREEN);
                                            return 1;
                                        })))
                        .then(ClientCommands.literal("buff")
                                .then(ClientCommands.argument("z", IntegerArgumentType.integer(-50, 50))
                                        .executes(ctx -> {
                                            int z = IntegerArgumentType.getInteger(ctx, "z");
                                            feature.getConfig().buffHudZIndex = z;
                                            feature.saveConfigAndFlush();
                                            sendStatusMessage(ctx.getSource(), "Buff/Debuff Z-Index set to " + z + ".", ChatFormatting.GREEN);
                                            return 1;
                                        })))
                        .then(ClientCommands.literal("weapon")
                                .then(ClientCommands.argument("z", IntegerArgumentType.integer(-50, 50))
                                        .executes(ctx -> {
                                            int z = IntegerArgumentType.getInteger(ctx, "z");
                                            feature.getConfig().skillHudZIndex = z;
                                            feature.saveConfigAndFlush();
                                            sendStatusMessage(ctx.getSource(), "Weapon Cooldown Z-Index set to " + z + ".", ChatFormatting.GREEN);
                                            return 1;
                                        }))))
                .then(ClientCommands.literal("scale")
                        .then(ClientCommands.literal("healthbar")
                                .then(ClientCommands.argument("percent", IntegerArgumentType.integer(AutoAttackConfig.MIN_HUD_SCALE_PERCENT, AutoAttackConfig.MAX_HUD_SCALE_PERCENT))
                                        .executes(ctx -> {
                                            int pct = IntegerArgumentType.getInteger(ctx, "percent");
                                            feature.getConfig().hpBarScalePercent = pct;
                                            feature.saveConfigAndFlush();
                                            sendStatusMessage(ctx.getSource(), "Healthbar size set to " + pct + "%.", ChatFormatting.GREEN);
                                            return 1;
                                        })))
                        .then(ClientCommands.literal("buff")
                                .then(ClientCommands.argument("percent", IntegerArgumentType.integer(AutoAttackConfig.MIN_HUD_SCALE_PERCENT, AutoAttackConfig.MAX_HUD_SCALE_PERCENT))
                                        .executes(ctx -> {
                                            int pct = IntegerArgumentType.getInteger(ctx, "percent");
                                            feature.getConfig().buffHudScalePercent = pct;
                                            feature.saveConfigAndFlush();
                                            sendStatusMessage(ctx.getSource(), "Buff/Debuff Icons size set to " + pct + "%.", ChatFormatting.GREEN);
                                            return 1;
                                        })))
                        .then(ClientCommands.literal("weapon")
                                .then(ClientCommands.argument("percent", IntegerArgumentType.integer(AutoAttackConfig.MIN_HUD_SCALE_PERCENT, AutoAttackConfig.MAX_HUD_SCALE_PERCENT))
                                        .executes(ctx -> {
                                            int pct = IntegerArgumentType.getInteger(ctx, "percent");
                                            feature.getConfig().skillHudScalePercent = pct;
                                            feature.saveConfigAndFlush();
                                            sendStatusMessage(ctx.getSource(), "Weapon Cooldown size set to " + pct + "%.", ChatFormatting.GREEN);
                                            return 1;
                                        }))));
    }

    private static void sendStatusMessage(FabricClientCommandSource source, String message, ChatFormatting color) {
        LocalPlayer player = source.getClient().player;
        Component formatted = Component.literal("[Auto-Attack] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(message).withStyle(color));
        if (player != null) {
            player.sendSystemMessage(formatted);
        } else {
            source.sendFeedback(formatted);
        }
    }
}
