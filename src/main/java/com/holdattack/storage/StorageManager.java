package com.holdattack.storage;

import com.holdattack.HoldAttackClient;
import com.holdattack.HoldAttackConfig;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.inventory.ChestMenu;

import java.util.Locale;

/**
 * Coordinates when to replace Hypixel's Storage/EC/Backpack ContainerScreens with the scrollable overview,
 * preserves cursor/scroll state during page hops, and handles /bp & /ec command integration.
 */
public final class StorageManager {
    private static final long NAV_TIMEOUT_MS = 1400L;

    private static boolean bypassOverlay = false;
    private static boolean sendingInternalCommand = false;
    private static long navigatingUntilMs = 0L;
    private static StoragePageSlot pendingScrollTarget = null;
    private static double savedCursorX = -1.0;
    private static double savedCursorY = -1.0;

    private StorageManager() {
    }

    public static boolean shouldReplace(ContainerScreen screen) {
        if (screen == null || screen.getClass() != ContainerScreen.class) {
            return false;
        }
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg == null || !cfg.storageOverlayEnabled || bypassOverlay) {
            return false;
        }
        String rawTitle = screen.getTitle().getString();
        return StoragePageSlot.isStorageOverviewTitle(rawTitle)
                || StoragePageSlot.fromContainerTitle(rawTitle) != null;
    }

    public static StoragePageSlot getActivePage(ContainerScreen screen) {
        if (screen == null) {
            return null;
        }
        return StoragePageSlot.fromContainerTitle(screen.getTitle().getString());
    }

    public static boolean isNavigating() {
        return System.currentTimeMillis() <= navigatingUntilMs;
    }

    public static void cancelNavigation() {
        navigatingUntilMs = 0L;
        savedCursorX = -1.0;
        savedCursorY = -1.0;
    }

    public static StoragePageSlot consumePendingScrollTarget() {
        StoragePageSlot target = pendingScrollTarget;
        pendingScrollTarget = null;
        return target;
    }

    /**
     * Switches directly to another Ender Chest or Backpack page while preserving scroll & cursor position.
     */
    public static void navigateToPage(Minecraft client, StoragePageSlot target) {
        if (client == null || client.player == null || client.player.connection == null || target == null) {
            return;
        }
        StorageCache.flushIfDirty(client);
        savedCursorX = client.mouseHandler.xpos();
        savedCursorY = client.mouseHandler.ypos();
        navigatingUntilMs = System.currentTimeMillis() + NAV_TIMEOUT_MS;
        bypassOverlay = false;
        pendingScrollTarget = target;
        sendCommandDirect(client, target.navigateCommand());
    }

    /**
     * Temporarily reveals Hypixel's vanilla Storage menu (so users can put/remove/dye backpacks).
     */
    public static void openVanillaStorage(Minecraft client, boolean alreadyOnOverview) {
        bypassOverlay = true;
        cancelNavigation();
        if (!alreadyOnOverview && client != null && client.player != null && client.player.connection != null) {
            sendCommandDirect(client, "storage");
        }
    }

    public static void sendCommandDirect(Minecraft client, String commandWithoutSlash) {
        if (client == null || client.player == null || client.player.connection == null || commandWithoutSlash == null) {
            return;
        }
        sendingInternalCommand = true;
        try {
            client.player.connection.sendCommand(commandWithoutSlash);
        } finally {
            sendingInternalCommand = false;
        }
    }

    public static void onStorageScreenOpened(Minecraft client) {
        if (client != null && isNavigating() && savedCursorX >= 0.0 && savedCursorY >= 0.0) {
            InputConstants.releaseMouse(client.getWindow(), savedCursorX, savedCursorY);
        }
        cancelNavigation();
    }

    public static void onContainerClosedPacket(Minecraft client) {
        if (client == null) {
            return;
        }
        StorageCache.flushIfDirty(client);
        if (isNavigating() && client.gui.screen() == null) {
            client.gui.setScreen(new StorageOverviewScreen(null, true));
            if (savedCursorX >= 0.0 && savedCursorY >= 0.0) {
                InputConstants.releaseMouse(client.getWindow(), savedCursorX, savedCursorY);
            }
        }
    }

    /**
     * Intercepts /bp, /ec, /storageoverview to seamlessly open the Storage Overview.
     * Returns true if the outgoing command was handled/cancelled by us.
     */
    public static boolean interceptOutgoingCommand(Minecraft client, String rawCommand) {
        if (sendingInternalCommand || rawCommand == null) {
            return false;
        }
        String trimmed = rawCommand.trim();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        if (trimmed.isEmpty()) {
            return false;
        }

        String[] parts = trimmed.split("\\s+");
        String cmd = parts[0].toLowerCase(Locale.ROOT);

        if ("sbo".equals(cmd) || "storageoverview".equals(cmd)) {
            if (client != null) {
                client.execute(() -> client.gui.setScreen(new StorageOverviewScreen(null, false)));
            }
            return true;
        }

        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg == null || !cfg.storageOverlayEnabled) {
            return false;
        }

        if (("bp".equals(cmd) || "backpack".equals(cmd)) && parts.length == 1) {
            // Bare /bp opens Hypixel's Storage overview (which our overlay turns into the scrollable all-pages view)
            bypassOverlay = false;
            pendingScrollTarget = new StoragePageSlot(StoragePageSlot.ENDER_CHEST_COUNT);
            sendCommandDirect(client, "storage");
            return true;
        }

        if (("bp".equals(cmd) || "backpack".equals(cmd)) && parts.length >= 2) {
            Integer bpNum = tryParseInt(parts[1]);
            if (bpNum != null && bpNum >= 1 && bpNum <= StoragePageSlot.BACKPACK_COUNT) {
                bypassOverlay = false;
                pendingScrollTarget = new StoragePageSlot(StoragePageSlot.ENDER_CHEST_COUNT + bpNum - 1);
            }
            return false;
        }

        if ("ec".equals(cmd) || "enderchest".equals(cmd) || "storage".equals(cmd)) {
            bypassOverlay = false;
            if (("ec".equals(cmd) || "enderchest".equals(cmd))) {
                Integer ecNum = (parts.length >= 2) ? tryParseInt(parts[1]) : 1;
                if (ecNum != null && ecNum >= 1 && ecNum <= StoragePageSlot.ENDER_CHEST_COUNT) {
                    pendingScrollTarget = new StoragePageSlot(ecNum - 1);
                }
            }
            return false;
        }

        return false;
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        if (client == null) {
            return;
        }
        StorageCache.ensureLoaded(client);
        StorageCache.tickFlush(client);

        if (client.gui.screen() instanceof ContainerScreen cs) {
            captureScreen(cs);
        } else if (!(client.gui.screen() instanceof StorageOverviewScreen) && !isNavigating()) {
            bypassOverlay = false;
        }
    }

    public static void captureScreen(ContainerScreen cs) {
        if (cs == null) {
            return;
        }
        String rawTitle = cs.getTitle().getString();
        ChestMenu menu = cs.getMenu();
        if (StoragePageSlot.isStorageOverviewTitle(rawTitle)) {
            StorageCache.captureFromOverview(menu);
        } else {
            StoragePageSlot page = StoragePageSlot.fromContainerTitle(rawTitle);
            if (page != null) {
                String cleanTitle = StoragePageSlot.stripFormatting(rawTitle).trim();
                StorageCache.captureFromPage(page, cleanTitle, menu);
            }
        }
    }

    private static Integer tryParseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
