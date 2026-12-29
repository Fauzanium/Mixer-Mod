package me.fauzanium.mixer.itemhighlight;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Registers {@code /mixer highlight} and {@code /mixer hl} subcommands for managing highlighted ground items.
 */
public final class ItemHighlightCommand {
    private ItemHighlightCommand() {
    }

    public static LiteralArgumentBuilder<FabricClientCommandSource> build(String rootLiteral) {
        ItemHighlightFeature feature = ItemHighlightFeature.getInstance();
        return ClientCommands.literal(rootLiteral)
                .executes(ctx -> {
                    sendListAndStatus(ctx.getSource(), feature);
                    return 1;
                })
                .then(ClientCommands.literal("list")
                        .executes(ctx -> {
                            sendListAndStatus(ctx.getSource(), feature);
                            return 1;
                        }))
                .then(ClientCommands.literal("toggle")
                        .executes(ctx -> {
                            ItemHighlightConfig cfg = feature.getConfig();
                            cfg.enabled = !cfg.enabled;
                            feature.saveConfigAndFlush();
                            sendFeedback(ctx.getSource(),
                                    "Item Highlighter is now " + (cfg.enabled ? "ON" : "OFF") + ".",
                                    cfg.enabled ? ChatFormatting.GREEN : ChatFormatting.RED);
                            return 1;
                        }))
                .then(ClientCommands.literal("on")
                        .executes(ctx -> {
                            feature.getConfig().enabled = true;
                            feature.saveConfigAndFlush();
                            sendFeedback(ctx.getSource(), "Item Highlighter is now ON.", ChatFormatting.GREEN);
                            return 1;
                        }))
                .then(ClientCommands.literal("off")
                        .executes(ctx -> {
                            feature.getConfig().enabled = false;
                            feature.saveConfigAndFlush();
                            sendFeedback(ctx.getSource(), "Item Highlighter is now OFF.", ChatFormatting.RED);
                            return 1;
                        }))
                .then(ClientCommands.literal("add")
                        .then(ClientCommands.argument("rule", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    String rule = StringArgumentType.getString(ctx, "rule").trim();
                                    if (feature.addTargetItem(rule)) {
                                        sendFeedback(ctx.getSource(),
                                                "Added \"" + rule + "\" to highlighted ground items.",
                                                ChatFormatting.GREEN);
                                    } else {
                                        sendFeedback(ctx.getSource(),
                                                "\"" + rule + "\" is already in the highlight list.",
                                                ChatFormatting.YELLOW);
                                    }
                                    return 1;
                                })))
                .then(ClientCommands.literal("addhand")
                        .executes(ctx -> {
                            LocalPlayer player = ctx.getSource().getClient().player;
                            if (player == null) {
                                return 0;
                            }
                            ItemStack held = player.getMainHandItem();
                            if (held.isEmpty()) {
                                sendFeedback(ctx.getSource(),
                                        "Hold an item in your main hand first.",
                                        ChatFormatting.RED);
                                return 0;
                            }
                            String rule = ItemHighlightFeature.formatRuleFromStack(held);
                            if (rule != null && feature.addTargetItem(rule)) {
                                sendFeedback(ctx.getSource(),
                                        "Added held item \"" + rule + "\" to highlighted ground items.",
                                        ChatFormatting.GREEN);
                            } else {
                                sendFeedback(ctx.getSource(),
                                        "\"" + rule + "\" is already in the highlight list.",
                                        ChatFormatting.YELLOW);
                            }
                            return 1;
                        }))
                .then(ClientCommands.literal("remove")
                        .then(ClientCommands.argument("rule", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    String rule = StringArgumentType.getString(ctx, "rule").trim();
                                    if (feature.removeTargetItem(rule)) {
                                        sendFeedback(ctx.getSource(),
                                                "Removed \"" + rule + "\" from highlighted ground items.",
                                                ChatFormatting.GREEN);
                                    } else {
                                        sendFeedback(ctx.getSource(),
                                                "\"" + rule + "\" was not found in the highlight list.",
                                                ChatFormatting.RED);
                                    }
                                    return 1;
                                })))
                .then(ClientCommands.literal("icononly")
                        .executes(ctx -> {
                            ItemHighlightConfig cfg = feature.getConfig();
                            cfg.iconOnly = !cfg.iconOnly;
                            feature.saveConfigAndFlush();
                            sendFeedback(ctx.getSource(),
                                    "Icon-Only ground highlight: " + (cfg.iconOnly ? "ON" : "OFF") + " (Toast still shows icon + name).",
                                    cfg.iconOnly ? ChatFormatting.AQUA : ChatFormatting.YELLOW);
                            return 1;
                        })
                        .then(ClientCommands.argument("enabled", BoolArgumentType.bool())
                                .executes(ctx -> {
                                    boolean val = BoolArgumentType.getBool(ctx, "enabled");
                                    feature.getConfig().iconOnly = val;
                                    feature.saveConfigAndFlush();
                                    sendFeedback(ctx.getSource(),
                                            "Icon-Only ground highlight: " + (val ? "ON" : "OFF") + " (Toast still shows icon + name).",
                                            val ? ChatFormatting.AQUA : ChatFormatting.YELLOW);
                                    return 1;
                                })))
                .then(ClientCommands.literal("chat")
                        .executes(ctx -> {
                            ItemHighlightConfig cfg = feature.getConfig();
                            cfg.chatNotification = !cfg.chatNotification;
                            feature.saveConfigAndFlush();
                            sendFeedback(ctx.getSource(),
                                    "Chat Notification: " + (cfg.chatNotification ? "ON" : "OFF") + ".",
                                    cfg.chatNotification ? ChatFormatting.GREEN : ChatFormatting.RED);
                            return 1;
                        })
                        .then(ClientCommands.argument("enabled", BoolArgumentType.bool())
                                .executes(ctx -> {
                                    boolean val = BoolArgumentType.getBool(ctx, "enabled");
                                    feature.getConfig().chatNotification = val;
                                    feature.saveConfigAndFlush();
                                    sendFeedback(ctx.getSource(),
                                            "Chat Notification: " + (val ? "ON" : "OFF") + ".",
                                            val ? ChatFormatting.GREEN : ChatFormatting.RED);
                                    return 1;
                                })))
                .then(ClientCommands.literal("clear")
                        .executes(ctx -> {
                            feature.clearTargetItems();
                            sendFeedback(ctx.getSource(), "Cleared all highlighted ground items.", ChatFormatting.YELLOW);
                            return 1;
                        }));
    }

    private static void sendListAndStatus(FabricClientCommandSource source, ItemHighlightFeature feature) {
        ItemHighlightConfig cfg = feature.getConfig();
        List<String> targets = cfg.targetItems;
        String itemsSummary = targets.isEmpty() ? "(none)" : String.join(", ", targets);
        MutableComponent msg = Component.literal("[Item Highlighter] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(cfg.enabled ? "ON" : "OFF")
                        .withStyle(cfg.enabled ? ChatFormatting.GREEN : ChatFormatting.RED))
                .append(Component.literal(" | Icon-Only: " + (cfg.iconOnly ? "ON" : "OFF")
                        + " | Chat: " + (cfg.chatNotification ? "ON" : "OFF")
                        + " | Rules (" + targets.size() + "): ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(itemsSummary).withStyle(ChatFormatting.AQUA));
        deliver(source, msg);
    }

    private static void sendFeedback(FabricClientCommandSource source, String message, ChatFormatting color) {
        Component formatted = Component.literal("[Item Highlighter] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(message).withStyle(color));
        deliver(source, formatted);
    }

    private static void deliver(FabricClientCommandSource source, Component message) {
        LocalPlayer player = source.getClient().player;
        if (player != null) {
            player.sendSystemMessage(message);
        } else {
            source.sendFeedback(message);
        }
    }
}
