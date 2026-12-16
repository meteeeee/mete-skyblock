package com.metes.autoexperiments.features.autoexperiments;

import com.metes.autoexperiments.config.Config;
import com.metes.autoexperiments.util.ItemUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Automates Hypixel SkyBlock Chronomatron experiment by recording terracotta flashes and replaying them.
 */
public class AutoChromanotron {
    public static final AutoChromanotron INSTANCE = new AutoChromanotron();

    private static final int[] GRID_SLOTS = { 11, 12, 13, 14, 15, 29, 30, 31, 32, 33 };

    private static final Deque<Integer> queue = new ArrayDeque<>();
    private static final Deque<Integer> clickQueue = new ArrayDeque<>();

    private static boolean clicking = false;
    private static int activeContainerId = -1;
    private static int lastOpenedContainerId = -1;
    private static ContainerScreen lastOpenedScreen = null;
    private static long nextClickTimeMs = 0L;
    private static long clickFinishTimeMs = 0L;

    private static int lastClickedSlot = -1;
    private static boolean waitingForClickClear = false;
    private static int delayTicks = 0;
    private static int completedRound = 0;
    private static int clickingRound = 0;

    private static int lastDetectedSlot = -1;
    private static boolean waitingForDetectClear = false;

    public void onScreenOpen(ContainerScreen screen) {
        int containerId = screen.getMenu().containerId;
        if (screen == lastOpenedScreen && containerId == lastOpenedContainerId) {
            return;
        }
        lastOpenedScreen = screen;
        lastOpenedContainerId = containerId;
        resetState();
    }

    private void resetState() {
        queue.clear();
        clickQueue.clear();
        clicking = false;
        activeContainerId = -1;
        lastClickedSlot = -1;
        waitingForClickClear = false;
        delayTicks = 0;
        completedRound = 0;
        clickingRound = 0;
        lastDetectedSlot = -1;
        waitingForDetectClear = false;
    }

    public void onTick(Minecraft client) {
        if (!Config.INSTANCE.getAutoExperiments()) {
            return;
        }
        if (AutoSequencer.INSTANCE.getCurrentSolver() != AutoSequencer.SolverType.CHRONOMATRON) {
            return;
        }
        if (!(client.gui.screen() instanceof ContainerScreen screen) || client.player == null) {
            return;
        }

        ChestMenu menu = screen.getMenu();
        Container lower = menu.getContainer();
        if (lower.getContainerSize() < 50) {
            return;
        }

        ItemStack roundStack = lower.getItem(4);
        int round = !roundStack.isEmpty() ? roundStack.getCount() : 1;

        if (Config.INSTANCE.getAutoCloseExperiments() && round >= 10) {
            client.player.closeContainer();
            return;
        }

        // STATE 1: Wait for last clicked slot to return to stained glass & round to advance
        if (waitingForClickClear) {
            boolean cleared = lastClickedSlot < 0 || ItemUtils.isStainedGlass(lower.getItem(lastClickedSlot));
            boolean roundAdvanced = round != completedRound || (System.currentTimeMillis() - clickFinishTimeMs > 1500L);
            if (cleared && roundAdvanced) {
                waitingForClickClear = false;
                lastClickedSlot = -1;
            }
            return;
        }

        // STATE 2: Clicking queue currently draining in onFrame
        if (clicking) {
            return;
        }

        // STATE 3: Queue is full for this round -> wait 2 ticks then replay
        if (queue.size() >= round && round > 0) {
            delayTicks++;
            if (delayTicks >= 2) {
                delayTicks = 0;
                clickQueue.clear();
                while (!queue.isEmpty()) {
                    clickQueue.addLast(queue.pollFirst());
                }
                activeContainerId = menu.containerId;
                clickingRound = round;
                nextClickTimeMs = System.currentTimeMillis();
                clicking = true;
            }
            return;
        }

        // STATE 4: Wait for previously detected terracotta slot to return to stained glass
        if (waitingForDetectClear && lastDetectedSlot >= 0) {
            if (ItemUtils.isStainedGlass(lower.getItem(lastDetectedSlot))) {
                waitingForDetectClear = false;
                lastDetectedSlot = -1;
            } else {
                return;
            }
        }

        // STATE 5: Scan grid for terracotta highlight
        scanForTerracotta(lower);
    }

    private void scanForTerracotta(Container lower) {
        for (int slot : GRID_SLOTS) {
            ItemStack stack = lower.getItem(slot);
            if (ItemUtils.isTerracotta(stack)) {
                queue.addLast(slot);
                lastDetectedSlot = slot;
                waitingForDetectClear = true;
                return;
            }
        }
    }

    public void onFrame(Minecraft client) {
        if (!clicking || AutoSequencer.INSTANCE.getCurrentSolver() != AutoSequencer.SolverType.CHRONOMATRON) {
            return;
        }

        if (!(client.gui.screen() instanceof ContainerScreen screen)
                || screen.getMenu().containerId != activeContainerId) {
            clicking = false;
            clickQueue.clear();
            return;
        }

        long now = System.currentTimeMillis();
        if (now < nextClickTimeMs) {
            return;
        }

        if (!clickQueue.isEmpty()) {
            int slotToClick = clickQueue.pollFirst();
            lastClickedSlot = slotToClick;
            ItemUtils.clickSlot(client, screen.getMenu(), slotToClick);
            nextClickTimeMs = now + Math.max(0L, Config.INSTANCE.getAutoExperimentsDelay());
            return;
        }

        completedRound = clickingRound;
        clickFinishTimeMs = now;
        waitingForClickClear = true;
        clicking = false;
    }
}
