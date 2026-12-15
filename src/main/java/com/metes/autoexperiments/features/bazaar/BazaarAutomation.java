package com.metes.autoexperiments.features.bazaar;

import com.metes.autoexperiments.mixin.SignEditScreenAccessor;
import com.metes.autoexperiments.util.ItemUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Locale;

/**
 * Automates buying Mithril Plate materials and placing Enchanted Diamond Block buy orders in Bazaar.
 * Strictly waits for each expected GUI screen and button item to finish syncing before clicking.
 */
public class BazaarAutomation {
    public static final BazaarAutomation INSTANCE = new BazaarAutomation();

    private static final int SEARCH_SLOT = 45;
    private static final int BUY_INSTANTLY_SLOT = 10;
    private static final int CREATE_ORDER_SLOT = 15;
    private static final int CUSTOM_AMOUNT_SLOT = 16;
    private static final int TOP_ORDER_SLOT = 12;
    private static final int CONFIRM_SLOT = 13;
    private static final int GO_BACK_SLOT = 31;

    private static final String[] MATERIAL_SEARCH = { "ron block", "golden plate", "ned t", "ned m" };
    private static final String[] MATERIAL_NAMES = {
            "Enchanted Iron Block", "Golden Plate", "Refined Titanium", "Refined Mithril"
    };
    private static final int[] MATERIAL_MULTIPLIER = { 1, 1, 1, 5 };

    private enum State {
        IDLE,
        CLICKING_SEARCH,
        WAITING_SIGN,
        WAITING_RESULTS,
        WAITING_ITEM_GUI,
        CLICKING_CUSTOM,
        WAITING_AMOUNT_SIGN,
        CLICKING_TOP_ORDER,
        CLICKING_CONFIRM,
        CLICKING_BACK
    }

    private State state = State.IDLE;
    private long lastActionTime = 0L;
    private long stateEnteredTime = 0L;
    private long transitionGraceUntil = 0L;
    private int lastClickedContainerId = -1;
    private long lastBackClickTime = 0L;

    private Screen activeSignScreen = null;
    private long signOpenedAt = 0L;
    private boolean signTextWritten = false;
    private long signSubmitAt = 0L;

    private static final long ACTION_DELAY = 380L;
    private static final long BACK_RETRY_DELAY = 850L;
    private static final long TRANSITION_GRACE_MS = 1800L;
    private static final long STAGE_TIMEOUT_MS = 10000L;
    private static final long SIGN_OPEN_SETTLE_MS = 220L;
    private static final long SIGN_SUBMIT_DELAY_MS = 220L;

    private boolean placingOrder = false;
    private int currentMaterialIndex = 0;
    private int targetQuantity = 0;
    private String currentSearchTerm = "";
    private int currentAmount = 0;

