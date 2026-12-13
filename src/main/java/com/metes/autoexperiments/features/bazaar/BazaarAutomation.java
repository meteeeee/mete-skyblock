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

/**
 * Automates buying Mithril Plate materials and placing Enchanted Diamond Block buy orders in Bazaar.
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
        CLICKING_BACK,
        CLICKING_BACK_2
    }

    private State state = State.IDLE;
    private long lastActionTime = 0L;
    private static final long ACTION_DELAY = 220L;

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

        ItemUtils.sendChat("§e[Bazaar] Starting to buy materials for " + quantity + " Mithril Plates...");

        state = State.CLICKING_SEARCH;
        currentSearchTerm = MATERIAL_SEARCH[0];
        currentAmount = quantity * MATERIAL_MULTIPLIER[0];
        lastActionTime = System.currentTimeMillis();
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

        ItemUtils.sendChat("§e[Bazaar] Placing buy order for " + quantity + " Enchanted Diamond Blocks...");

        state = State.CLICKING_SEARCH;
        currentSearchTerm = "amond Block";
        currentAmount = quantity;
        lastActionTime = System.currentTimeMillis();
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
    }

    public boolean isRunning() {
        return state != State.IDLE;
    }

    public void onTick(Minecraft client) {
        if (state == State.IDLE || client.player == null) {
            return;
        }

        long now = System.currentTimeMillis();
        if (now - lastActionTime < ACTION_DELAY) {
            return;
        }

        Screen currentScreen = client.gui.screen();
        if (currentScreen instanceof AbstractSignEditScreen signScreen) {
            handleSignGui(signScreen);
            return;
        }

        if ((state == State.WAITING_SIGN || state == State.WAITING_AMOUNT_SIGN)
                && currentScreen != null
                && !(currentScreen instanceof ContainerScreen)) {
            if (handleCustomSearchOverlay(currentScreen)) {
                return;
            }
        }

        if (!(currentScreen instanceof ContainerScreen containerScreen)) {
            if (state != State.WAITING_SIGN && state != State.WAITING_AMOUNT_SIGN) {
                ItemUtils.sendChat("§c[Bazaar] GUI closed unexpectedly. Stopping.");
                stop();
            }
            return;
        }

        ChestMenu menu = containerScreen.getMenu();
        String guiName = ItemUtils.getCleanScreenTitle(containerScreen);
        processState(client, menu, guiName);
    }

    private void processState(Minecraft client, ChestMenu menu, String guiName) {
        long now = System.currentTimeMillis();

        switch (state) {
            case CLICKING_SEARCH -> {
                if (guiName.contains("Bazaar")) {
                    ItemUtils.clickSlot(client, menu, SEARCH_SLOT);
                    state = State.WAITING_SIGN;
                    lastActionTime = now + 400L;
                }
            }
            case WAITING_SIGN -> {
                // Handled when AbstractSignEditScreen opens
            }
            case WAITING_RESULTS -> {
                if (guiName.contains("Bazaar")) {
                    int itemSlot = findItemInResults(menu, getCurrentMaterialName());
                    if (itemSlot >= 0) {
                        ItemUtils.clickSlot(client, menu, itemSlot);
                        state = State.WAITING_ITEM_GUI;
                        lastActionTime = now;
                    }
                }
            }
            case WAITING_ITEM_GUI -> {
                if (isItemGui(guiName)) {
                    ItemUtils.clickSlot(client, menu, placingOrder ? CREATE_ORDER_SLOT : BUY_INSTANTLY_SLOT);
                    state = State.CLICKING_CUSTOM;
                    lastActionTime = now;
                }
            }
            case CLICKING_CUSTOM -> {
                ItemUtils.clickSlot(client, menu, CUSTOM_AMOUNT_SLOT);
                state = State.WAITING_AMOUNT_SIGN;
                lastActionTime = now + 200L;
            }
            case WAITING_AMOUNT_SIGN -> {
                // Handled when AbstractSignEditScreen opens
            }
            case CLICKING_TOP_ORDER -> {
                if (placingOrder) {
                    ItemUtils.clickSlot(client, menu, TOP_ORDER_SLOT);
                    state = State.CLICKING_CONFIRM;
                    lastActionTime = now;
                }
            }
            case CLICKING_CONFIRM -> {
                ItemUtils.clickSlot(client, menu, CONFIRM_SLOT);
                if (placingOrder) {
                    ItemUtils.sendChat("§a[Bazaar] Order placed successfully!");
                    if (client.player != null) {
                        client.player.closeContainer();
                    }
                    state = State.IDLE;
                    placingOrder = false;
                } else {
                    state = State.CLICKING_BACK;
                }
                lastActionTime = now;
            }
            case CLICKING_BACK, CLICKING_BACK_2 -> {
                boolean inMainBazaar = false;
                if (SEARCH_SLOT < menu.getContainer().getContainerSize()) {
                    ItemStack searchStack = menu.getContainer().getItem(SEARCH_SLOT);
                    inMainBazaar = !searchStack.isEmpty()
                            && ItemUtils.getCleanName(searchStack).toLowerCase().contains("search");
                }

                if (!inMainBazaar) {
                    ItemUtils.clickSlot(client, menu, GO_BACK_SLOT);
                    state = State.CLICKING_BACK_2;
                    lastActionTime = now;
                    break;
                }

                currentMaterialIndex++;
                if (currentMaterialIndex < MATERIAL_SEARCH.length) {
                    currentSearchTerm = MATERIAL_SEARCH[currentMaterialIndex];
                    currentAmount = targetQuantity * MATERIAL_MULTIPLIER[currentMaterialIndex];
                    state = State.CLICKING_SEARCH;
                    ItemUtils.sendChat("§e[Bazaar] Buying " + currentAmount + "x "
                            + MATERIAL_NAMES[currentMaterialIndex] + "...");
                } else {
                    ItemUtils.sendChat("§a[Bazaar] All materials purchased successfully!");
                    state = State.IDLE;
                }
                lastActionTime = now;
            }
            default -> {
            }
        }
    }

    private void handleSignGui(AbstractSignEditScreen signScreen) {
        final String textToType;
        if (state == State.WAITING_SIGN) {
            textToType = currentSearchTerm;
            state = State.WAITING_RESULTS;
        } else if (state == State.WAITING_AMOUNT_SIGN) {
            textToType = String.valueOf(currentAmount);
            state = placingOrder ? State.CLICKING_TOP_ORDER : State.CLICKING_CONFIRM;
        } else {
            return;
        }

        SignEditScreenAccessor accessor = (SignEditScreenAccessor) signScreen;
        accessor.setLine(0);
        accessor.invokeSetMessage(textToType);
        signScreen.onClose();

        lastActionTime = System.currentTimeMillis() + 350L;
    }

    /**
     * Supports Skyblocker's OverlayScreen (and any other mod search overlay that replaces the Bazaar sign with an EditBox).
     */
    private boolean handleCustomSearchOverlay(Screen screen) {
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
            state = State.WAITING_RESULTS;
        } else if (state == State.WAITING_AMOUNT_SIGN) {
            textToType = String.valueOf(currentAmount);
            state = placingOrder ? State.CLICKING_TOP_ORDER : State.CLICKING_CONFIRM;
        } else {
            return false;
        }

        searchBox.setValue(textToType);
        screen.onClose();

        lastActionTime = System.currentTimeMillis() + 350L;
        return true;
    }

    private String getCurrentMaterialName() {
        if (placingOrder) {
            return "Enchanted Diamond Block";
        }
        return MATERIAL_NAMES[currentMaterialIndex];
    }

    private static int findItemInResults(ChestMenu menu, String itemName) {
        int containerSize = Math.min(54, menu.getContainer().getContainerSize());
        for (int i = 0; i < containerSize; i++) {
            ItemStack stack = menu.getContainer().getItem(i);
            if (!stack.isEmpty() && ItemUtils.getCleanName(stack).contains(itemName)) {
                return i;
            }
        }
        return -1;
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
