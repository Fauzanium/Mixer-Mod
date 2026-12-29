package org.mixer.autoattack.mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.mixer.autoattack.AutoAttackFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
    @Inject(method = "attack", at = @At("HEAD"))
    private void mixer$autoattack$onAttackEntity(Player player, Entity target, CallbackInfo ci) {
        AutoAttackFeature.onDirectMeleeAttackPacket(target);
    }

    @Inject(method = "releaseUsingItem", at = @At("HEAD"))
    private void mixer$autoattack$onReleaseUsingItem(Player player, CallbackInfo ci) {
        AutoAttackFeature.onPlayerReleaseUsingItem();
    }
}
