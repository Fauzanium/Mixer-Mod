package me.fauzanium.mixer.chatfilter;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import me.fauzanium.mixer.Mixer;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Persistent history of up to {@value #MAX_ENTRIES} recent toasts, expiring after 5 hours.
 */
public final class ToastHistory {
    public static final int MAX_ENTRIES = 50;
    public static final long EXPIRY_MS = 5L * 60L * 60L * 1000L;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type LIST_TYPE = new TypeToken<List<Toast>>() {}.getType();
    private static final Path HISTORY_PATH = FabricLoader.getInstance().getConfigDir().resolve("mixer-toast-history.json");
    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "mixer-toast-history-io");
        thread.setDaemon(true);
        return thread;
    });

    private static final List<Toast> entries = new ArrayList<>();
    private static long lastCheckedMillis;

    private ToastHistory() {
    }

    /**
     * Loads toast history from disk and prunes expired entries.
     */
    public static synchronized void load() {
        entries.clear();
        lastCheckedMillis = 0;
        if (!Files.exists(HISTORY_PATH)) {
            return;
        }
        try {
            String raw = Files.readString(HISTORY_PATH, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return;
            }
            JsonElement parsed = JsonParser.parseString(raw);
            if (parsed.isJsonArray()) {
                List<Toast> loaded = GSON.fromJson(parsed, LIST_TYPE);
                if (loaded != null) {
                    entries.addAll(loaded);
                }
            } else if (parsed.isJsonObject()) {
                JsonObject obj = parsed.getAsJsonObject();
                if (obj.has("lastCheckedMillis")) {
                    lastCheckedMillis = obj.get("lastCheckedMillis").getAsLong();
                }
                if (obj.has("entries") && obj.get("entries").isJsonArray()) {
                    List<Toast> loaded = GSON.fromJson(obj.get("entries"), LIST_TYPE);
                    if (loaded != null) {
                        entries.addAll(loaded);
                    }
                }
            }
            prune();
        } catch (Exception e) {
            Mixer.LOGGER.warn("Failed to read {}; starting with empty toast history", HISTORY_PATH, e);
        }
    }

    /**
     * Records a new toast at the front of the history and saves off-thread.
     */
    public static synchronized void record(String title, String subtitle) {
        prune();
        entries.addFirst(new Toast(title, subtitle, System.currentTimeMillis()));
        while (entries.size() > MAX_ENTRIES) {
            entries.removeLast();
        }
        saveAsync();
    }

    /**
     * Returns an unmodifiable snapshot of non-expired history entries (newest first).
     */
    public static synchronized List<Toast> getEntries() {
        prune();
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }

    public static synchronized long getLastCheckedMillis() {
        return lastCheckedMillis;
    }

    public static synchronized void markChecked() {
        lastCheckedMillis = System.currentTimeMillis();
        saveAsync();
    }

    /**
     * Clears all history entries and saves off-thread.
     */
    public static synchronized void clear() {
        entries.clear();
        lastCheckedMillis = System.currentTimeMillis();
        saveAsync();
    }

    private static void prune() {
        long cutoff = System.currentTimeMillis() - EXPIRY_MS;
        entries.removeIf(t -> t == null || t.createdAtMillis() < cutoff);
    }

    private static void saveAsync() {
        JsonObject root = new JsonObject();
        root.addProperty("lastCheckedMillis", lastCheckedMillis);
        root.add("entries", GSON.toJsonTree(new ArrayList<>(entries)));
        String json = GSON.toJson(root);
        IO_EXECUTOR.execute(() -> {
            try {
                Files.createDirectories(HISTORY_PATH.getParent());
                Path tempFile = HISTORY_PATH.resolveSibling(HISTORY_PATH.getFileName() + ".tmp");
                Files.writeString(tempFile, json, StandardCharsets.UTF_8);
                try {
                    Files.move(tempFile, HISTORY_PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(tempFile, HISTORY_PATH, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                Mixer.LOGGER.error("Failed to save {}", HISTORY_PATH, e);
            }
        });
    }
}