    public void startBuyMaterials(int quantity) {
        if (state != State.IDLE) {
            forceStop();
        }

        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof ContainerScreen)) {
            ItemUtils.sendChat("§c[Bazaar] Must be in Bazaar GUI!");
            return;
        }

        targetQuantity = quantity;
        currentMaterialIndex = 0;
        placingOrder = false;
        currentSearchTerm = MATERIAL_SEARCH[0];
        currentAmount = quantity * MATERIAL_MULTIPLIER[0];
        lastClickedContainerId = -1;
        lastBackClickTime = 0L;

        ItemUtils.sendChat("§e[Bazaar] Starting to buy materials for " + quantity + " Mithril Plates...");
        long now = System.currentTimeMillis();
        setState(State.CLICKING_SEARCH, now);
        lastActionTime = now;
        transitionGraceUntil = now + TRANSITION_GRACE_MS;
    }

    public void startPlaceOrder(int quantity) {
        if (state != State.IDLE) {
            forceStop();
        }

        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof ContainerScreen)) {
            ItemUtils.sendChat("§c[Bazaar] Must be in Bazaar GUI!");
            return;
        }

        targetQuantity = quantity;
        placingOrder = true;
        currentSearchTerm = "amond Block";
        currentAmount = quantity;
        lastClickedContainerId = -1;
        lastBackClickTime = 0L;

        ItemUtils.sendChat("§e[Bazaar] Placing buy order for " + quantity + " Enchanted Diamond Blocks...");
        long now = System.currentTimeMillis();
        setState(State.CLICKING_SEARCH, now);
        lastActionTime = now;
        transitionGraceUntil = now + TRANSITION_GRACE_MS;
    }

    public void stop() {
        if (state != State.IDLE) {
            ItemUtils.sendChat("§c[Bazaar] Automation stopped.");
        }
        forceStop();
    }

    private void forceStop() {
        state = State.IDLE;
        placingOrder = false;
        lastClickedContainerId = -1;
        lastBackClickTime = 0L;
        resetSignState();
    }

    private void resetSignState() {
        activeSignScreen = null;
        signOpenedAt = 0L;
        signTextWritten = false;
        signSubmitAt = 0L;
    }

    public boolean isRunning() {
        return state != State.IDLE;
    }

    private void setState(State next, long now) {
        state = next;
        stateEnteredTime = now;
        resetSignState();
    }

    public void onTick(Minecraft client) {
        if (state == State.IDLE || client.player == null) {
            return;
        }

        long now = System.currentTimeMillis();
        if (now - stateEnteredTime > STAGE_TIMEOUT_MS) {
            ItemUtils.sendChat("§c[Bazaar] Timed out waiting at " + state.name() + ". Stopping.");
            forceStop();
            return;
        }

        Screen currentScreen = client.gui.screen();
        if (currentScreen instanceof AbstractSignEditScreen signScreen) {
            handleSignGui(signScreen, now);
            return;
        }

        if ((state == State.WAITING_SIGN || state == State.WAITING_AMOUNT_SIGN)
                && currentScreen != null
                && !(currentScreen instanceof ContainerScreen)) {
            if (handleCustomSearchOverlay(currentScreen, now)) {
                return;
            }
        }

        if (now - lastActionTime < ACTION_DELAY) {
            return;
        }

        if (!(currentScreen instanceof ContainerScreen containerScreen)) {
            if (state != State.WAITING_SIGN && state != State.WAITING_AMOUNT_SIGN && now > transitionGraceUntil) {
                ItemUtils.sendChat("§c[Bazaar] GUI closed unexpectedly. Stopping.");
                forceStop();
            }
            return;
        }

        ChestMenu menu = containerScreen.getMenu();
        String guiName = ItemUtils.getCleanScreenTitle(containerScreen);
        processState(client, menu, guiName, now);
    }

    private void processState(Minecraft client, ChestMenu menu, String guiName, long now) {
        String titleLower = guiName.toLowerCase(Locale.ROOT);
        int cid = menu.containerId;

        switch (state) {
            case CLICKING_SEARCH -> {
                if (!titleLower.contains("bazaar")) {
                    return;
                }
                int searchSlot = findSlotByName(menu, SEARCH_SLOT, "search");
                if (searchSlot >= 0) {
                    ItemUtils.clickSlot(client, menu, searchSlot);
                    lastClickedContainerId = cid;
                    setState(State.WAITING_SIGN, now);
                    lastActionTime = now + 150L;
                    transitionGraceUntil = now + TRANSITION_GRACE_MS;
                }
            }
            case WAITING_SIGN -> {
                // Handled when AbstractSignEditScreen or custom search overlay opens
            }
            case WAITING_RESULTS -> {
                if (cid == lastClickedContainerId) {
                    return;
                }
                if (!titleLower.contains("bazaar") && !titleLower.contains("search")) {
                    return;
                }
                int itemSlot = findItemInResults(menu, getCurrentMaterialName());
                if (itemSlot >= 0) {
                    ItemUtils.clickSlot(client, menu, itemSlot);
                    lastClickedContainerId = cid;
                    setState(State.WAITING_ITEM_GUI, now);
                    lastActionTime = now;
                    transitionGraceUntil = now + TRANSITION_GRACE_MS;
                }
            }
            case WAITING_ITEM_GUI -> {
                if (cid == lastClickedContainerId) {
                    return;
                }
                if (titleLower.contains("confirm") || titleLower.contains("instant buy") || titleLower.contains("how many")) {
                    return;
                }
                if (!isItemGui(guiName)) {
                    return;
                }
                int targetSlot = placingOrder
                        ? findSlotByName(menu, CREATE_ORDER_SLOT, "create buy order")
                        : findSlotByName(menu, BUY_INSTANTLY_SLOT, "buy instantly");
                if (targetSlot >= 0) {
                    ItemUtils.clickSlot(client, menu, targetSlot);
                    lastClickedContainerId = cid;
                    setState(State.CLICKING_CUSTOM, now);
                    lastActionTime = now;
                    transitionGraceUntil = now + TRANSITION_GRACE_MS;
                }
            }
            case CLICKING_CUSTOM -> {
                if (cid == lastClickedContainerId) {
                    return;
                }
                // Wait until the actual "Instant Buy" / "How many" menu with "Custom Amount" has loaded
                if (titleLower.contains("confirm")) {
                    return;
                }
                int customSlot = findCustomAmountSlot(menu);
                if (customSlot >= 0) {
                    ItemUtils.clickSlot(client, menu, customSlot);
                    lastClickedContainerId = cid;
                    setState(State.WAITING_AMOUNT_SIGN, now);
                    lastActionTime = now + 150L;
                    transitionGraceUntil = now + TRANSITION_GRACE_MS;
                }
            }
            case WAITING_AMOUNT_SIGN -> {
                // Handled when AbstractSignEditScreen or custom overlay opens
            }
            case CLICKING_TOP_ORDER -> {
                if (!placingOrder || cid == lastClickedContainerId) {
                    return;
                }
                if (titleLower.contains("confirm")) {
                    return;
                }
                int topSlot = findSlotByName(menu, TOP_ORDER_SLOT, "top order");
                if (topSlot >= 0) {
                    ItemUtils.clickSlot(client, menu, topSlot);
                    lastClickedContainerId = cid;
                    setState(State.CLICKING_CONFIRM, now);
                    lastActionTime = now;
                    transitionGraceUntil = now + TRANSITION_GRACE_MS;
                }
            }
            case CLICKING_CONFIRM -> {
                if (cid == lastClickedContainerId) {
                    return;
                }
                if (!titleLower.contains("confirm")) {
                    return;
                }
                int confirmSlot = findConfirmSlot(menu);
                if (confirmSlot >= 0) {
                    ItemUtils.clickSlot(client, menu, confirmSlot);
                    lastClickedContainerId = cid;
                    lastBackClickTime = 0L;
                    if (placingOrder) {
                        ItemUtils.sendChat("§a[Bazaar] Order placed successfully!");
                        if (client.player != null) {
                            client.player.closeContainer();
                        }
                        forceStop();
                    } else {
                        setState(State.CLICKING_BACK, now);
                        lastActionTime = now + 120L;
                        transitionGraceUntil = now + TRANSITION_GRACE_MS;
                    }
                }
            }
            case CLICKING_BACK -> {
                // Check if we're already back in a Bazaar view with the Search sign visible
                int searchSlot = findSlotByName(menu, SEARCH_SLOT, "search");
                if (searchSlot >= 0 && titleLower.contains("bazaar")) {
                    currentMaterialIndex++;
                    if (currentMaterialIndex < MATERIAL_SEARCH.length) {
                        currentSearchTerm = MATERIAL_SEARCH[currentMaterialIndex];
                        currentAmount = targetQuantity * MATERIAL_MULTIPLIER[currentMaterialIndex];
                        lastClickedContainerId = -1;
                        setState(State.CLICKING_SEARCH, now);
                        ItemUtils.sendChat("§e[Bazaar] Buying " + currentAmount + "x "
                                + MATERIAL_NAMES[currentMaterialIndex] + "...");
                    } else {
                        ItemUtils.sendChat("§a[Bazaar] All materials purchased successfully!");
                        forceStop();
                    }
                    lastActionTime = now;
                    return;
                }

                // Wait for container change after Confirm/Back, or retry after BACK_RETRY_DELAY
                if (cid == lastClickedContainerId && (now - lastBackClickTime < BACK_RETRY_DELAY)) {
                    return;
                }

                int backSlot = findSlotByName(menu, GO_BACK_SLOT, "go back");
                if (backSlot >= 0) {
                    ItemUtils.clickSlot(client, menu, backSlot);
                    lastClickedContainerId = cid;
                    lastBackClickTime = now;
                    lastActionTime = now;
                    transitionGraceUntil = now + TRANSITION_GRACE_MS;
                }
            }
            default -> {
            }
        }
    }

    private void handleSignGui(AbstractSignEditScreen signScreen, long now) {
        final String textToType;
        if (state == State.WAITING_SIGN) {
            textToType = currentSearchTerm;
        } else if (state == State.WAITING_AMOUNT_SIGN) {
            textToType = String.valueOf(currentAmount);
        } else {
            return;
        }

        if (signScreen != activeSignScreen) {
            activeSignScreen = signScreen;
            signOpenedAt = now;
            signTextWritten = false;
            signSubmitAt = 0L;
            return;
        }

        if (now - signOpenedAt < SIGN_OPEN_SETTLE_MS) {
            return;
        }

        if (!signTextWritten) {
            SignEditScreenAccessor accessor = (SignEditScreenAccessor) signScreen;
            accessor.setLine(0);
            accessor.invokeSetMessage(textToType);
            signTextWritten = true;
            signSubmitAt = now + SIGN_SUBMIT_DELAY_MS;
            return;
        }

        if (now < signSubmitAt) {
            return;
        }

        if (state == State.WAITING_SIGN) {
            setState(State.WAITING_RESULTS, now);
        } else {
            setState(placingOrder ? State.CLICKING_TOP_ORDER : State.CLICKING_CONFIRM, now);
        }

        signScreen.onClose();
        resetSignState();

        lastActionTime = now + 260L;
        transitionGraceUntil = now + TRANSITION_GRACE_MS;
    }

    /**
     * Supports Skyblocker's OverlayScreen (and any other mod search overlay that replaces the Bazaar sign with an EditBox).
     */
    private boolean handleCustomSearchOverlay(Screen screen, long now) {
        EditBox searchBox = null;
        for (GuiEventListener child : screen.children()) {
            if (child instanceof EditBox editBox) {
                searchBox = editBox;
                break;
            }
        }
        if (searchBox == null) {
            return false;
        }

        final String textToType;
        if (state == State.WAITING_SIGN) {
            textToType = currentSearchTerm;
        } else if (state == State.WAITING_AMOUNT_SIGN) {
            textToType = String.valueOf(currentAmount);
        } else {
            return false;
        }

        if (screen != activeSignScreen) {
            activeSignScreen = screen;
            signOpenedAt = now;
            signTextWritten = false;
            signSubmitAt = 0L;
            return true;
        }

        if (now - signOpenedAt < SIGN_OPEN_SETTLE_MS) {
            return true;
        }

        if (!signTextWritten) {
            searchBox.setValue(textToType);
            signTextWritten = true;
            signSubmitAt = now + SIGN_SUBMIT_DELAY_MS;
            return true;
        }

        if (now < signSubmitAt) {
            return true;
        }

        if (state == State.WAITING_SIGN) {
            setState(State.WAITING_RESULTS, now);
        } else {
            setState(placingOrder ? State.CLICKING_TOP_ORDER : State.CLICKING_CONFIRM, now);
        }

        screen.onClose();
        resetSignState();

        lastActionTime = now + 260L;
        transitionGraceUntil = now + TRANSITION_GRACE_MS;
        return true;
    }

    private String getCurrentMaterialName() {
        if (placingOrder) {
            return "Enchanted Diamond Block";
        }
        return MATERIAL_NAMES[currentMaterialIndex];
    }

    private static int findSlotByName(ChestMenu menu, int preferredSlot, String needleLower) {
        int containerSize = Math.min(54, menu.getContainer().getContainerSize());
        if (preferredSlot >= 0 && preferredSlot < containerSize) {
            ItemStack pref = menu.getContainer().getItem(preferredSlot);
            if (!pref.isEmpty() && ItemUtils.getCleanName(pref).toLowerCase(Locale.ROOT).contains(needleLower)) {
                return preferredSlot;
            }
        }
        for (int i = 0; i < containerSize; i++) {
            ItemStack stack = menu.getContainer().getItem(i);
            if (!stack.isEmpty() && ItemUtils.getCleanName(stack).toLowerCase(Locale.ROOT).contains(needleLower)) {
                return i;
            }
        }
        return -1;
    }

    private static int findCustomAmountSlot(ChestMenu menu) {
        int slot = findSlotByName(menu, CUSTOM_AMOUNT_SLOT, "custom amount");
        if (slot < 0) {
            return -1;
        }
        ItemStack stack = menu.getContainer().getItem(slot);
        // Make sure it's the "Custom Amount" sign button (not the final Confirm Instant Buy item)
        for (String line : ItemUtils.getCleanLore(stack)) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.contains("click to buy") || l.contains("click to submit")) {
                return -1;
            }
        }
        return slot;
    }

    private static int findConfirmSlot(ChestMenu menu) {
        int containerSize = Math.min(54, menu.getContainer().getContainerSize());
        if (CONFIRM_SLOT < containerSize) {
            ItemStack stack = menu.getContainer().getItem(CONFIRM_SLOT);
            if (isConfirmButton(stack)) {
                return CONFIRM_SLOT;
            }
        }
        for (int i = 0; i < containerSize; i++) {
            ItemStack stack = menu.getContainer().getItem(i);
            if (isConfirmButton(stack)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isConfirmButton(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        String name = ItemUtils.getCleanName(stack).toLowerCase(Locale.ROOT);
        if (name.contains("go back") || name.contains("close") || name.isBlank()) {
            return false;
        }
        if (name.contains("confirm") || name.contains("buy order") || name.contains("buy instantly")
                || name.contains("custom amount")) {
            return true;
        }
        List<String> lore = ItemUtils.getCleanLore(stack);
        for (String line : lore) {
            String l = line.toLowerCase(Locale.ROOT);
            if (l.contains("click to buy") || l.contains("click to submit") || l.contains("click to confirm")) {
                return true;
            }
        }
        return false;
    }

    private static int findItemInResults(ChestMenu menu, String itemName) {
        int containerSize = Math.min(54, menu.getContainer().getContainerSize());
        String targetLower = itemName.toLowerCase(Locale.ROOT);
        int partialMatch = -1;
        for (int i = 0; i < containerSize; i++) {
            ItemStack stack = menu.getContainer().getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            String clean = ItemUtils.getCleanName(stack).trim();
            if (clean.equalsIgnoreCase(itemName)) {
                return i;
            }
            if (partialMatch < 0 && clean.toLowerCase(Locale.ROOT).contains(targetLower)) {
                partialMatch = i;
            }
        }
        return partialMatch;
    }

    private static boolean isItemGui(String guiName) {
        return guiName.contains("Enchanted Iron Block")
                || guiName.contains("Golden Plate")
                || guiName.contains("Refined Titanium")
                || guiName.contains("Refined Mithril")
                || guiName.contains("Enchanted Diamond Block")
                || guiName.contains("➜");
    }
}
