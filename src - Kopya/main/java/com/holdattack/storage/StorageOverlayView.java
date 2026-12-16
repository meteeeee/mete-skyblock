package com.holdattack.storage;

import com.holdattack.HoldAttackClient;
import com.holdattack.HoldAttackConfig;
import com.holdattack.StatusHud;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Shared scrollable Storage Overview UI used both as a replacement overlay on live
 * Hypixel Storage/EC/Backpack containers and in standalone preview / bridge mode.
 */
public final class StorageOverlayView {
    private static final int SLOT_SIZE = 18;
    private static final int PAGE_SLOTS_W = 9 * SLOT_SIZE; // 162
    private static final int PAGE_CARD_W = PAGE_SLOTS_W + 6; // 168
    private static final int CARD_HEADER_H = 14;
    private static final int CARD_GAP = 8;
    private static final int HEADER_H = 26;
    private static final int SCROLLBAR_W = 8;
    private static final int PLAYER_W = 176;
    private static final int PLAYER_H = 88;

    private static float scrollY = 0.0f;
    private static String searchQuery = "";
    private static int tabFilter = 0; // 0 = All, 1 = Ender Chest, 2 = Backpack

    private record CardHit(StoragePageSlot slot, int x, int y, int w, int h, boolean isActive) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record SlotHit(int x, int y, int liveMenuSlot, ItemStack stack) {
        boolean contains(double mx, double my) {
            return mx >= x - 1 && mx < x + 17 && my >= y - 1 && my < y + 17;
        }
    }

    private record PillButton(int x, int y, int w, int h, String label, int bg, int border, int textColor) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private EditBox searchBox;
    private boolean draggingScrollbar = false;

    private int lastContentHeight = 0;
    private int lastViewportH = 100;
    private int overviewX, overviewY, overviewW, overviewH;
    private int viewportX, viewportY, viewportW, viewportH;
    private int scrollbarX, scrollbarY, scrollbarH;
    private int playerX, playerY;
    private int cols = 3;

    private final List<CardHit> renderedCards = new ArrayList<>();
    private final List<SlotHit> renderedSlots = new ArrayList<>();
    private PillButton pillAll, pillEc, pillBp, pillCols, pillAction, pillClose, pillEmptyScan;

    private long lastClickTimeMs = 0L;
    private int lastClickedLiveSlot = -1;

    public EditBox ensureSearchBox(Font font) {
        if (searchBox == null) {
            searchBox = new EditBox(font, 0, 0, 120, 16, Component.literal("Search Storage"));
            searchBox.setMaxLength(64);
            searchBox.setHint(Component.literal("§7Search items..."));
            searchBox.setValue(searchQuery);
            searchBox.setResponder(val -> {
                searchQuery = val == null ? "" : val;
                clampScroll();
            });
        }
        return searchBox;
    }

    public void setSearchActive(Screen screen, boolean active) {
        if (searchBox != null) {
            searchBox.active = active;
            searchBox.visible = active;
            if (!active) {
                searchBox.setFocused(false);
                if (screen != null && screen.getFocused() == searchBox) {
                    screen.setFocused(null);
                }
            }
        }
    }

