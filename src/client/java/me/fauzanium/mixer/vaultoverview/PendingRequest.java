package me.fauzanium.mixer.vaultoverview;

/**
 * Tracks an in-flight {@code /pv <pageNumber>} request.
 */
public record PendingRequest(int pageNumber, long sentAtMillis) {
}
