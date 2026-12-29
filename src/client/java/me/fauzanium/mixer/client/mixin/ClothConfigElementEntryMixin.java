package me.fauzanium.mixer.client.mixin;

import net.minecraft.client.gui.components.events.GuiEventListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fixes a Cloth Config + MC 26.3 focus bug where {@code DynamicElementListWidget$ElementEntry#setFocused}
 * lacked an identity short-circuit ({@code if (this.focused == listener) return;}).
 *
 * <p>Without this check, clicking an already-selected config entry or input field a second time caused
 * the parent container entry (such as a SubCategory or StringList) to invoke {@code childEntry.setFocused(false)},
 * which in MC 26.3's {@code ContainerEventHandler#setFocused(boolean)} clears {@code childEntry}'s focused
 * {@code EditBox} to {@code null} immediately after the click focused it.
 */
@Mixin(targets = "me.shedaniel.clothconfig2.gui.widget.DynamicElementListWidget$ElementEntry", remap = false)
public abstract class ClothConfigElementEntryMixin {
    @Shadow(remap = false)
    private GuiEventListener focused;

    @Inject(
            method = "setFocused(Lnet/minecraft/client/gui/components/events/GuiEventListener;)V",
            at = @At("HEAD"),
            cancellable = true,
            remap = false
    )
    private void mixer$preserveChildFocusWhenUnchanged(GuiEventListener listener, CallbackInfo ci) {
        if (this.focused == listener) {
            ci.cancel();
        }
    }
}
