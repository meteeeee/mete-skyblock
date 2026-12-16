package com.metes.autoexperiments.features.shop;

import com.metes.autoexperiments.config.Config;
import com.metes.autoexperiments.mixin.AbstractContainerScreenAccessor;
import com.metes.autoexperiments.mixin.ScreenAccessor;
import com.metes.autoexperiments.util.ItemUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Automatically sells Enchanted Diamond Blocks in NPC shop GUIs.
 */
public class AutoSell {
    public static final AutoSell INSTANCE = new AutoSell();

    private static final int SELL_HOPPER_SLOT = 49;
    private static final long ACTION_DELAY = 100L;

    private static final String[] SHOP_NAMES = {
            "Adventurer",
            "Lumber Merchant",
            "Farm Merchant",
            "Mine Merchant",
            "Fish Merchant"
    };

    private boolean selling = false;
    private long lastActionTime = 0L;
    private int soldCount = 0;

    private ContainerScreen attachedScreen = null;
    private Button sellButton;

    public void onInitScreen(ContainerScreen screen) {
        attachedScreen = null;
        sellButton = null;
        if (!Config.INSTANCE.getAutoSellEnabled()) {
            return;
        }
        tryAttachButton(screen);
    }

    private void tryAttachButton(ContainerScreen screen) {
        if (attachedScreen == screen) {
            return;
        }
        String guiName = ItemUtils.getCleanScreenTitle(screen);
        ChestMenu menu = screen.getMenu();
        if (!isShopByName(guiName) && !hasSellHopper(menu)) {
            return;
        }

        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        int guiLeft = accessor.getLeftPos();
        int guiTop = accessor.getTopPos();
        int buttonX = Math.max(5, guiLeft - 120);

        sellButton = Button.builder(
                Component.literal(selling ? "§cStop" : "§aSell Diamond Blocks"),
                btn -> {
                    if (!selling) {
                        startSelling();
                    } else {
                        stopSelling("Stopped by user.");
                    }
                }
        ).bounds(buttonX, guiTop + 48, 110, 20).build();
        ((ScreenAccessor) screen).invokeAddRenderableWidget(sellButton);
        attachedScreen = screen;
    }

    public void onRenderBackground(ContainerScreen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (!Config.INSTANCE.getAutoSellEnabled()) {
            return;
        }

        String guiName = ItemUtils.getCleanScreenTitle(screen);
        ChestMenu menu = screen.getMenu();
        if (!isShopByName(guiName) && !hasSellHopper(menu)) {
            return;
        }

        // Lazy attach in case slot 49 arrived after init()
        if (attachedScreen != screen) {
            tryAttachButton(screen);
        }

        Minecraft mc = Minecraft.getInstance();
        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        int guiLeft = accessor.getLeftPos();
        int guiTop = accessor.getTopPos();

        int boxX = Math.max(5, guiLeft - 120);
        int boxY = guiTop;
        int boxWidth = 110;

        ItemUtils.drawBox(graphics, boxX - 3, boxY - 3, boxWidth + 6, 73);

        int diamondCount = countEnchantedDiamondBlocks(menu);
        graphics.text(mc.font, "§b§lAuto Sell", boxX, boxY, 0xFF55FFFF, true);
        graphics.text(mc.font, "§fEnch. Diamond Blocks:", boxX, boxY + 13, 0xFFFFFFFF, true);
        graphics.text(mc.font, "§a" + diamondCount + " §7in inventory", boxX, boxY + 24, 0xFFAAAAAA, true);

        if (selling) {
            graphics.text(mc.font, "§eSelling... " + soldCount + " sold", boxX, boxY + 37, 0xFFFFFF55, true);
        } else {
            graphics.text(mc.font, "§7Click to sell all", boxX, boxY + 37, 0xFFAAAAAA, true);
        }
    }

    public void onTick(Minecraft client) {
        if (!selling) {
            return;
        }
        if (!Config.INSTANCE.getAutoSellEnabled() || client.player == null) {
            stopSelling("Disabled.");
            return;
        }
        if (!(client.gui.screen() instanceof ContainerScreen screen)) {
            stopSelling("GUI closed.");
            return;
        }

        long now = System.currentTimeMillis();
        if (now - lastActionTime < ACTION_DELAY) {
            return;
        }

        ChestMenu menu = screen.getMenu();
        int slotToClick = findNextDiamondBlockSlot(menu);
        if (slotToClick == -1) {
            stopSelling("Done! Sold " + soldCount + " Enchanted Diamond Blocks.");
            return;
        }

        ItemUtils.clickSlot(client, menu, slotToClick);
        soldCount++;
        lastActionTime = now;
    }

    public void onChatReceived(String cleanMessage) {
        if (!selling || cleanMessage == null) {
            return;
        }
        if (cleanMessage.contains("reached the daily limit") || cleanMessage.contains("daily limit of coins")) {
            Minecraft.getInstance().execute(() -> {
                if (selling) {
                    stopSelling("Daily limit reached! Sold " + soldCount + " blocks.");
                }
            });
        }
    }

    private void startSelling() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof ContainerScreen screen)) {
            return;
        }
        ChestMenu menu = screen.getMenu();
        int count = countEnchantedDiamondBlocks(menu);
        if (count == 0) {
            ItemUtils.sendChat("§c[AutoSell] No Enchanted Diamond Blocks in inventory!");
            return;
        }

        ItemUtils.sendChat("§e[AutoSell] Starting... Found " + count + " Enchanted Diamond Blocks.");
        selling = true;
        soldCount = 0;
        lastActionTime = System.currentTimeMillis();

        if (sellButton != null) {
            sellButton.setMessage(Component.literal("§cStop"));
        }
    }

    private void stopSelling(String reason) {
        selling = false;
        ItemUtils.sendChat("§a[AutoSell] " + reason);

        if (sellButton != null) {
            sellButton.setMessage(Component.literal("§aSell Diamond Blocks"));
        }
    }

    private static boolean hasSellHopper(ChestMenu menu) {
        try {
            Container lower = menu.getContainer();
            if (SELL_HOPPER_SLOT >= lower.getContainerSize()) {
                return false;
            }
            ItemStack stack = lower.getItem(SELL_HOPPER_SLOT);
            if (stack.isEmpty()) {
                return false;
            }
            if (ItemUtils.getCleanName(stack).contains("Sell Item")) {
                return true;
            }
            for (String line : ItemUtils.getCleanLore(stack)) {
                if (line.contains("sell them to this Shop")) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static boolean isShopByName(String guiName) {
        for (String name : SHOP_NAMES) {
            if (guiName.contains(name)) {
                return true;
            }
        }
        return false;
    }

    private static int countEnchantedDiamondBlocks(ChestMenu menu) {
        int count = 0;
        int chestSize = menu.getContainer().getContainerSize();
        for (int i = chestSize; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            if (slot.hasItem()) {
                ItemStack stack = slot.getItem();
                if (isEnchantedDiamondBlock(stack)) {
                    count += stack.getCount();
                }
            }
        }
        return count;
    }

    private static int findNextDiamondBlockSlot(ChestMenu menu) {
        int chestSize = menu.getContainer().getContainerSize();
        for (int i = chestSize; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            if (slot.hasItem() && isEnchantedDiamondBlock(slot.getItem())) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isEnchantedDiamondBlock(ItemStack stack) {
        return stack != null && !stack.isEmpty() && ItemUtils.getCleanName(stack).contains("Enchanted Diamond Block");
    }
}