    public static void resetScrollIfConfigured() {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg != null && !cfg.storageRetainScroll) {
            scrollY = 0.0f;
        }
    }

    private static int toContainerButton(int mouseButton) {
        if (mouseButton == InputConstants.MOUSE_BUTTON_LEFT) {
            return 0;
        }
        if (mouseButton == InputConstants.MOUSE_BUTTON_RIGHT) {
            return 1;
        }
        if (mouseButton == InputConstants.MOUSE_BUTTON_MIDDLE) {
            return 2;
        }
        return mouseButton;
    }

    public void render(Screen screen, Minecraft client, GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                       float partialTick, StoragePageSlot activePage, boolean isStorageOverview, ChestMenu liveMenu) {
        if (client == null || screen == null) {
            return;
        }
        Font font = client.font;
        ensureSearchBox(font);
        String titleText = activePage != null
                ? ("§bStorage §7• " + activePage.shortBadge())
                : "§bStorage";
        computeLayout(font, titleText, screen.width, screen.height, client.player != null && liveMenu == null, liveMenu != null);

        // Background dim + outer overview frame
        graphics.fill(0, 0, screen.width, screen.height, 0x7A000000);
        graphics.fill(overviewX, overviewY, overviewX + overviewW, overviewY + overviewH, 0xEA12151C);
        graphics.outline(overviewX, overviewY, overviewW, overviewH, 0xFF2D3348);

        // Header bar
        graphics.fill(overviewX + 1, overviewY + 1, overviewX + overviewW - 1, overviewY + HEADER_H, 0xFF1A1E2A);
        graphics.fill(overviewX + 1, overviewY + HEADER_H, overviewX + overviewW - 1, overviewY + HEADER_H + 1, 0xFF5865F2);

        graphics.text(font, titleText, overviewX + 8, overviewY + 9, 0xFFFFFFFF, true);

        drawPill(graphics, font, pillAll, mouseX, mouseY);
        drawPill(graphics, font, pillEc, mouseX, mouseY);
        drawPill(graphics, font, pillBp, mouseX, mouseY);
        drawPill(graphics, font, pillCols, mouseX, mouseY);
        drawPill(graphics, font, pillAction, mouseX, mouseY);
        drawPill(graphics, font, pillClose, mouseX, mouseY);

        searchBox.extractRenderState(graphics, mouseX, mouseY, partialTick);

        // Scrollable pages grid
        renderedCards.clear();
        renderedSlots.clear();
        pillEmptyScan = null;

        List<StorageCache.CachedPage> pages = collectVisiblePages(activePage, liveMenu);
        StoragePageSlot scrollTarget = StorageManager.consumePendingScrollTarget();

        graphics.enableScissor(viewportX, viewportY, viewportX + viewportW, viewportY + viewportH);

        ItemStack hoveredStack = ItemStack.EMPTY;
        boolean cursorInViewport = mouseX >= viewportX && mouseX < viewportX + viewportW
                && mouseY >= viewportY && mouseY < viewportY + viewportH;

        if (pages.isEmpty()) {
            String emptyMsg = searchQuery.isBlank()
                    ? "§7No Ender Chests or Backpacks scanned yet."
                    : "§7No items match §f\"" + searchQuery.trim() + "\"§7.";
            int cy = viewportY + viewportH / 2 - 14;
            graphics.centeredText(font, emptyMsg, viewportX + viewportW / 2, cy, 0xFFB0B8CC);
            if (searchQuery.isBlank() && liveMenu == null && client.player != null && client.player.connection != null) {
                int bw = 112;
                int bx = viewportX + (viewportW - bw) / 2;
                int by = cy + 16;
                pillEmptyScan = new PillButton(bx, by, bw, 18, "§aScan /storage Now", 0xFF213A2A, 0xFF45A862, 0xFFFFFFFF);
                drawPill(graphics, font, pillEmptyScan, mouseX, mouseY);
            }
            lastContentHeight = 0;
        } else {
            int gridStartX = viewportX + Math.max(0, (viewportW - (cols * PAGE_CARD_W + (cols - 1) * CARD_GAP)) / 2);
            int curRelY = 4;
            int col = 0;
            int rowMaxH = 0;

            // First compute relative positions so auto-scroll target can adjust scrollY BEFORE drawing
            record PlacedPage(StorageCache.CachedPage page, int x, int relY, int cardH, boolean isActive) {}
            List<PlacedPage> placed = new ArrayList<>(pages.size());

            for (StorageCache.CachedPage page : pages) {
                boolean isActive = activePage != null && page.slot().equals(activePage);
                int rows = getEffectiveRows(page, isActive, liveMenu);
                int cardH = (rows > 0) ? (CARD_HEADER_H + rows * SLOT_SIZE + 5) : 34;

                int cx = gridStartX + col * (PAGE_CARD_W + CARD_GAP);
                placed.add(new PlacedPage(page, cx, curRelY, cardH, isActive));

                if (scrollTarget != null && page.slot().equals(scrollTarget)) {
                    scrollY = Math.max(0.0f, curRelY - 8.0f);
                }

                rowMaxH = Math.max(rowMaxH, cardH);
                col++;
                if (col >= cols) {
                    curRelY += rowMaxH + CARD_GAP;
                    col = 0;
                    rowMaxH = 0;
                }
            }
            if (col > 0) {
                curRelY += rowMaxH + CARD_GAP;
            }
            lastContentHeight = Math.max(0, curRelY);
            clampScroll();

            int scrollOffset = Math.round(scrollY);
            String queryNorm = searchQuery == null ? "" : searchQuery.trim().toLowerCase(Locale.ROOT);
            boolean hasQuery = !queryNorm.isEmpty();

            for (PlacedPage pp : placed) {
                int drawY = viewportY + pp.relY() - scrollOffset;
                if (drawY + pp.cardH() < viewportY || drawY > viewportY + viewportH) {
                    continue;
                }

                StorageCache.CachedPage page = pp.page();
                boolean isActive = pp.isActive();
                int rows = getEffectiveRows(page, isActive, liveMenu);

                CardHit cardHit = new CardHit(page.slot(), pp.x(), drawY, PAGE_CARD_W, pp.cardH(), isActive);
                renderedCards.add(cardHit);

                boolean cardHover = cursorInViewport && cardHit.contains(mouseX, mouseY);
                int cardBorder = isActive ? 0xFF55FF55 : (cardHover ? 0xFF5865F2 : 0xFF2B3144);
                int headerBg = isActive ? 0xFF1F3828 : (cardHover ? 0xFF242B3E : 0xFF1C212E);

                graphics.fill(pp.x(), drawY, pp.x() + PAGE_CARD_W, drawY + pp.cardH(), 0xE8161922);
                graphics.fill(pp.x() + 1, drawY + 1, pp.x() + PAGE_CARD_W - 1, drawY + CARD_HEADER_H, headerBg);
                graphics.outline(pp.x(), drawY, PAGE_CARD_W, pp.cardH(), cardBorder);

                String rightTag = isActive ? "§a● LIVE" : (cardHover ? "§eOpen" : "");
                int rightTagW = rightTag.isEmpty() ? 0 : font.width(rightTag);
                int maxTitleW = PAGE_CARD_W - 10 - rightTagW;
                String cardTitle = trimToWidth(font, buildCardTitle(page), Math.max(40, maxTitleW));
                graphics.text(font, cardTitle, pp.x() + 4, drawY + 3, 0xFFFFFFFF, true);
                if (!rightTag.isEmpty()) {
                    graphics.text(font, rightTag, pp.x() + PAGE_CARD_W - rightTagW - 4, drawY + 3, 0xFFFFFFFF, true);
                }

                if (rows <= 0) {
                    graphics.centeredText(font, "§7Click to load items", pp.x() + PAGE_CARD_W / 2, drawY + 20, 0xFF8C94AA);
                    continue;
                }

                int totalSlots = rows * 9;
                for (int i = 0; i < totalSlots; i++) {
                    int sx = pp.x() + 4 + (i % 9) * SLOT_SIZE;
                    int sy = drawY + CARD_HEADER_H + 3 + (i / 9) * SLOT_SIZE;

                    // Quick cull per slot row
                    if (sy + 18 < viewportY || sy > viewportY + viewportH) {
                        continue;
                    }

                    ItemStack stack = getPageSlotStack(page, isActive, liveMenu, i);
                    graphics.fill(sx - 1, sy - 1, sx + 17, sy + 17, 0xFF0E1016);
                    graphics.outline(sx - 1, sy - 1, 18, 18, 0xFF232837);

                    if (!stack.isEmpty()) {
                        graphics.item(stack, sx, sy);
                        graphics.itemDecorations(font, stack, sx, sy);
                    }

                    if (hasQuery) {
                        if (!stack.isEmpty() && matchesSearch(stack, queryNorm)) {
                            graphics.outline(sx - 1, sy - 1, 18, 18, 0xFF55FF55);
                        } else {
                            graphics.fill(sx - 1, sy - 1, sx + 17, sy + 17, 0xB00B0D13);
                        }
                    }

                    int liveSlotIdx = (isActive && liveMenu != null) ? (9 + i) : -1;
                    SlotHit slotHit = new SlotHit(sx, sy, liveSlotIdx, stack);
                    renderedSlots.add(slotHit);

                    if (cursorInViewport && slotHit.contains(mouseX, mouseY)) {
                        graphics.fill(sx, sy, sx + 16, sy + 16, 0x44FFFFFF);
                        if (!stack.isEmpty()) {
                            hoveredStack = stack;
                        }
                    }
                }
            }
        }

        graphics.disableScissor();

        // Scrollbar
        drawScrollbar(graphics);

        // Player inventory panel at bottom (always visible)
        hoveredStack = drawPlayerInventoryPanel(font, graphics, client, liveMenu, mouseX, mouseY, hoveredStack);

        // Top stratum: carried item under cursor + tooltip
        graphics.nextStratum();
        ItemStack carried = liveMenu != null ? liveMenu.getCarried() : ItemStack.EMPTY;
        if (!carried.isEmpty()) {
            graphics.item(carried, mouseX - 8, mouseY - 8);
            graphics.itemDecorations(font, carried, mouseX - 8, mouseY - 8);
        } else if (!hoveredStack.isEmpty()) {
            graphics.setTooltipForNextFrame(font, hoveredStack, mouseX, mouseY);
        }
    }

    private ItemStack drawPlayerInventoryPanel(Font font, GuiGraphicsExtractor graphics, Minecraft client,
                                               ChestMenu liveMenu, int mouseX, int mouseY, ItemStack hoveredStack) {
        graphics.fill(playerX, playerY, playerX + PLAYER_W, playerY + PLAYER_H, 0xEA12151C);
        graphics.outline(playerX, playerY, PLAYER_W, PLAYER_H, 0xFF2D3348);

        if (client.player == null) {
            return hoveredStack;
        }
        String queryNorm = searchQuery == null ? "" : searchQuery.trim().toLowerCase(Locale.ROOT);
        boolean hasQuery = !queryNorm.isEmpty();
        int containerSlots = (liveMenu != null) ? liveMenu.getRowCount() * 9 : 0;

        for (int invIdx = 0; invIdx < 36; invIdx++) {
            int sx;
            int sy;
            int liveSlotIdx = -1;
            if (invIdx < 9) {
                sx = playerX + 8 + invIdx * SLOT_SIZE;
                sy = playerY + 65;
                if (liveMenu != null) {
                    liveSlotIdx = containerSlots + 27 + invIdx;
                }
            } else {
                int row = (invIdx - 9) / 9;
                int col = (invIdx - 9) % 9;
                sx = playerX + 8 + col * SLOT_SIZE;
                sy = playerY + 7 + row * SLOT_SIZE;
                if (liveMenu != null) {
                    liveSlotIdx = containerSlots + (invIdx - 9);
                }
            }

            ItemStack stack = (liveSlotIdx >= 0 && liveSlotIdx < liveMenu.slots.size())
                    ? liveMenu.getSlot(liveSlotIdx).getItem()
                    : client.player.getInventory().getItem(invIdx);

            graphics.fill(sx - 1, sy - 1, sx + 17, sy + 17, 0xFF0E1016);
            graphics.outline(sx - 1, sy - 1, 18, 18, 0xFF232837);

            if (!stack.isEmpty()) {
                graphics.item(stack, sx, sy);
                graphics.itemDecorations(font, stack, sx, sy);
            }

            if (hasQuery) {
                if (!stack.isEmpty() && matchesSearch(stack, queryNorm)) {
                    graphics.outline(sx - 1, sy - 1, 18, 18, 0xFF55FF55);
                } else {
                    graphics.fill(sx - 1, sy - 1, sx + 17, sy + 17, 0xB00B0D13);
                }
            }

            SlotHit hit = new SlotHit(sx, sy, liveSlotIdx, stack);
            renderedSlots.add(hit);
            if (hit.contains(mouseX, mouseY)) {
                graphics.fill(sx, sy, sx + 16, sy + 16, 0x44FFFFFF);
                if (!stack.isEmpty()) {
                    hoveredStack = stack;
                }
            }
        }
        return hoveredStack;
    }

    public boolean mouseClicked(Screen screen, Minecraft client, MouseButtonEvent event, boolean doubleClick,
                                StoragePageSlot activePage, boolean isStorageOverview, ChestMenu liveMenu) {
        double mx = event.x();
        double my = event.y();
        int button = event.button();

        // Header filter pills
        if (button == InputConstants.MOUSE_BUTTON_LEFT) {
            if (pillAll != null && pillAll.contains(mx, my)) {
                tabFilter = 0;
                clampScroll();
                setSearchFocus(screen, false);
                return true;
            }
            if (pillEc != null && pillEc.contains(mx, my)) {
                tabFilter = 1;
                clampScroll();
                setSearchFocus(screen, false);
                return true;
            }
            if (pillBp != null && pillBp.contains(mx, my)) {
                tabFilter = 2;
                clampScroll();
                setSearchFocus(screen, false);
                return true;
            }
            if (pillCols != null && pillCols.contains(mx, my)) {
                HoldAttackConfig cfg = HoldAttackClient.getConfig();
                if (cfg != null) {
                    cfg.storageOverlayColumns = (cfg.storageOverlayColumns >= 4) ? 2 : (cfg.storageOverlayColumns + 1);
                    cfg.save();
                    clampScroll();
                }
                setSearchFocus(screen, false);
                return true;
            }
            if (pillAction != null && pillAction.contains(mx, my)) {
                setSearchFocus(screen, false);
                if (liveMenu != null) {
                    StorageManager.openVanillaStorage(client, isStorageOverview);
                } else if (client.player != null && client.player.connection != null) {
                    StorageManager.sendCommandDirect(client, "storage");
                }
                return true;
            }
            if (pillClose != null && pillClose.contains(mx, my)) {
                StorageManager.cancelNavigation();
                screen.onClose();
                return true;
            }
            if (pillEmptyScan != null && pillEmptyScan.contains(mx, my)) {
                StorageManager.sendCommandDirect(client, "storage");
                return true;
            }
        }

        // Search box interaction
        if (searchBox != null && isOverWidget(searchBox, mx, my)) {
            if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
                searchBox.setValue("");
                searchQuery = "";
                clampScroll();
            }
            setSearchFocus(screen, true);
            searchBox.mouseClicked(event, doubleClick);
            return true;
        }
        setSearchFocus(screen, false);

        // Scrollbar click & grab
        if (button == InputConstants.MOUSE_BUTTON_LEFT && getMaxScroll() > 0.0f
                && mx >= scrollbarX - 2 && mx <= scrollbarX + SCROLLBAR_W + 2
                && my >= scrollbarY && my <= scrollbarY + scrollbarH) {
            draggingScrollbar = true;
            scrollToMouseY(my);
            return true;
        }

        // Live slot click (active storage page OR player inventory)
        if (liveMenu != null && client != null && client.gameMode != null && client.player != null) {
            for (SlotHit hit : renderedSlots) {
                if (!hit.contains(mx, my)) {
                    continue;
                }
                if (hit.liveMenuSlot() >= 0) {
                    boolean inViewportOrPlayer = my >= playerY || (mx >= viewportX && mx < viewportX + viewportW && my >= viewportY && my < viewportY + viewportH);
                    if (!inViewportOrPlayer) {
                        continue;
                    }
                    long now = System.currentTimeMillis();
                    boolean isDouble = doubleClick || (button == InputConstants.MOUSE_BUTTON_LEFT
                            && hit.liveMenuSlot() == lastClickedLiveSlot
                            && (now - lastClickTimeMs) < 250L);
                    lastClickTimeMs = now;
                    lastClickedLiveSlot = hit.liveMenuSlot();

                    int containerBtn = toContainerButton(button);
                    boolean isLeftOrRight = (button == InputConstants.MOUSE_BUTTON_LEFT || button == InputConstants.MOUSE_BUTTON_RIGHT);
                    ContainerInput inputType;
                    if (isDouble && button == InputConstants.MOUSE_BUTTON_LEFT && !liveMenu.getCarried().isEmpty()) {
                        inputType = ContainerInput.PICKUP_ALL;
                    } else if (event.hasShiftDown() && isLeftOrRight) {
                        inputType = ContainerInput.QUICK_MOVE;
                    } else if (button == InputConstants.MOUSE_BUTTON_MIDDLE) {
                        inputType = ContainerInput.CLONE;
                    } else {
                        inputType = ContainerInput.PICKUP;
                    }
                    client.gameMode.handleContainerInput(
                            liveMenu.containerId, hit.liveMenuSlot(), containerBtn, inputType, client.player
                    );
                    return true;
                }
            }
        }

        // Inactive card click inside viewport -> navigate to that Ender Chest or Backpack
        if (button == InputConstants.MOUSE_BUTTON_LEFT
                && mx >= viewportX && mx < viewportX + viewportW
                && my >= viewportY && my < viewportY + viewportH) {
            for (CardHit card : renderedCards) {
                if (card.contains(mx, my)) {
                    if (!card.isActive()) {
                        if (liveMenu != null && !liveMenu.getCarried().isEmpty()) {
                            StatusHud.pushToast("§ePlace held item down before switching pages", 0xFFFFAA00, 2000L);
                            return true;
                        }
                        StorageManager.navigateToPage(client, card.slot());
                        return true;
                    }
                    return true;
                }
            }
        }

        // Clicking outside panels with carried item -> standard throw outside (-999)
        boolean insideOverview = mx >= overviewX && mx < overviewX + overviewW && my >= overviewY && my < overviewY + overviewH;
        boolean insidePlayer = mx >= playerX && mx < playerX + PLAYER_W && my >= playerY && my < playerY + PLAYER_H;
        if (!insideOverview && !insidePlayer && liveMenu != null && !liveMenu.getCarried().isEmpty()
                && client != null && client.gameMode != null && client.player != null
                && (button == InputConstants.MOUSE_BUTTON_LEFT || button == InputConstants.MOUSE_BUTTON_RIGHT)) {
            client.gameMode.handleContainerInput(
                    liveMenu.containerId, -999, toContainerButton(button), ContainerInput.PICKUP, client.player
            );
            return true;
        }

        return insideOverview || insidePlayer;
    }

    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingScrollbar) {
            draggingScrollbar = false;
            return true;
        }
        return false;
    }

    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingScrollbar) {
            scrollToMouseY(event.y());
            return true;
        }
        return false;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double scrollXDelta, double scrollYDelta) {
        float step = (isShiftDown() ? 72.0f : 36.0f);
        scrollY -= (float) (scrollYDelta * step);
        clampScroll();
        return true;
    }

    public boolean keyPressed(Screen screen, Minecraft client, KeyEvent event, ChestMenu liveMenu) {
        // Ctrl+F focuses search bar
        if (event.hasControlDown() && event.key() == InputConstants.KEY_F && searchBox != null) {
            setSearchFocus(screen, true);
            return true;
        }

        if (searchBox != null && searchBox.isFocused()) {
            if (event.key() == InputConstants.KEY_ESCAPE) {
                setSearchFocus(screen, false);
                return true;
            }
            if (searchBox.keyPressed(event)) {
                return true;
            }
            // Swallow regular keys (like 'E' or '1-9') while typing in the search bar
            return true;
        }

        if (event.key() == InputConstants.KEY_ESCAPE
                || (client != null && client.options.keyInventory.matches(event))) {
            StorageManager.cancelNavigation();
            screen.onClose();
            return true;
        }

        // Hotbar 1-9 swap & Q drop on hovered live slots
        if (liveMenu != null && client != null && client.gameMode != null && client.player != null) {
            double mx = client.mouseHandler.getScaledXPos(client.getWindow());
            double my = client.mouseHandler.getScaledYPos(client.getWindow());
            int hoveredLiveSlot = -1;
            for (SlotHit hit : renderedSlots) {
                if (hit.liveMenuSlot() >= 0 && hit.contains(mx, my)) {
                    hoveredLiveSlot = hit.liveMenuSlot();
                    break;
                }
            }
            if (hoveredLiveSlot >= 0) {
                for (int i = 0; i < 9; i++) {
                    if (client.options.keyHotbarSlots[i].matches(event)) {
                        client.gameMode.handleContainerInput(
                                liveMenu.containerId, hoveredLiveSlot, i, ContainerInput.SWAP, client.player
                        );
                        return true;
                    }
                }
                if (client.options.keyDrop.matches(event)) {
                    client.gameMode.handleContainerInput(
                            liveMenu.containerId, hoveredLiveSlot, event.hasControlDown() ? 1 : 0,
                            ContainerInput.THROW, client.player
                    );
                    return true;
                }
            }
        }

        return false;
    }

    private void computeLayout(Font font, String titleText, int screenW, int screenH,
                               boolean showOpenStorageBtn, boolean liveMode) {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        int desiredCols = (cfg != null) ? cfg.storageOverlayColumns : 3;
        int maxFitCols = Math.max(1, (screenW - 34) / (PAGE_CARD_W + CARD_GAP));
        cols = Math.max(1, Math.min(desiredCols, maxFitCols));

        int titleW = font.width(titleText);
        int minHeaderInnerW = titleW + 8 + 104 + 64 + 60;
        int gridInnerW = cols * PAGE_CARD_W + (cols - 1) * CARD_GAP;
        int panelInnerW = Math.max(gridInnerW, Math.max(356, minHeaderInnerW));
        overviewW = 8 + panelInnerW + 6 + SCROLLBAR_W + 6;
        int gapToPlayer = 4;
        overviewH = Math.max(116, screenH - 18 - PLAYER_H - gapToPlayer);
        overviewX = (screenW - overviewW) / 2;
        overviewY = (screenH - (overviewH + gapToPlayer + PLAYER_H)) / 2;

        viewportX = overviewX + 8;
        viewportY = overviewY + HEADER_H + 4;
        viewportW = panelInnerW;
        viewportH = Math.max(60, overviewH - HEADER_H - 10);
        lastViewportH = viewportH;

        scrollbarX = overviewX + overviewW - 6 - SCROLLBAR_W;
        scrollbarY = viewportY;
        scrollbarH = viewportH;

        playerX = (screenW - PLAYER_W) / 2;
        playerY = overviewY + overviewH + gapToPlayer;

        // Place header controls cleanly without overlap using measured title width
        int leftX = overviewX + 8 + titleW + 8;
        int pillY = overviewY + 5;
        pillAll = new PillButton(leftX, pillY, 24, 16, "All",
                tabFilter == 0 ? 0xFF33426B : 0xFF202534, tabFilter == 0 ? 0xFF5865F2 : 0xFF32384D, 0xFFFFFFFF);
        leftX += 27;

        pillEc = new PillButton(leftX, pillY, 22, 16, "EC",
                tabFilter == 1 ? 0xFF472C5E : 0xFF202534, tabFilter == 1 ? 0xFFB86BFF : 0xFF32384D, 0xFFFFFFFF);
        leftX += 25;

        pillBp = new PillButton(leftX, pillY, 22, 16, "BP",
                tabFilter == 2 ? 0xFF543C20 : 0xFF202534, tabFilter == 2 ? 0xFFFFAA00 : 0xFF32384D, 0xFFFFFFFF);
        leftX += 25;

        pillCols = new PillButton(leftX, pillY, 26, 16, cols + "c",
                0xFF202534, 0xFF32384D, 0xFFB8C4DF);
        leftX += 30;

        int rightX = overviewX + overviewW - 8;
        if (liveMode) {
            int vw = 48;
            pillAction = new PillButton(rightX - vw, pillY, vw, 16, "Vanilla",
                    0xFF202534, 0xFF454E6B, 0xFFD0D7EC);
            pillClose = null;
            rightX -= (vw + 4);
        } else {
            int cw = 16;
            pillClose = new PillButton(rightX - cw, pillY, cw, 16, "X",
                    0xFF3A1E24, 0xFFAA4444, 0xFFFFAAAA);
            rightX -= (cw + 4);
            if (showOpenStorageBtn) {
                int ow = 46;
                pillAction = new PillButton(rightX - ow, pillY, ow, 16, "Open",
                        0xFF213A2A, 0xFF45A862, 0xFFCCFFCC);
                rightX -= (ow + 4);
            } else {
                pillAction = null;
            }
        }

        if (searchBox != null) {
            int sbW = Math.max(52, rightX - leftX);
            searchBox.setX(leftX);
            searchBox.setY(overviewY + 5);
            searchBox.setWidth(sbW);
            searchBox.setHeight(16);
        }
    }

    private List<StorageCache.CachedPage> collectVisiblePages(StoragePageSlot activePage, ChestMenu liveMenu) {
        Map<StoragePageSlot, StorageCache.CachedPage> snapshot = StorageCache.snapshot();
        if (activePage != null && !snapshot.containsKey(activePage)) {
            int liveRows = (liveMenu != null && liveMenu.getRowCount() >= 2) ? (liveMenu.getRowCount() - 1) : 0;
            snapshot.put(activePage, new StorageCache.CachedPage(
                    activePage, activePage.defaultName(), liveRows, List.of(), System.currentTimeMillis()
            ));
        }

        String queryNorm = (searchQuery == null) ? "" : searchQuery.trim().toLowerCase(Locale.ROOT);
        boolean hasQuery = !queryNorm.isEmpty();

        List<StorageCache.CachedPage> out = new ArrayList<>();
        for (StorageCache.CachedPage page : snapshot.values()) {
            if (tabFilter == 1 && !page.slot().isEnderChest()) {
                continue;
            }
            if (tabFilter == 2 && !page.slot().isBackpack()) {
                continue;
            }

            boolean isActive = activePage != null && page.slot().equals(activePage);
            if (!hasQuery || isActive) {
                out.add(page);
                continue;
            }

            boolean matched = false;
            for (ItemStack stack : page.items()) {
                if (!stack.isEmpty() && matchesSearch(stack, queryNorm)) {
                    matched = true;
                    break;
                }
            }
            if (matched) {
                out.add(page);
            }
        }
        return out;
    }

    private static int getEffectiveRows(StorageCache.CachedPage page, boolean isActive, ChestMenu liveMenu) {
        if (isActive && liveMenu != null && liveMenu.getRowCount() >= 2) {
            return liveMenu.getRowCount() - 1;
        }
        return page.rows();
    }

    private static ItemStack getPageSlotStack(StorageCache.CachedPage page, boolean isActive, ChestMenu liveMenu, int idx) {
        if (isActive && liveMenu != null) {
            int menuIdx = 9 + idx;
            if (menuIdx >= 0 && menuIdx < liveMenu.slots.size()) {
                return liveMenu.getSlot(menuIdx).getItem();
            }
            return ItemStack.EMPTY;
        }
        if (idx >= 0 && idx < page.items().size()) {
            return page.items().get(idx);
        }
        return ItemStack.EMPTY;
    }

    private static boolean matchesSearch(ItemStack stack, String queryNorm) {
        if (stack == null || stack.isEmpty() || queryNorm.isEmpty()) {
            return false;
        }
        String[] words = queryNorm.split("\\s+");
        String name = StoragePageSlot.stripFormatting(stack.getHoverName().getString()).toLowerCase(Locale.ROOT);

        List<String> loreLines = null;
        for (String word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (name.contains(word)) {
                continue;
            }
            if (loreLines == null) {
                loreLines = new ArrayList<>();
                ItemLore lore = stack.get(DataComponents.LORE);
                if (lore != null) {
                    for (Component line : lore.lines()) {
                        loreLines.add(StoragePageSlot.stripFormatting(line.getString()).toLowerCase(Locale.ROOT));
                    }
                }
            }
            boolean inLore = false;
            for (String line : loreLines) {
                if (line.contains(word)) {
                    inLore = true;
                    break;
                }
            }
            if (!inLore) {
                return false;
            }
        }
        return true;
    }

    private void drawScrollbar(GuiGraphicsExtractor graphics) {
        graphics.fill(scrollbarX, scrollbarY, scrollbarX + SCROLLBAR_W, scrollbarY + scrollbarH, 0xFF10131A);
        graphics.outline(scrollbarX, scrollbarY, SCROLLBAR_W, scrollbarH, 0xFF262B3D);
        float maxScroll = getMaxScroll();
        if (maxScroll <= 0.0f) {
            return;
        }
        int knobH = Math.max(18, Math.round((float) scrollbarH * ((float) lastViewportH / (float) lastContentHeight)));
        knobH = Math.min(scrollbarH - 2, knobH);
        float frac = Mth.clamp(scrollY / maxScroll, 0.0f, 1.0f);
        int knobY = scrollbarY + 1 + Math.round(frac * (scrollbarH - 2 - knobH));
        graphics.fill(scrollbarX + 1, knobY, scrollbarX + SCROLLBAR_W - 1, knobY + knobH,
                draggingScrollbar ? 0xFF7B88FF : 0xFF5865F2);
    }

    private float getMaxScroll() {
        return Math.max(0.0f, lastContentHeight - lastViewportH);
    }

    private void clampScroll() {
        scrollY = Mth.clamp(scrollY, 0.0f, getMaxScroll());
    }

    private void scrollToMouseY(double my) {
        float maxScroll = getMaxScroll();
        if (maxScroll <= 0.0f || scrollbarH <= 0) {
            scrollY = 0.0f;
            return;
        }
        float frac = Mth.clamp((float) ((my - scrollbarY) / scrollbarH), 0.0f, 1.0f);
        scrollY = frac * maxScroll;
    }

    private void setSearchFocus(Screen screen, boolean focus) {
        if (searchBox != null) {
            searchBox.setFocused(focus);
        }
        if (screen != null) {
            screen.setFocused(focus ? searchBox : null);
        }
    }

    private static void drawPill(GuiGraphicsExtractor graphics, Font font, PillButton pill, int mouseX, int mouseY) {
        if (pill == null) {
            return;
        }
        boolean hover = pill.contains(mouseX, mouseY);
        int bg = hover ? brighten(pill.bg(), 18) : pill.bg();
        graphics.fill(pill.x(), pill.y(), pill.x() + pill.w(), pill.y() + pill.h(), bg);
        graphics.outline(pill.x(), pill.y(), pill.w(), pill.h(), pill.border());
        int tw = font.width(pill.label());
        graphics.text(font, pill.label(), pill.x() + (pill.w() - tw) / 2, pill.y() + 4, pill.textColor(), true);
    }

    private static int brighten(int argb, int delta) {
        int a = (argb >>> 24) & 0xFF;
        int r = Math.min(255, ((argb >>> 16) & 0xFF) + delta);
        int g = Math.min(255, ((argb >>> 8) & 0xFF) + delta);
        int b = Math.min(255, (argb & 0xFF) + delta);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static String buildCardTitle(StorageCache.CachedPage page) {
        String badge = page.slot().shortBadge();
        String raw = page.title() == null ? "" : page.title();
        // Avoid repeating "Ender Chest" or "Backpack" noisily when badge already says EC/BP
        if (raw.startsWith("Ender Chest") || raw.equals(page.slot().defaultName())) {
            return badge;
        }
        return badge + " §7• §f" + raw;
    }

    private static String trimToWidth(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }
        String ell = "...";
        int ellW = font.width(ell);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            sb.append(text.charAt(i));
            if (font.width(sb.toString()) + ellW > maxWidth) {
                if (!sb.isEmpty()) {
                    sb.deleteCharAt(sb.length() - 1);
                }
                break;
            }
        }
        while (!sb.isEmpty() && sb.charAt(sb.length() - 1) == '§') {
            sb.deleteCharAt(sb.length() - 1);
        }
        return sb + ell;
    }

    private static boolean isOverWidget(EditBox box, double mx, double my) {
        return mx >= box.getX() && mx < box.getX() + box.getWidth()
                && my >= box.getY() && my < box.getY() + box.getHeight();
    }

    private static boolean isShiftDown() {
        return Minecraft.getInstance().hasShiftDown();
    }
}
