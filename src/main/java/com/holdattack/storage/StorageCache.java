package com.holdattack.storage;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Caches and persists scanned Ender Chest & Backpack inventories to disk using compressed NBT
 * so full SkyBlock item components (lore, custom heads, stack counts, glint) survive restarts.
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

    private static final Path CACHE_PATH =
            FabricLoader.getInstance().getConfigDir().resolve("holdattack_storage.dat");
    private static final long FLUSH_DEBOUNCE_MS = 1500L;

    private static final TreeMap<StoragePageSlot, CachedPage> PAGES = new TreeMap<>();
    private static boolean loaded = false;
    private static boolean dirty = false;
    private static long dirtySinceMs = 0L;

    private StorageCache() {
    }

    public static synchronized void ensureLoaded(Minecraft client) {
        if (loaded || client == null || client.level == null) {
            return;
        }
        loaded = true;
        if (!Files.exists(CACHE_PATH)) {
            return;
        }
        try {
            RegistryOps<Tag> ops = client.level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            CompoundTag root = NbtIo.readCompressed(CACHE_PATH, NbtAccounter.unlimitedHeap());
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
        } catch (Exception ignored) {
        }
    }

    public static synchronized void tickFlush(Minecraft client) {
        if (dirty && System.currentTimeMillis() - dirtySinceMs >= FLUSH_DEBOUNCE_MS) {
            flushNow(client);
        }
    }

    public static synchronized void flushIfDirty(Minecraft client) {
        if (dirty) {
            flushNow(client);
        }
    }

    private static void flushNow(Minecraft client) {
        if (client == null || client.level == null) {
            return;
        }
        dirty = false;
        try {
            HolderLookup.Provider provider = client.level.registryAccess();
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
            Files.createDirectories(CACHE_PATH.getParent());
            NbtIo.writeCompressed(root, CACHE_PATH);
        } catch (Exception ignored) {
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
        // Wait until ClientboundContainerSetContentPacket has populated the GUI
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
            if (isEmptyStorageSlotItem(icon)) {
                if (PAGES.remove(slot) != null) {
                    changed = true;
                }
                continue;
            }

            String hover = StoragePageSlot.stripFormatting(icon.getHoverName().getString()).trim();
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
        // Guard against reading empty container slots before ClientboundContainerSetContentPacket arrives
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
                && ItemStack.listMatches(existing.items(), items)) {
            return;
        }

        PAGES.put(page, new CachedPage(page, title, contentRows, Collections.unmodifiableList(items), System.currentTimeMillis()));
        markDirty();
    }

    private static boolean isEmptyStorageSlotItem(ItemStack stack) {
        return stack.is(Items.STAINED_GLASS_PANE.red())
                || stack.is(Items.STAINED_GLASS_PANE.brown())
                || stack.is(Items.DYE.gray());
    }

    private static void markDirty() {
        dirty = true;
        if (dirtySinceMs == 0L) {
            dirtySinceMs = System.currentTimeMillis();
        }
    }
}
