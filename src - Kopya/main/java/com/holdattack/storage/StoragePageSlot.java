package com.holdattack.storage;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Identifies one of Hypixel SkyBlock's 27 Storage pages:
 * indices 0..8 = Ender Chest pages 1..9,
 * indices 9..26 = Backpacks 1..18.
 */
public record StoragePageSlot(int index) implements Comparable<StoragePageSlot> {
    public static final int ENDER_CHEST_COUNT = 9;
    public static final int BACKPACK_COUNT = 18;
    public static final int TOTAL_SLOTS = ENDER_CHEST_COUNT + BACKPACK_COUNT;

    private static final Pattern FORMATTING_PATTERN = Pattern.compile("§[0-9a-fk-orA-FK-OR]");
    private static final Pattern ENDER_CHEST_TITLE =
            Pattern.compile("^Ender Chest (?:✦ )?\\(([1-9])/[1-9]\\)$");
    private static final Pattern BACKPACK_TITLE =
            Pattern.compile("^.+Backpack\\s+(?:✦\\s+)?\\(Slot #([0-9]+)\\)$");

    public StoragePageSlot {
        if (index < 0 || index >= TOTAL_SLOTS) {
            throw new IllegalArgumentException("StoragePageSlot index out of bounds: " + index);
        }
    }

    public boolean isEnderChest() {
        return index < ENDER_CHEST_COUNT;
    }

    public boolean isBackpack() {
        return index >= ENDER_CHEST_COUNT;
    }

    /**
     * 1-based page number within its category (1..9 for Ender Chest, 1..18 for Backpack).
     */
    public int pageNumber() {
        return isEnderChest() ? (index + 1) : (index - ENDER_CHEST_COUNT + 1);
    }

    /**
     * Slot index inside Hypixel's 6-row "Storage" menu (9..17 for EC, 27..44 for Backpacks).
     */
    public int overviewSlot() {
        return isEnderChest() ? (9 + index) : (18 + index);
    }

    public String defaultName() {
        return isEnderChest()
                ? ("Ender Chest #" + pageNumber())
                : ("Backpack #" + pageNumber());
    }

    public String shortBadge() {
        return isEnderChest()
                ? ("§dEC #" + pageNumber())
                : ("§6BP #" + pageNumber());
    }

    /**
     * Hypixel command (without leading '/') to directly open this page.
     */
    public String navigateCommand() {
        return isEnderChest()
                ? ("enderchest " + pageNumber())
                : ("backpack " + pageNumber());
    }

    @Override
    public int compareTo(StoragePageSlot other) {
        return Integer.compare(this.index, other.index);
    }

    public static String stripFormatting(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return FORMATTING_PATTERN.matcher(text).replaceAll("");
    }

    public static boolean isStorageOverviewTitle(String rawTitle) {
        return "Storage".equals(stripFormatting(rawTitle).trim());
    }

    /**
     * Parses a ChestMenu screen title into the corresponding StoragePageSlot, or null if unrelated.
     */
    public static StoragePageSlot fromContainerTitle(String rawTitle) {
        String clean = stripFormatting(rawTitle).trim();
        if (clean.isEmpty()) {
            return null;
        }
        Matcher ec = ENDER_CHEST_TITLE.matcher(clean);
        if (ec.matches()) {
            int page = Integer.parseInt(ec.group(1));
            return new StoragePageSlot(page - 1);
        }
        Matcher bp = BACKPACK_TITLE.matcher(clean);
        if (bp.matches()) {
            try {
                int slotNum = Integer.parseInt(bp.group(1));
                if (slotNum >= 1 && slotNum <= BACKPACK_COUNT) {
                    return new StoragePageSlot(ENDER_CHEST_COUNT + slotNum - 1);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }
}
