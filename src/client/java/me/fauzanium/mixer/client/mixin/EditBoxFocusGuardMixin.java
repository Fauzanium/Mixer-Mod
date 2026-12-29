package me.fauzanium.mixer.client.mixin;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents redundant per-frame {@code EditBox#setFocused(boolean)} calls (such as Cloth Config's
 * {@code TextFieldListEntry} render loop) from repeatedly resetting the cursor blink timer and
 * re-triggering SDL text input focus transitions when the focus state has not changed.
 */
@Mixin(EditBox.class)
public abstract class EditBoxFocusGuardMixin extends AbstractWidget {
    private EditBoxFocusGuardMixin(int x, int y, int width, int height, Component message) {
        super(x, y, width, height, message);
    }

    @Inject(method = "setFocused(Z)V", at = @At("HEAD"), cancellable = true)
    private void mixer$ignoreNoOpFocusChange(boolean focused, CallbackInfo ci) {
        if (this.isFocused() == focused) {
            ci.cancel();
        }
    }
}
