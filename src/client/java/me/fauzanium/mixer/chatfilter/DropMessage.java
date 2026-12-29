package me.fauzanium.mixer.chatfilter;

/**
 * Parsed fields from a {@code [Dungeon]} drop broadcast.
 */
public record DropMessage(String player, int quantity, String item, String chance, String boss) {
}
