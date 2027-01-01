package me.fauzanium.mixer.client.mixin;

import me.fauzanium.mixer.tradeguard.TradeGuardFeature;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts container slot clicks to prevent trading an already-Blessed item into a Blessed result.
 */
@Mixin(MultiPlayerGameMode.class)
public class TradeGuardMixin {
    @Inject(method = "handleContainerInput", at = @At("HEAD"), cancellable = true)
    private void mixer$onHandleContainerInput(
            int containerId,
            int slotNum,
            int buttonNum,
            ContainerInput containerInput,
            Player player,
            CallbackInfo ci
    ) {
        if (TradeGuardFeature.getInstance().shouldBlockContainerClick(containerId, slotNum, buttonNum, containerInput, player)) {
            ci.cancel();
        }
    }
}
