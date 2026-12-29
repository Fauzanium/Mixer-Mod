package org.mixer.autoattack.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

// === FEATURE: Auto-Attack (merged from auto-attack) ===

@Mixin(Minecraft.class)
public interface MinecraftAccessor {
    @Accessor("missTime")
    void mixer$autoattack$setMissTime(int missTime);

    @Invoker("startAttack")
    boolean mixer$autoattack$invokeStartAttack();
}
