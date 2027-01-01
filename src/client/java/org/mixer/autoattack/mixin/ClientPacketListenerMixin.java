package org.mixer.autoattack.mixin;

import me.fauzanium.mixer.core.ServerJoinCommandGuard;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import org.mixer.autoattack.AutoAttackFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    @Unique
    private boolean mixer$autoattack$forwardingModifiedActionBar = false;

    @Inject(method = "setActionBarText", at = @At("HEAD"), cancellable = true)
    private void mixer$autoattack$onSetActionBarText(ClientboundSetActionBarTextPacket packet, CallbackInfo ci) {
        if (this.mixer$autoattack$forwardingModifiedActionBar || packet == null) {
            return;
        }
        Component original = packet.text();
        AutoAttackFeature.ActionBarFilterResult result = AutoAttackFeature.processIncomingActionBar(original);
        if (result.cancelOriginal()) {
            ci.cancel();
            if (result.replacement() != null) {
                this.mixer$autoattack$forwardingModifiedActionBar = true;
                try {
                    ((ClientPacketListener) (Object) this).setActionBarText(new ClientboundSetActionBarTextPacket(result.replacement()));
                } finally {
                    this.mixer$autoattack$forwardingModifiedActionBar = false;
                }
            }
        }
    }

    @Inject(method = "handleDamageEvent", at = @At("TAIL"))
    private void mixer$autoattack$onHandleDamageEvent(ClientboundDamageEventPacket packet, CallbackInfo ci) {
        if (packet != null) {
            AutoAttackFeature.onServerDamageEvent(packet);
        }
    }

    @Inject(method = "handleHurtAnimation", at = @At("TAIL"))
    private void mixer$autoattack$onHandleHurtAnimation(ClientboundHurtAnimationPacket packet, CallbackInfo ci) {
        if (packet != null) {
            AutoAttackFeature.onServerHurtAnimation(packet.id());
        }
    }

    @Inject(method = "handleAnimate", at = @At("TAIL"))
    private void mixer$autoattack$onHandleAnimate(ClientboundAnimatePacket packet, CallbackInfo ci) {
        if (packet != null) {
            int action = packet.getAction();
            if (action == 1 || action == 2) {
                AutoAttackFeature.onServerCritAnimation(packet.getId());
            }
        }
    }

    @Inject(method = "sendChat", at = @At("HEAD"))
    private void mixer$autoattack$onSendChat(String message, CallbackInfo ci) {
        AutoAttackFeature.onPlayerManualChatOrCommand();
    }

    @Inject(method = "sendCommand", at = @At("HEAD"))
    private void mixer$autoattack$onSendCommand(String command, CallbackInfo ci) {
        ServerJoinCommandGuard.onOutgoingCommandSent(command);
        if (!AutoAttackFeature.isSendingAutomatedCommand()) {
            AutoAttackFeature.onPlayerManualChatOrCommand();
        }
    }
}
