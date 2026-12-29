package me.fauzanium.mixer.vaultoverview;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import me.fauzanium.mixer.Mixer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.NavigableMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Persistent disk cache for Vault Overview pages, off the render thread and batched every 2 seconds.
 */
public final class VaultCache {
    private static final long BATCH_INTERVAL_MS = 2000L;
    private static final Gson GSON = new GsonBuilder().create();
    private static final Path CACHE_DIR = FabricLoader.getInstance().getConfigDir().resolve("mixer").resolve("vault-cache");
    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "mixer-vault-cache-io");
        thread.setDaemon(true);
        return thread;
    });

    private final CacheKey key;
    private final Path filePath;
    private boolean dirty;
    private volatile boolean loaded;
    private long lastWriteAtMillis;

    public VaultCache(CacheKey key) {
        this.key = key;
        this.filePath = CACHE_DIR.resolve(key.toFileName());
    }

    public CacheKey getKey() {
        return key;
    }

    public void markDirty() {
        this.dirty = true;
    }

    /**
     * Loads cached pages off the render thread and merges them into {@code targetPages} on the client thread.
     */
    public void loadAsync(HolderLookup.Provider registries, NavigableMap<Integer, Page> targetPages) {
        RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, registries);
        IO_EXECUTOR.execute(() -> {
            if (!Files.exists(filePath)) {
                loaded = true;
                return;
            }
            List<Page> loadedPages = new ArrayList<>();
            try {
                String raw = Files.readString(filePath, StandardCharsets.UTF_8);
                if (raw.isBlank()) {
                    loaded = true;
                    return;
                }
                JsonElement rootEl = JsonParser.parseString(raw);
                if (!rootEl.isJsonObject()) {
                    Mixer.LOGGER.warn("Damaged vault cache {} (not an object); ignoring", filePath);
                    loaded = true;
                    return;
                }
                JsonObject root = rootEl.getAsJsonObject();
                JsonArray pagesArr = root.getAsJsonArray("pages");
                if (pagesArr == null) {
                    loaded = true;
                    return;
                }
                for (JsonElement el : pagesArr) {
                    if (!el.isJsonObject()) {
                        continue;
                    }
                    JsonObject obj = el.getAsJsonObject();
                    int number = obj.get("number").getAsInt();
                    int rows = Math.clamp(obj.get("rows").getAsInt(), 1, 6);
                    long updatedMs = obj.has("lastUpdated") ? obj.get("lastUpdated").getAsLong() : System.currentTimeMillis();

                    Page page = new Page(number);
                    page.rows = rows;
                    page.state = PageState.CACHED;
                    page.lastUpdated = Instant.ofEpochMilli(updatedMs);

                    JsonArray itemsArr = obj.getAsJsonArray("items");
                    if (itemsArr != null) {
                        for (JsonElement itemEl : itemsArr) {
                            ItemStack stack = ItemStack.OPTIONAL_CODEC.parse(ops, itemEl)
                                    .resultOrPartial(err -> Mixer.LOGGER.debug("Skipping damaged cached item: {}", err))
                                    .orElse(ItemStack.EMPTY);
                            page.items.add(stack);
                        }
                    }
                    loadedPages.add(page);
                }
            } catch (Exception e) {
                Mixer.LOGGER.warn("Failed to load vault cache {}; ignoring", filePath, e);
                loaded = true;
                return;
            }

            Minecraft.getInstance().execute(() -> {
                if (!VaultOverviewFeature.getInstance().isCurrentCache(this)) {
                    return;
                }
                for (Page loadedPage : loadedPages) {
                    Page existing = targetPages.get(loadedPage.number);
                    if (existing == null || existing.lastUpdated == null) {
                        targetPages.put(loadedPage.number, loadedPage);
                    }
                }
                loaded = true;
            });
        });
    }

    /**
     * Snapshots dirty cached pages on the client thread and writes them off-thread if due or forced.
     */
    public void flushIfNeeded(HolderLookup.Provider registries, NavigableMap<Integer, Page> pages, boolean force) {
        if (!loaded || !dirty || registries == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!force && now - lastWriteAtMillis < BATCH_INTERVAL_MS) {
            return;
        }
        dirty = false;
        lastWriteAtMillis = now;

        RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, registries);
        JsonObject root = new JsonObject();
        JsonArray pagesArr = new JsonArray();

        for (Page page : pages.values()) {
            if (page.lastUpdated == null || page.state == PageState.LOCKED) {
                continue;
            }
            JsonObject obj = new JsonObject();
            obj.addProperty("number", page.number);
            obj.addProperty("rows", page.rows);
            obj.addProperty("lastUpdated", page.lastUpdated != null ? page.lastUpdated.toEpochMilli() : now);

            JsonArray itemsArr = new JsonArray();
            for (ItemStack stack : page.items) {
                ItemStack safeStack = stack != null ? stack : ItemStack.EMPTY;
                JsonElement encoded = ItemStack.OPTIONAL_CODEC.encodeStart(ops, safeStack)
                        .resultOrPartial(err -> Mixer.LOGGER.debug("Failed to encode cached item: {}", err))
                        .orElseGet(JsonObject::new);
                itemsArr.add(encoded);
            }
            obj.add("items", itemsArr);
            pagesArr.add(obj);
        }
        root.add("pages", pagesArr);

        String json = GSON.toJson(root);
        IO_EXECUTOR.execute(() -> writeSnapshot(json));
    }

    private void writeSnapshot(String json) {
        try {
            Files.createDirectories(filePath.getParent());
            Path tempFile = filePath.resolveSibling(filePath.getFileName() + ".tmp");
            Files.writeString(tempFile, json, StandardCharsets.UTF_8);
            try {
                Files.move(tempFile, filePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tempFile, filePath, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            Mixer.LOGGER.error("Failed to save vault cache {}", filePath, e);
        }
    }
}
