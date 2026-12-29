package me.fauzanium.mixer.vaultoverview;

import java.util.UUID;

/**
 * Unique key separating vault caches by server address and player UUID.
 */
public record CacheKey(String serverAddress, UUID playerId) {
    public String toFileName() {
        String safeServer = (serverAddress == null || serverAddress.isBlank() ? "local" : serverAddress)
                .replaceAll("[^a-zA-Z0-9._-]", "_");
        return safeServer + "_" + playerId + ".json";
    }
}
