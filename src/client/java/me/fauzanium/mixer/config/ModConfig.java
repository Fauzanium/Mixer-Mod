package me.fauzanium.mixer.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.fauzanium.mixer.Mixer;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Manages loading and saving {@code config/mixer.json} with per-feature sections.
 */
public final class ModConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("mixer.json");
    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "mixer-config-io");
        thread.setDaemon(true);
        return thread;
    });

    private static final Map<String, JsonObject> sections = new LinkedHashMap<>();

    private ModConfig() {
    }

    /**
     * Loads the shared config file from disk, falling back to defaults if missing or damaged.
     */
    public static void register() {
        sections.clear();
        if (!Files.exists(CONFIG_PATH)) {
            return;
        }
        try {
            String raw = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return;
            }
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                Mixer.LOGGER.warn("Config file {} is not a JSON object; using defaults", CONFIG_PATH);
                return;
            }
            JsonObject root = parsed.getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                if (entry.getValue().isJsonObject()) {
                    sections.put(entry.getKey(), entry.getValue().getAsJsonObject().deepCopy());
                } else {
                    Mixer.LOGGER.warn("Ignoring damaged config section '{}'", entry.getKey());
                }
            }
        } catch (Exception e) {
            Mixer.LOGGER.warn("Failed to read {}; falling back to defaults", CONFIG_PATH, e);
        }
    }

    /**
     * Checks whether a feature section already exists in the loaded config.
     */
    public static boolean hasSection(String featureId) {
        return sections.containsKey(featureId);
    }

    /**
     * Deserializes a feature's settings section, or returns a default if missing or damaged.
     */
    public static <T> T getSection(String featureId, Class<T> type, Supplier<T> defaultSupplier) {
        JsonObject section = sections.get(featureId);
        if (section == null) {
            return defaultSupplier.get();
        }
        try {
            T value = GSON.fromJson(section, type);
            return value != null ? value : defaultSupplier.get();
        } catch (Exception e) {
            Mixer.LOGGER.warn("Damaged config for feature '{}'; using defaults", featureId, e);
            return defaultSupplier.get();
        }
    }

    /**
     * Updates a feature's settings section in memory prior to {@link #save()}.
     */
    public static void setSection(String featureId, Object config) {
        JsonElement tree = GSON.toJsonTree(config);
        if (tree.isJsonObject()) {
            sections.put(featureId, tree.getAsJsonObject());
        }
    }

    /**
     * Takes a snapshot of all config sections on the calling thread and writes it off-thread.
     */
    public static void save() {
        JsonObject snapshot = new JsonObject();
        for (Map.Entry<String, JsonObject> entry : sections.entrySet()) {
            snapshot.add(entry.getKey(), entry.getValue().deepCopy());
        }
        String json = GSON.toJson(snapshot);
        IO_EXECUTOR.execute(() -> writeSnapshot(json));
    }

    private static void writeSnapshot(String json) {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Path tempFile = CONFIG_PATH.resolveSibling(CONFIG_PATH.getFileName() + ".tmp");
            Files.writeString(tempFile, json, StandardCharsets.UTF_8);
            try {
                Files.move(tempFile, CONFIG_PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tempFile, CONFIG_PATH, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            Mixer.LOGGER.error("Failed to save {}", CONFIG_PATH, e);
        }
    }
}
