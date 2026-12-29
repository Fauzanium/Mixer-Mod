package me.fauzanium.mixer.itemhighlight;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

/**
 * Snapshot of a matched ground item entity (or merged item + hologram drop) to highlight on screen.
 */
public record HighlightedGroundItem(
        int primaryEntityId,
        Entity anchorEntity,
        double anchorYOffset,
        String displayName,
        String matchedKeyword,
        ItemStack iconStack,
        int count,
        double distanceMeters,
        long firstSpottedMs
) {
}
