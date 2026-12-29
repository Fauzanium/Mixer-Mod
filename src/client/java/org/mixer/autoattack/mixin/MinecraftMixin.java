package org.mixer.autoattack.mixin;

import net.minecraft.client.Minecraft;
import org.mixer.autoattack.AutoAttackFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
    @Inject(method = "startUseItem", at = @At("HEAD"))
    private void mixer$autoattack$onStartUseItem(CallbackInfo ci) {
        AutoAttackFeature.onClientRightClick((Minecraft) (Object) this);
    }

    @Inject(method = "startAttack", at = @At("HEAD"))
    private void mixer$autoattack$onStartAttack(CallbackInfoReturnable<Boolean> cir) {
        AutoAttackFeature.onClientLeftClick((Minecraft) (Object) this);
    }
}
