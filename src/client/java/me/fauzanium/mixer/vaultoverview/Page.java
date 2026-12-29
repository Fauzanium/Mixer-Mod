package me.fauzanium.mixer.vaultoverview;

import net.minecraft.world.item.ItemStack;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Client-side representation of a single player vault page.
 */
public final class Page {
    public final int number;
    public PageState state = PageState.NOT_LOADED;
    public int rows = 6;
    public List<ItemStack> items = new ArrayList<>();
    public Instant lastUpdated;

    public Page(int number) {
        this.number = number;
    }
}
