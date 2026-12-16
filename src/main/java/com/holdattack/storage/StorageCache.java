package com.holdattack.storage;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Caches and persists scanned Ender Chest & Backpack inventories per server/SkyBlock profile
 * using compressed NBT written asynchronously off the render thread.
 */
public final class StorageCache {
    public record CachedPage(
            StoragePageSlot slot,
            String title,
            int rows,
            List<ItemStack> items,
            long updatedAtMs
    ) {
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("holdattack-storage");
    private static final Path CONFIG_DIR = FabricLoader.getInstance().getConfigDir();
    private static final Path LEGACY_CACHE_PATH = CONFIG_DIR.resolve("holdattack_storage.dat");
    private static final long FLUSH_DEBOUNCE_MS = 1500L;

    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HoldAttack-StorageIO");
        t.setDaemon(true);
        return t;
    });

    private static final TreeMap<StoragePageSlot, CachedPage> PAGES = new TreeMap<>();
    private static String activeCacheKey = null;
    private static HolderLookup.Provider lastRegistryProvider = null;
    private static boolean dirty = false;
    private static long dirtySinceMs = 0L;

    private StorageCache() {
    }

    public static synchronized void ensureProfileLoaded(Minecraft client) {
        if (client == null || client.level == null) {
            if (dirty && activeCacheKey != null) {
                flushNow(client);
            }
            activeCacheKey = null;
            PAGES.clear();
            dirty = false;
            dirtySinceMs = 0L;
            return;
        }
        lastRegistryProvider = client.level.registryAccess();
        String key = resolveCacheKey(client);
        if (key.equals(activeCacheKey)) {
            return;
        }
        if (dirty && activeCacheKey != null) {
            flushNow(client);
        }
        activeCacheKey = key;
        PAGES.clear();
        dirty = false;
        dirtySinceMs = 0L;

        Path path = cachePathForKey(key);
        boolean migratedFromLegacy = false;
        if (!Files.exists(path) && Files.exists(LEGACY_CACHE_PATH)) {
            loadFromPath(lastRegistryProvider, LEGACY_CACHE_PATH);
            migratedFromLegacy = true;
        } else if (Files.exists(path)) {
            loadFromPath(lastRegistryProvider, path);
        }
        if (migratedFromLegacy) {
            if (!PAGES.isEmpty()) {
                markDirty();
                flushNow(client);
            }
            try {
                Files.move(LEGACY_CACHE_PATH, CONFIG_DIR.resolve("holdattack_storage.dat.migrated"),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception e) {
                LOGGER.warn("Failed to archive legacy storage file {}: {}", LEGACY_CACHE_PATH, e.getMessage());
            }
        }
    }

    private static void loadFromPath(HolderLookup.Provider provider, Path path) {
        try {
            RegistryOps<Tag> ops = provider.createSerializationContext(NbtOps.INSTANCE);
            CompoundTag root = NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
            ListTag pagesList = root.getListOrEmpty("pages");
            PAGES.clear();
            for (int p = 0; p < pagesList.size(); p++) {
                CompoundTag pageTag = pagesList.getCompoundOrEmpty(p);
                int slotIdx = pageTag.getIntOr("slot", -1);
                if (slotIdx < 0 || slotIdx >= StoragePageSlot.TOTAL_SLOTS) {
                    continue;
                }
                StoragePageSlot slot = new StoragePageSlot(slotIdx);
                String title = pageTag.getStringOr("title", slot.defaultName());
                int rows = Math.max(0, Math.min(6, pageTag.getIntOr("rows", 0)));
                long updated = pageTag.getLongOr("updated", 0L);

                List<ItemStack> items = new ArrayList<>(rows * 9);
                for (int k = 0; k < rows * 9; k++) {
                    items.add(ItemStack.EMPTY);
                }
                if (rows > 0) {
                    ListTag itemList = pageTag.getListOrEmpty("items");
                    for (int k = 0; k < itemList.size(); k++) {
                        CompoundTag entryTag = itemList.getCompoundOrEmpty(k);
                        int itemIdx = entryTag.getIntOr("i", -1);
                        Tag serialized = entryTag.get("item");
                        if (itemIdx < 0 || itemIdx >= items.size() || serialized == null) {
                            continue;
                        }
                        ItemStack decoded = ItemStack.CODEC.parse(ops, serialized).result().orElse(ItemStack.EMPTY);
                        items.set(itemIdx, decoded);
                    }
                }
                PAGES.put(slot, new CachedPage(slot, title, rows, Collections.unmodifiableList(items), updated));
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to read cached storage file {}: {}", path, e.getMessage());
        }
    }

    public static synchronized void tickFlush(Minecraft client) {
        if (dirty && dirtySinceMs > 0L && System.currentTimeMillis() - dirtySinceMs >= FLUSH_DEBOUNCE_MS) {
            flushNow(client);
        }
    }

    public static synchronized void flushIfDirty(Minecraft client) {
        if (dirty) {
            flushNow(client);
        }
    }

    private static void flushNow(Minecraft client) {
        HolderLookup.Provider provider = (client != null && client.level != null)
                ? client.level.registryAccess()
                : lastRegistryProvider;
        if (provider == null) {
            return;
        }
        String key = (activeCacheKey != null) ? activeCacheKey : resolveCacheKey(client);
        dirty = false;
        dirtySinceMs = 0L;

        try {
            RegistryOps<Tag> ops = provider.createSerializationContext(NbtOps.INSTANCE);
            CompoundTag root = new CompoundTag();
            ListTag pagesList = new ListTag();

            for (CachedPage page : PAGES.values()) {
                CompoundTag pageTag = new CompoundTag();
                pageTag.putInt("slot", page.slot().index());
                pageTag.putString("title", page.title());
                pageTag.putInt("rows", page.rows());
                pageTag.putLong("updated", page.updatedAtMs());

                if (page.rows() > 0 && !page.items().isEmpty()) {
                    ListTag itemList = new ListTag();
                    for (int i = 0; i < page.items().size(); i++) {
                        ItemStack stack = page.items().get(i);
                        if (stack == null || stack.isEmpty()) {
                            continue;
                        }
                        Tag encoded = ItemStack.CODEC.encodeStart(ops, stack).result().orElse(null);
                        if (encoded != null) {
                            CompoundTag slotTag = new CompoundTag();
                            slotTag.putInt("i", i);
                            slotTag.put("item", encoded);
                            itemList.add(slotTag);
                        }
                    }
                    pageTag.put("items", itemList);
                }
                pagesList.add(pageTag);
            }
            root.put("pages", pagesList);

            Path target = cachePathForKey(key);
            IO_EXECUTOR.execute(() -> writeTagAsync(root, target));
        } catch (Exception e) {
            LOGGER.warn("Failed to encode storage cache snapshot: {}", e.getMessage());
        }
    }

    private static void writeTagAsync(CompoundTag root, Path target) {
        try {
            Files.createDirectories(target.getParent());
            Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
            NbtIo.writeCompressed(root, tmp);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            LOGGER.warn("Failed to write storage cache {}: {}", target, e.getMessage());
        }
    }

    public static synchronized Map<StoragePageSlot, CachedPage> snapshot() {
        return new TreeMap<>(PAGES);
    }

    public static synchronized CachedPage get(StoragePageSlot slot) {
        return PAGES.get(slot);
    }

    public static synchronized int size() {
        return PAGES.size();
    }

    /**
     * Captures unlocked Ender Chest / Backpack slots from Hypixel's 6-row "Storage" menu.
     */
    public static synchronized void captureFromOverview(ChestMenu menu) {
        if (menu == null || menu.getRowCount() < 5 || menu.slots.size() < 45) {
            return;
        }
        boolean anyPopulated = false;
        for (int i = 0; i < 45; i++) {
            if (!menu.getSlot(i).getItem().isEmpty()) {
                anyPopulated = true;
                break;
            }
        }
        if (!anyPopulated) {
            return;
        }

        long now = System.currentTimeMillis();
        boolean changed = false;
        for (int idx = 0; idx < StoragePageSlot.TOTAL_SLOTS; idx++) {
            StoragePageSlot slot = new StoragePageSlot(idx);
            ItemStack icon = menu.getSlot(slot.overviewSlot()).getItem();
            if (icon.isEmpty()) {
                continue;
            }
            String hover = StoragePageSlot.stripFormatting(icon.getHoverName().getString()).trim();
            if (isEmptyStorageSlotItem(icon, hover)) {
                if (PAGES.remove(slot) != null) {
                    changed = true;
                }
                continue;
            }

            String resolvedTitle = hover.isEmpty() ? slot.defaultName() : hover;

            CachedPage existing = PAGES.get(slot);
            if (existing == null) {
                PAGES.put(slot, new CachedPage(slot, resolvedTitle, 0, List.of(), now));
                changed = true;
            } else if (!existing.title().equals(resolvedTitle) && existing.rows() == 0) {
                PAGES.put(slot, new CachedPage(slot, resolvedTitle, 0, List.of(), now));
                changed = true;
            }
        }

        if (changed) {
            markDirty();
        }
    }

    /**
     * Captures live contents from an open Ender Chest or Backpack page (row 0 = Hypixel nav bar, rows 1..N-1 = items).
     */
    public static synchronized void captureFromPage(StoragePageSlot page, String cleanTitle, ChestMenu menu) {
        if (page == null || menu == null) {
            return;
        }
        int menuRows = menu.getRowCount();
        if (menuRows < 2 || menu.slots.size() < menuRows * 9) {
            return;
        }
        boolean navPopulated = false;
        for (int i = 0; i < 9; i++) {
            if (!menu.getSlot(i).getItem().isEmpty()) {
                navPopulated = true;
                break;
            }
        }
        if (!navPopulated) {
            return;
        }

        int contentRows = menuRows - 1;
        int totalItems = contentRows * 9;
        List<ItemStack> items = new ArrayList<>(totalItems);
        for (int i = 0; i < totalItems; i++) {
            ItemStack stack = menu.getSlot(9 + i).getItem();
            items.add(stack.isEmpty() ? ItemStack.EMPTY : stack.copy());
        }

        String title = (cleanTitle == null || cleanTitle.isBlank()) ? page.defaultName() : cleanTitle;
        CachedPage existing = PAGES.get(page);
        if (existing != null
                && existing.rows() == contentRows
                && existing.title().equals(title)
                && itemListsEqual(existing.items(), items)) {
            return;
        }

        PAGES.put(page, new CachedPage(page, title, contentRows, Collections.unmodifiableList(items), System.currentTimeMillis()));
        markDirty();
    }

    private static boolean itemListsEqual(List<ItemStack> first, List<ItemStack> second) {
        if (first.size() != second.size()) {
            return false;
        }
        for (int i = 0; i < first.size(); i++) {
            ItemStack a = first.get(i);
            ItemStack b = second.get(i);
            if (a.isEmpty() != b.isEmpty()) {
                return false;
            }
            if (!a.isEmpty() && (a.getCount() != b.getCount() || !ItemStack.isSameItemSameComponents(a, b))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isEmptyStorageSlotItem(ItemStack stack, String cleanHover) {
        Item item = stack.getItem();
        if (item == Items.STAINED_GLASS_PANE.red()
                || item == Items.STAINED_GLASS_PANE.brown()
                || item == Items.STAINED_GLASS_PANE.gray()
                || item == Items.STAINED_GLASS_PANE.lightGray()
                || item == Items.DYE.gray()) {
            return true;
        }
        if (cleanHover != null && !cleanHover.isEmpty()) {
            String lower = cleanHover.toLowerCase(Locale.ROOT);
            return lower.contains("empty") || lower.contains("locked");
        }
        return false;
    }

    private static String resolveCacheKey(Minecraft client) {
        if (client == null) {
            return "default";
        }
        String serverKey = "singleplayer";
        ServerData serverData = client.getCurrentServer();
        if (serverData != null && serverData.ip != null && !serverData.ip.isBlank()) {
            serverKey = sanitizeKeyPart(serverData.ip);
        }
        String profileKey = detectSkyBlockProfile(client);
        if (profileKey.isEmpty() && activeCacheKey != null && activeCacheKey.startsWith(serverKey + "_")) {
            return activeCacheKey;
        }
        return profileKey.isEmpty() ? serverKey : (serverKey + "_" + profileKey);
    }

    private static String detectSkyBlockProfile(Minecraft client) {
        ClientPacketListener conn = client.getConnection();
        if (conn == null) {
            return "";
        }
        for (PlayerInfo info : conn.getListedOnlinePlayers()) {
            if (info.getTabListDisplayName() == null) {
                continue;
            }
            String clean = StoragePageSlot.stripFormatting(info.getTabListDisplayName().getString()).trim();
            if (clean.startsWith("Profile:")) {
                String rawProfile = clean.substring("Profile:".length()).trim();
                int paren = rawProfile.indexOf('(');
                if (paren > 0) {
                    rawProfile = rawProfile.substring(0, paren).trim();
                }
                return sanitizeKeyPart(rawProfile);
            }
        }
        return "";
    }

    private static String sanitizeKeyPart(String raw) {
        if (raw == null || raw.isBlank()) {
            return "default";
        }
        String cleaned = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]+", "_");
        return cleaned.isEmpty() ? "default" : cleaned;
    }

    private static Path cachePathForKey(String key) {
        return CONFIG_DIR.resolve("holdattack_storage_" + sanitizeKeyPart(key) + ".dat");
    }

    private static void markDirty() {
        dirty = true;
        if (dirtySinceMs == 0L) {
            dirtySinceMs = System.currentTimeMillis();
        }
    }
}
