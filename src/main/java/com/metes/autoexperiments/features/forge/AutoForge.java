package com.metes.autoexperiments.features.forge;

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
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Automatically forges Mithril Plates across unlocked Hypixel SkyBlock Forge slots.
 */
public class AutoForge {
    public static final AutoForge INSTANCE = new AutoForge();

    private static final int[] FURNACE_SLOTS = { 10, 11, 12, 13, 14, 15, 16 };
    private static final int BOOK_SLOT = 50;
    private static final int FORGING_SLOT = 13;
    private static final int MITHRIL_PLATE_SLOT = 16;
    private static final int CONFIRM_SLOT = 31;
    private static final long ACTION_DELAY = 170L;
    private static final long STAGE_TIMEOUT_MS = 10_000L;

    private enum ForgeState {
        IDLE,
        CLICKING_BOOK,
        WAITING_SELECT_PROCESS,
        CLICKING_FORGING,
        WAITING_FORGING_MENU,
        CLICKING_MITHRIL_PLATE,
        WAITING_CONFIRM,
        CLICKING_CONFIRM,
        WAITING_FORGE_RETURN
    }

    private boolean forging = false;
    private final List<Integer> availableSlots = new ArrayList<>();
    private int currentSlotIndex = 0;
    private ForgeState state = ForgeState.IDLE;
    private long lastActionTime = 0L;
    private long stageEnteredAtMs = 0L;
    private int lastClickedContainerId = -1;
    private ForgeState lastClickedState = ForgeState.IDLE;
    private Button startButton;

    public void onInitScreen(ContainerScreen screen) {
        if (!Config.INSTANCE.getAutoForgeEnabled()) {
            startButton = null;
            return;
        }
        String name = ItemUtils.getCleanScreenTitle(screen);
        if (!name.equals("The Forge")) {
            startButton = null;
            return;
        }

        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        int guiLeft = accessor.getLeftPos();
        int guiTop = accessor.getTopPos();

        startButton = Button.builder(
                Component.literal(forging ? "§cStop" : "§aStart Forge"),
                btn -> {
                    if (!forging) {
                        startForging();
                    } else {
                        stopForging();
                    }
                }
        ).bounds(guiLeft - 105, guiTop + 40, 90, 20).build();
        ((ScreenAccessor) screen).invokeAddRenderableWidget(startButton);
    }

    public void onRenderBackground(ContainerScreen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (!Config.INSTANCE.getAutoForgeEnabled()) {
            return;
        }
        String name = ItemUtils.getCleanScreenTitle(screen);
        if (!name.equals("The Forge")) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        int guiLeft = accessor.getLeftPos();
        int guiTop = accessor.getTopPos();

        int boxX = guiLeft - 110;
        int boxY = guiTop;
        int boxWidth = 100;

        ItemUtils.drawBox(graphics, boxX - 3, boxY - 3, boxWidth + 6, 65);

        int available = countAvailableSlots(screen.getMenu());
        graphics.text(mc.font, "§6§lAuto Forge", boxX, boxY, 0xFFFFAA00, true);
        graphics.text(mc.font, "§fSlots: §a" + available + "/7", boxX, boxY + 15, 0xFFFFFFFF, true);

        if (forging) {
            graphics.text(mc.font,
                    "§eForging... " + (currentSlotIndex + 1) + "/" + availableSlots.size(),
                    boxX, boxY + 28, 0xFFFFFF55, true);
        } else {
            graphics.text(mc.font, "§7Click to start", boxX, boxY + 28, 0xFFAAAAAA, true);
        }
    }

    public void onTick(Minecraft client) {
        if (!forging) {
            return;
        }
        if (!Config.INSTANCE.getAutoForgeEnabled() || client.player == null) {
            stopForging();
            return;
        }
        if (!(client.gui.screen() instanceof ContainerScreen screen)) {
            stopForging();
            return;
        }

        long now = System.currentTimeMillis();
        if (stageEnteredAtMs > 0L && now - stageEnteredAtMs > STAGE_TIMEOUT_MS) {
            ItemUtils.sendChat("§c[AutoForge] Timed out waiting on Forge menu (" + state + "). Stopping.");
            stopForging();
            return;
        }
        if (now - lastActionTime < ACTION_DELAY) {
            return;
        }

        ChestMenu menu = screen.getMenu();
        String guiName = ItemUtils.getCleanScreenTitle(screen);
        processState(client, menu, guiName, now);
    }

    private void transitionState(ForgeState next, long now) {
        this.state = next;
        this.stageEnteredAtMs = now;
        this.lastActionTime = now;
    }

    private boolean clickOncePerContainer(Minecraft client, ChestMenu menu, int slot, long now) {
        if (lastClickedContainerId == menu.containerId && lastClickedState == state) {
            return false;
        }
        lastClickedContainerId = menu.containerId;
        lastClickedState = state;
        ItemUtils.clickSlot(client, menu, slot);
        lastActionTime = now;
        return true;
    }

