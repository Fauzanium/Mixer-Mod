package me.fauzanium.mixer.client;

import me.fauzanium.mixer.chatfilter.ChatFilterFeature;
import me.fauzanium.mixer.chatfilter.ToastHistoryScreen;
import me.fauzanium.mixer.compactchat.CompactChatFeature;
import me.fauzanium.mixer.config.MixerConfigScreen;
import me.fauzanium.mixer.config.ModConfig;
import me.fauzanium.mixer.core.FeatureRegistry;
import me.fauzanium.mixer.core.ServerJoinCommandGuard;
import me.fauzanium.mixer.itemhighlight.ItemHighlightCommand;
import me.fauzanium.mixer.itemhighlight.ItemHighlightFeature;
import me.fauzanium.mixer.mutetext.MuteTextFeature;
import me.fauzanium.mixer.tradeguard.TradeGuardFeature;
import me.fauzanium.mixer.vaultoverview.VaultOverviewFeature;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.mixer.autoattack.AutoAttackFeature;
import org.mixer.autoattack.command.AutoAttackCommand;

/**
 * Client entrypoint for Mixer. Initializes config, features, and client commands.
 */
public class MixerClient implements ClientModInitializer {
    private boolean pendingOpenConfig;
    private boolean pendingOpenFilterHistory;

    @Override
    public void onInitializeClient() {
        ModConfig.register();
        ServerJoinCommandGuard.register();
        FeatureRegistry registry = FeatureRegistry.getInstance();
        registry.add(ChatFilterFeature.getInstance());
        registry.add(CompactChatFeature.getInstance());
        registry.add(MuteTextFeature.getInstance());
        registry.add(VaultOverviewFeature.getInstance());
        registry.add(ItemHighlightFeature.getInstance());
        registry.add(TradeGuardFeature.getInstance());
        registry.add(AutoAttackFeature.getInstance());
        registry.registerAll();

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("mixer")
                        .then(ClientCommands.literal("config")
                                .executes(context -> {
                                    pendingOpenConfig = true;
                                    return 1;
                                }))
                        .then(ClientCommands.literal("filter")
                                .then(ClientCommands.literal("history")
                                        .executes(context -> {
                                            pendingOpenFilterHistory = true;
                                            return 1;
                                        })))
                        .then(AutoAttackCommand.build("autoattack"))
                        .then(AutoAttackCommand.build("aa"))
                        .then(ItemHighlightCommand.build("highlight"))
                        .then(ItemHighlightCommand.build("hl"))));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (pendingOpenConfig) {
                pendingOpenConfig = false;
                client.setScreenAndShow(MixerConfigScreen.create(null));
                return;
            }
            if (pendingOpenFilterHistory) {
                pendingOpenFilterHistory = false;
                client.setScreenAndShow(new ToastHistoryScreen(null));
            }
        });
    }
}
