package me.fauzanium.mixer.client.mixin;

import me.fauzanium.mixer.vaultoverview.VaultOverviewFeature;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts container packets on the client thread for Vault Overview's silent loading.
 */
@Mixin(ClientPacketListener.class)
public class VaultContainerMixin {
    private static final String ENSURE_MAIN_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleOpenScreen", at = @At(value = "INVOKE", target = ENSURE_MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void mixer$onOpenScreen(ClientboundOpenScreenPacket packet, CallbackInfo ci) {
        if (VaultOverviewFeature.getInstance().onOpenScreen(packet)) {
            ci.cancel();
        }
    }

    @Inject(method = "handleContainerContent", at = @At(value = "INVOKE", target = ENSURE_MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void mixer$onContainerSetContent(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
        if (VaultOverviewFeature.getInstance().onContainerSetContent(packet)) {
            ci.cancel();
        }
    }

    @Inject(method = "handleContainerSetSlot", at = @At(value = "INVOKE", target = ENSURE_MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void mixer$onContainerSetSlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
        if (VaultOverviewFeature.getInstance().onContainerSetSlot(packet)) {
            ci.cancel();
        }
    }

    @Inject(method = "handleContainerClose", at = @At(value = "INVOKE", target = ENSURE_MAIN_THREAD, shift = At.Shift.AFTER))
    private void mixer$onContainerClose(ClientboundContainerClosePacket packet, CallbackInfo ci) {
        VaultOverviewFeature.getInstance().onContainerClose(packet);
    }
}