    private static int findMithrilPlateSlot(ChestMenu menu) {
        Container container = menu.getContainer();
        if (MITHRIL_PLATE_SLOT < container.getContainerSize()) {
            ItemStack candidate = container.getItem(MITHRIL_PLATE_SLOT);
            if (!candidate.isEmpty() && ItemUtils.getCleanName(candidate).contains("Mithril Plate")) {
                return MITHRIL_PLATE_SLOT;
            }
        }
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty() && ItemUtils.getCleanName(stack).contains("Mithril Plate")) {
                return i;
            }
        }
        return -1;
    }

    private void processState(Minecraft client, ChestMenu menu, String guiName, long now) {
        switch (state) {
            case CLICKING_BOOK -> {
                if (guiName.equals("The Forge")
                        && BOOK_SLOT < menu.getContainer().getContainerSize()
                        && !menu.getContainer().getItem(BOOK_SLOT).isEmpty()
                        && clickOncePerContainer(client, menu, BOOK_SLOT, now)) {
                    transitionState(ForgeState.WAITING_SELECT_PROCESS, now);
                }
            }
            case WAITING_SELECT_PROCESS -> {
                if (guiName.contains("Select Process")) {
                    transitionState(ForgeState.CLICKING_FORGING, now);
                }
            }
            case CLICKING_FORGING -> {
                if (guiName.contains("Select Process")
                        && FORGING_SLOT < menu.getContainer().getContainerSize()
                        && !menu.getContainer().getItem(FORGING_SLOT).isEmpty()
                        && clickOncePerContainer(client, menu, FORGING_SLOT, now)) {
                    transitionState(ForgeState.WAITING_FORGING_MENU, now);
                }
            }
            case WAITING_FORGING_MENU -> {
                if (!guiName.contains("Select Process") && !guiName.equals("The Forge")) {
                    transitionState(ForgeState.CLICKING_MITHRIL_PLATE, now);
                }
            }
            case CLICKING_MITHRIL_PLATE -> {
                int plateSlot = findMithrilPlateSlot(menu);
                if (plateSlot >= 0 && clickOncePerContainer(client, menu, plateSlot, now)) {
                    transitionState(ForgeState.WAITING_CONFIRM, now);
                }
            }
            case WAITING_CONFIRM -> {
                if (guiName.contains("Confirm")) {
                    if (hasRequiredMaterials(menu, CONFIRM_SLOT)) {
                        transitionState(ForgeState.CLICKING_CONFIRM, now);
                    } else {
                        ItemUtils.sendChat("§c[AutoForge] Not enough materials! Stopping.");
                        stopForging();
                        if (client.player != null) {
                            client.player.closeContainer();
                        }
                        return;
                    }
                }
            }
            case CLICKING_CONFIRM -> {
                if (guiName.contains("Confirm") && hasRequiredMaterials(menu, CONFIRM_SLOT)
                        && clickOncePerContainer(client, menu, CONFIRM_SLOT, now)) {
                    transitionState(ForgeState.WAITING_FORGE_RETURN, now);
                }
            }
            case WAITING_FORGE_RETURN -> {
                if (guiName.equals("The Forge")) {
                    currentSlotIndex++;
                    if (currentSlotIndex >= availableSlots.size()) {
                        ItemUtils.sendChat("§a[AutoForge] Completed! Forged " + availableSlots.size() + " Mithril Plates.");
                        stopForging();
                    } else {
                        transitionState(ForgeState.CLICKING_BOOK, now);
                    }
                }
            }
            default -> {
            }
        }
    }

    private void startForging() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.gui.screen() instanceof ContainerScreen screen)) {
            return;
        }
        ChestMenu menu = screen.getMenu();

        availableSlots.clear();
        for (int slot : FURNACE_SLOTS) {
            if (isSlotAvailable(menu, slot)) {
                availableSlots.add(slot);
            }
        }

        if (availableSlots.isEmpty()) {
            ItemUtils.sendChat("§c[AutoForge] No available forge slots!");
            return;
        }

        ItemUtils.sendChat("§e[AutoForge] Starting... Found " + availableSlots.size() + " available slots.");
        forging = true;
        currentSlotIndex = 0;
        lastClickedContainerId = -1;
        lastClickedState = ForgeState.IDLE;
        transitionState(ForgeState.CLICKING_BOOK, System.currentTimeMillis());

        if (startButton != null) {
            startButton.setMessage(Component.literal("§cStop"));
        }
    }

    private void stopForging() {
        forging = false;
        state = ForgeState.IDLE;
        currentSlotIndex = 0;
        stageEnteredAtMs = 0L;
        lastClickedContainerId = -1;
        lastClickedState = ForgeState.IDLE;

        if (startButton != null) {
            startButton.setMessage(Component.literal("§aStart Forge"));
        }
    }

    private static int countAvailableSlots(ChestMenu menu) {
        int count = 0;
        for (int slot : FURNACE_SLOTS) {
            if (isSlotAvailable(menu, slot)) {
                count++;
            }
        }
        return count;
    }

    private static boolean isSlotAvailable(ChestMenu menu, int slotIndex) {
        Container container = menu.getContainer();
        if (slotIndex < 0 || slotIndex >= container.getContainerSize()) {
            return false;
        }
        ItemStack stack = container.getItem(slotIndex);
        if (stack.isEmpty()) {
            return false;
        }
        for (String line : ItemUtils.getCleanLore(stack)) {
            if (line.contains("Click to select a process")) {
                return true;
            }
            if (line.contains("Requires")) {
                return false;
            }
        }
        return false;
    }

    private static boolean hasRequiredMaterials(ChestMenu menu, int slotIndex) {
        Container container = menu.getContainer();
        if (slotIndex < 0 || slotIndex >= container.getContainerSize()) {
            return false;
        }
        ItemStack stack = container.getItem(slotIndex);
        if (stack.isEmpty()) {
            return false;
        }
        for (String line : ItemUtils.getCleanLore(stack)) {
            if (line.contains("Click to confirm")) {
                return true;
            }
            if (line.contains("don't have the required items")) {
                return false;
            }
        }
        return false;
    }
}
