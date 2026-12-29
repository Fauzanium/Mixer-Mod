package me.fauzanium.mixer.client.mixin;

import me.fauzanium.mixer.chatfilter.ChatFilterFeature;
import me.fauzanium.mixer.core.ServerJoinCommandGuard;
import me.fauzanium.mixer.mutetext.MuteTextFeature;
import me.fauzanium.mixer.vaultoverview.VaultOverviewFeature;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts incoming system chat packets on the client thread for Chat Filter.
 */
@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {
    @Inject(method = "handleLogin", at = @At("HEAD"))
    private void mixer$onHandleLogin(ClientboundLoginPacket packet, CallbackInfo ci) {
        ServerJoinCommandGuard.onServerJoinOrTransfer();
    }

    @Inject(
            method = "handleSystemChat",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V",
                    shift = At.Shift.AFTER
            ),
            cancellable = true
    )
    private void mixer$onSystemChat(ClientboundSystemChatPacket packet, CallbackInfo ci) {
        if (packet.overlay()) {
            return;
        }
        ServerJoinCommandGuard.onSystemChatMessage(packet.content());
        if (ChatFilterFeature.getInstance().handleSystemChat(packet.content())) {
            ci.cancel();
            return;
        }
        if (VaultOverviewFeature.getInstance().handleSystemChat(packet.content())) {
            ci.cancel();
            return;
        }
        if (MuteTextFeature.getInstance().handleSystemChat(packet.content())) {
            ci.cancel();
        }
    }
}
