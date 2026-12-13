package com.metes.autoexperiments.features.autoexperiments;

import com.metes.autoexperiments.config.Config;
import com.metes.autoexperiments.util.ItemUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Tracks active experiment solver type and implements Ultrasequencer automation.
 */
public class AutoSequencer {
    public static final AutoSequencer INSTANCE = new AutoSequencer();

    public enum SolverType {
        NONE,
        CHRONOMATRON,
        ULTRASEQUENCER
    }

    public static class UltrasequencerItem {
        private ItemStack stack;
        private int containerIndex;

        public UltrasequencerItem(ItemStack stack, int containerIndex) {
            this.stack = stack;
            this.containerIndex = containerIndex;
        }

        public ItemStack getStack() {
            return stack;
        }

        public void setStack(ItemStack stack) {
            this.stack = stack;
        }

        public int getContainerIndex() {
            return containerIndex;
        }

        public void setContainerIndex(int containerIndex) {
            this.containerIndex = containerIndex;
        }
    }

    private static SolverType currentSolver = SolverType.NONE;
    private static int tickCounter = 0;
    private static boolean clicking = false;
    private static boolean clickedThisRound = false;
    private static int activeContainerId = -1;
    private static int lastOpenedContainerId = -1;
    private static ContainerScreen lastOpenedScreen = null;
    private static long nextClickTimeMs = 0L;

    private static final Map<Integer, UltrasequencerItem> ultraSequencerOrder = new HashMap<>();
    private static final Deque<Integer> pendingClicks = new ArrayDeque<>();

    public SolverType getCurrentSolver() {
        return currentSolver;
    }

    public void setCurrentSolver(SolverType solver) {
        currentSolver = solver;
    }

    public void onScreenOpen(ContainerScreen screen) {
        if (!Config.INSTANCE.getAutoExperiments()) {
            resetState();
            return;
        }

        int containerId = screen.getMenu().containerId;
        if (screen == lastOpenedScreen && containerId == lastOpenedContainerId) {
            return;
        }
        lastOpenedScreen = screen;
        lastOpenedContainerId = containerId;

        resetState();

        String name = ItemUtils.getCleanScreenTitle(screen);
        if (name.isEmpty() || name.contains("Stakes")) {
            return;
        }

        if (name.startsWith("Chronomatron")) {
            currentSolver = SolverType.CHRONOMATRON;
        } else if (name.startsWith("Ultrasequencer")) {
            currentSolver = SolverType.ULTRASEQUENCER;
        }
    }

    private void resetState() {
        currentSolver = SolverType.NONE;
        clicking = false;
        clickedThisRound = false;
        activeContainerId = -1;
        tickCounter = 0;
        ultraSequencerOrder.clear();
        pendingClicks.clear();
    }

    public void onTick(Minecraft client) {
        if (!Config.INSTANCE.getAutoExperiments()) {
            resetState();
            return;
        }

        if (!(client.gui.screen() instanceof ContainerScreen screen)) {
            resetState();
            lastOpenedScreen = null;
            lastOpenedContainerId = -1;
            return;
        }

        if (currentSolver == SolverType.NONE || currentSolver == SolverType.CHRONOMATRON) {
            return;
        }

        tickCounter++;
        if (tickCounter < 2) {
            return;
        }
        tickCounter = 0;

        processUltrasequencer(client, screen);
    }

    private void processUltrasequencer(Minecraft client, ContainerScreen screen) {
        if (currentSolver != SolverType.ULTRASEQUENCER || client.player == null) {
            return;
        }

        ChestMenu menu = screen.getMenu();
        Container lower = menu.getContainer();
        int size = lower.getContainerSize();
        if (size < 9) {
            return;
        }

        int timerSlotIndex = size - 5;
        ItemStack timerStack = lower.getItem(timerSlotIndex);
        if (timerStack.isEmpty()) {
            return;
        }

        if (timerStack.getItem() != Items.CLOCK) {
            // Memorize phase (glass/glowstone indicator): allow clicking once clock appears again
            clickedThisRound = false;
        } else {
            if (!clicking && !clickedThisRound && !ultraSequencerOrder.isEmpty()) {
                startClickSequence(menu);
            }
            return;
        }

        // Scan container slots for numbered dyes (stack sizes 1..9)
        for (int index = 0; index < size; index++) {
            ItemStack stack = lower.getItem(index);
            if (!ItemUtils.isUltrasequencerDye(stack)) {
                continue;
            }

            if (stack.getCount() >= 7 && Config.INSTANCE.getAutoCloseExperiments()) {
                client.player.closeContainer();
                return;
            }

            int order = stack.getCount() - 1;
            if (order < 0) {
                continue;
            }

            UltrasequencerItem item = ultraSequencerOrder.get(order);
            if (item == null) {
                ultraSequencerOrder.put(order, new UltrasequencerItem(stack, index));
            } else {
                item.setStack(stack);
                item.setContainerIndex(index);
            }
        }

        if (ultraSequencerOrder.size() > 9 && Config.INSTANCE.getAutoCloseExperiments()) {
            client.player.closeContainer();
        }
    }

    private void startClickSequence(ChestMenu menu) {
        pendingClicks.clear();
        for (int turn = 0; turn < ultraSequencerOrder.size(); turn++) {
            UltrasequencerItem item = ultraSequencerOrder.get(turn);
            if (item != null) {
                pendingClicks.addLast(item.getContainerIndex());
            }
        }
        if (pendingClicks.isEmpty()) {
            return;
        }
        activeContainerId = menu.containerId;
        nextClickTimeMs = System.currentTimeMillis();
        clickedThisRound = true;
        clicking = true;
    }

    public void onFrame(Minecraft client) {
        if (!clicking || currentSolver != SolverType.ULTRASEQUENCER) {
            return;
        }

        if (!(client.gui.screen() instanceof ContainerScreen screen)
                || screen.getMenu().containerId != activeContainerId) {
            clicking = false;
            pendingClicks.clear();
            return;
        }

        long now = System.currentTimeMillis();
        if (now < nextClickTimeMs) {
            return;
        }

        if (!pendingClicks.isEmpty()) {
            int slotToClick = pendingClicks.pollFirst();
            ItemUtils.clickSlot(client, screen.getMenu(), slotToClick);
            nextClickTimeMs = now + Math.max(0L, Config.INSTANCE.getAutoExperimentsDelay());
            return;
        }

        clicking = false;
    }
}
