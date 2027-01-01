package me.fauzanium.mixer.itemhighlight;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Locale;

/**
 * Parsed target rule from configuration, supporting:
 * <ul>
 *     <li>{@code Name + namespace:item_id} (e.g. {@code Summoning Eye + minecraft:ender_eye})</li>
 *     <li>{@code namespace:item_id + Name}</li>
 *     <li>{@code namespace:item_id} (matches by item registry ID only)</li>
 *     <li>{@code Name} (matches by item/hologram display name only)</li>
 * </ul>
 */
public record ItemHighlightRule(
        String rawRule,
        String nameFilter,
        Identifier itemIdFilter,
        Item resolvedItem
) {
    /**
     * Parses a user-configured rule string into an {@link ItemHighlightRule}, or {@code null} if blank.
     */
    public static ItemHighlightRule parse(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }

        // 1. Check "Name + item_id" (try rightmost '+' first so names like "Sword +5 + minecraft:diamond_sword" work)
        int lastPlus = trimmed.lastIndexOf('+');
        if (lastPlus > 0 && lastPlus < trimmed.length() - 1) {
            String leftPart = trimmed.substring(0, lastPlus).trim();
            String rightPart = trimmed.substring(lastPlus + 1).trim();
            Identifier rightId = tryResolveRegisteredItemId(rightPart, true);
            if (rightId != null && !leftPart.isEmpty()) {
                return new ItemHighlightRule(trimmed, leftPart, rightId, BuiltInRegistries.ITEM.getValue(rightId));
            }
        }

        // 2. Check "item_id + Name" (leftmost '+')
        int firstPlus = trimmed.indexOf('+');
        if (firstPlus > 0 && firstPlus < trimmed.length() - 1) {
            String leftPart = trimmed.substring(0, firstPlus).trim();
            String rightPart = trimmed.substring(firstPlus + 1).trim();
            Identifier leftId = tryResolveRegisteredItemId(leftPart, true);
            if (leftId != null && !rightPart.isEmpty()) {
                return new ItemHighlightRule(trimmed, rightPart, leftId, BuiltInRegistries.ITEM.getValue(leftId));
            }
        }

        // 3. Check standalone explicit item ID (e.g. "minecraft:ender_eye")
        if (trimmed.contains(":")) {
            Identifier standaloneId = tryResolveRegisteredItemId(trimmed, false);
            if (standaloneId != null) {
                return new ItemHighlightRule(trimmed, null, standaloneId, BuiltInRegistries.ITEM.getValue(standaloneId));
            }
        }

        // 4. Fallback: Name-only rule
        return new ItemHighlightRule(trimmed, trimmed, null, null);
    }

    public boolean requiresItem() {
        return itemIdFilter != null;
    }

    public boolean requiresName() {
        return nameFilter != null && !nameFilter.isBlank();
    }

    public boolean matchesItemStackType(ItemStack stack) {
        if (itemIdFilter == null) {
            return true;
        }
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return itemIdFilter.equals(key);
    }

    public ItemStack fallbackIconStack() {
        if (resolvedItem != null && resolvedItem != Items.AIR) {
            return new ItemStack(resolvedItem);
        }
        return new ItemStack(Items.ENDER_EYE);
    }

    private static Identifier tryResolveRegisteredItemId(String candidate, boolean allowDefaultNamespace) {
        if (candidate == null || candidate.isEmpty() || candidate.contains(" ")) {
            return null;
        }
        String lower = candidate.toLowerCase(Locale.ROOT);
        if (!allowDefaultNamespace && !lower.contains(":")) {
            return null;
        }
        Identifier parsed = Identifier.tryParse(lower);
        if (parsed == null) {
            return null;
        }
        return BuiltInRegistries.ITEM.containsKey(parsed) ? parsed : null;
    }
}
