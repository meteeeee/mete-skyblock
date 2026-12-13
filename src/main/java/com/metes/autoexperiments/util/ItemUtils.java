package com.metes.autoexperiments.util;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Shared helpers for 26.3 item inspection, lore parsing, container clicking, and overlay drawing.
 */
public final class ItemUtils {
    private static final Set<Block> TERRACOTTA_BLOCKS = new HashSet<>();
    private static final Set<Block> STAINED_GLASS_BLOCKS = new HashSet<>();

    static {
        TERRACOTTA_BLOCKS.add(Blocks.TERRACOTTA);
        TERRACOTTA_BLOCKS.addAll(Blocks.DYED_TERRACOTTA.asList());

        STAINED_GLASS_BLOCKS.add(Blocks.GLASS);
        STAINED_GLASS_BLOCKS.addAll(Blocks.STAINED_GLASS.asList());
    }

    private ItemUtils() {
    }

    public static String strip(String s) {
        if (s == null) {
            return "";
        }
        String stripped = ChatFormatting.stripFormatting(s);
        return stripped != null ? stripped : "";
    }

    public static String getDisplayName(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        return stack.getHoverName().getString();
    }

    public static String getCleanName(ItemStack stack) {
        return strip(getDisplayName(stack));
    }

    public static String getCleanScreenTitle(Screen screen) {
        if (screen == null) {
            return "";
        }
        return strip(screen.getTitle().getString());
    }

    public static List<String> getCleanLore(ItemStack stack) {
        List<String> lines = new ArrayList<>();
        if (stack == null || stack.isEmpty()) {
            return lines;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) {
            return lines;
        }
        for (Component line : lore.lines()) {
            lines.add(strip(line.getString()));
        }
        return lines;
    }

    public static boolean isTerracotta(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        return TERRACOTTA_BLOCKS.contains(Block.byItem(stack.getItem()));
    }

    public static boolean isStainedGlass(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        return STAINED_GLASS_BLOCKS.contains(Block.byItem(stack.getItem()));
    }

    public static boolean isUltrasequencerDye(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        Item item = stack.getItem();
        return item instanceof DyeItem
                || item == Items.BONE_MEAL
                || item == Items.INK_SAC
                || item == Items.GLOW_INK_SAC
                || item == Items.LAPIS_LAZULI
                || item == Items.COCOA_BEANS;
    }

    public static boolean clickSlot(Minecraft client, AbstractContainerMenu menu, int slotIndex) {
        if (client == null || client.player == null || client.gameMode == null || menu == null) {
            return false;
        }
        if (client.player.containerMenu != menu) {
            return false;
        }
        if (slotIndex < 0 || slotIndex >= menu.slots.size()) {
            return false;
        }
        client.gameMode.handleContainerInput(menu.containerId, slotIndex, 0, ContainerInput.PICKUP, client.player);
        return true;
    }

    public static void sendChat(String msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendSystemMessage(Component.literal(msg));
        }
    }

    public static void drawBox(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
        graphics.fill(x - 2, y - 2, x + width + 2, y + height + 2, 0xFF222222);
        graphics.fill(x, y, x + width, y + height, 0xDD000000);
    }
}
