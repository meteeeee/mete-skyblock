package com.holdattack;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MobScannerScreen extends Screen {
    private static final int PANEL_WIDTH = 320;
    private static final int PANEL_HEIGHT = 242;
    private static final int VISIBLE_ROWS = 7;
    private static final int ROW_H = 22;
    private static final double SCAN_RADIUS = 32.0;

    private record DisplayRow(
            String title,
            String subtitle,
            String filterKey,
            String rightInfo
    ) {
    }

    private static final class MobGroup {
        final EntityScanner.ScannedMob closest;
        int count = 1;

        MobGroup(EntityScanner.ScannedMob closest) {
            this.closest = closest;
        }
    }

    private final Screen parent;
    private final HoldAttackConfig config;
    private final List<EntityScanner.ScannedMob> lastScan = new ArrayList<>();
    private final List<DisplayRow> visibleRows = new ArrayList<>();

    private int panelX;
    private int panelY;
    private String currentQuery = "";
    private boolean showSavedOnly = false;
    private int scrollOffset = 0;
    private int refreshTicks = 0;

    private EditBox searchBox;
    private Button modeButton;
    private Button addCrosshairButton;
    private Button addTextButton;

    public MobScannerScreen(Screen parent, HoldAttackConfig config) {
        super(Component.literal("Nearby Mob Scanner"));
        this.parent = parent;
        this.config = config;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        panelX = (this.width - PANEL_WIDTH) / 2;
        panelY = (this.height - PANEL_HEIGHT) / 2;

        this.addRenderableWidget(Button.builder(Component.literal("<- Back"), btn -> this.onClose())
                .bounds(panelX + 8, panelY + 3, 48, 18).build());

        this.addRenderableWidget(Button.builder(Component.literal("§bScan"), btn -> rescan())
                .bounds(panelX + PANEL_WIDTH - 96, panelY + 3, 42, 18).build());

        this.addRenderableWidget(Button.builder(Component.literal("§cClear"), btn -> {
            config.clearCustomMobs();
            rebuildRows();
        }).bounds(panelX + PANEL_WIDTH - 50, panelY + 3, 42, 18).build());

        searchBox = new EditBox(this.font, panelX + 10, panelY + 30, 206, 18, Component.literal("Search"));
        searchBox.setMaxLength(80);
        searchBox.setHint(Component.literal("§7Filter or type e.g. crypt, zealot..."));
        searchBox.setValue(currentQuery);
        searchBox.setResponder(val -> {
            currentQuery = val;
            scrollOffset = 0;
            rebuildRows();
        });
        this.addRenderableWidget(searchBox);
        this.setInitialFocus(searchBox);

        modeButton = Button.builder(modeText(), btn -> {
            showSavedOnly = !showSavedOnly;
            btn.setMessage(modeText());
            scrollOffset = 0;
            rebuildRows();
        }).bounds(panelX + 220, panelY + 30, 90, 18).build();
        this.addRenderableWidget(modeButton);

        addCrosshairButton = Button.builder(Component.literal("+ Crosshair Mob"), btn -> {
            if (this.minecraft != null && this.minecraft.level != null && this.minecraft.player != null
                    && this.minecraft.hitResult instanceof EntityHitResult ehr
                    && this.minecraft.hitResult.getType() == HitResult.Type.ENTITY
                    && ehr.getEntity() instanceof LivingEntity living) {
                EntityScanner.ScannedMob inspected = EntityScanner.inspectSingle(
                        this.minecraft.level, this.minecraft.player, living
                );
                if (inspected != null) {
                    String key = inspected.cleanFilterKey();
                    if (!config.isCustomMob(key)) {
                        config.toggleCustomMob(key);
                        rebuildRows();
                    }
                    btn.setMessage(Component.literal("§aAdded: " + truncate(key, 12)));
                    return;
                }
            }
            btn.setMessage(Component.literal("§cNo mob in crosshair"));
        }).bounds(panelX + 10, panelY + 216, 126, 18).build();
        this.addRenderableWidget(addCrosshairButton);

        addTextButton = Button.builder(Component.literal("+ Add Search Text"), btn -> {
            String raw = currentQuery == null ? "" : currentQuery.trim().toLowerCase(Locale.ROOT);
            if (raw.isEmpty()) {
                btn.setMessage(Component.literal("§cType a name first"));
                return;
            }
            if (!config.isCustomMob(raw)) {
                config.toggleCustomMob(raw);
                rebuildRows();
            }
            btn.setMessage(Component.literal("§aAdded: " + truncate(raw, 10)));
        }).bounds(panelX + 140, panelY + 216, 118, 18).build();
        this.addRenderableWidget(addTextButton);

        rescan();
    }

    @Override
    public void tick() {
        super.tick();
        if (!showSavedOnly && ++refreshTicks >= 15) {
            refreshTicks = 0;
            rescan();
        }
    }

    private void rescan() {
        lastScan.clear();
        if (this.minecraft != null && this.minecraft.level != null && this.minecraft.player != null) {
            lastScan.addAll(EntityScanner.scanNearby(this.minecraft.level, this.minecraft.player, SCAN_RADIUS, false));
        }
        rebuildRows();
    }

    private Component modeText() {
        return Component.literal(showSavedOnly ? "View: §aSaved" : "View: §bNearby");
    }

    private void rebuildRows() {
        visibleRows.clear();
        String trimmed = currentQuery == null ? "" : currentQuery.trim().toLowerCase(Locale.ROOT);

        if (showSavedOnly) {
            for (String saved : config.customMobs) {
                if (!trimmed.isEmpty() && !saved.toLowerCase(Locale.ROOT).contains(trimmed)) {
                    continue;
                }
                visibleRows.add(new DisplayRow(
                        saved,
                        "Custom mob filter",
                        saved,
                        ""
                ));
            }
        } else {
            // Group identical mob types/names so 8 Villagers collapse into 1 clean row: "Villager (x8)"
            Map<String, MobGroup> grouped = new LinkedHashMap<>();
            for (EntityScanner.ScannedMob mob : lastScan) {
                String groupId = mob.cleanFilterKey() + "|" + mob.entityTypeId();
                MobGroup existing = grouped.get(groupId);
                if (existing == null) {
                    grouped.put(groupId, new MobGroup(mob));
                } else {
                    existing.count++;
                }
            }

            for (MobGroup group : grouped.values()) {
                EntityScanner.ScannedMob mob = group.closest;
                String haystack = (mob.rawDisplayName() + " " + mob.cleanFilterKey() + " " + mob.entityTypeId())
                        .toLowerCase(Locale.ROOT);
                if (!trimmed.isEmpty() && !haystack.contains(trimmed)) {
                    continue;
                }

                String baseTitle = cleanTitleForGroup(mob);
                String title = (group.count > 1)
                        ? truncate(baseTitle, 20) + " §7(x" + group.count + ")"
                        : truncate(baseTitle, 26);

                String tagPrefix = mob.playerSkinMob()
                        ? (mob.hostile() ? "[Dungeon/Player] " : "[NPC/Player] ")
                        : "";
                String sub = tagPrefix + mob.entityTypeId() + " • key: " + mob.cleanFilterKey();
                String stats = String.format(Locale.ROOT, "%.1fm  %.0f/%.0f❤",
                        mob.distance(), mob.health(), mob.maxHealth());

                visibleRows.add(new DisplayRow(
                        title,
                        sub,
                        mob.cleanFilterKey(),
                        stats
                ));
            }
        }

        int maxScroll = Math.max(0, visibleRows.size() - VISIBLE_ROWS);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
    }

    private static String cleanTitleForGroup(EntityScanner.ScannedMob mob) {
        String key = mob.cleanFilterKey();
        if (key == null || key.isEmpty()) {
            return mob.rawDisplayName();
        }
        // Title-case the clean key so grouped rows show "Crypt Dreadlord" instead of live fluctuating HP text
        StringBuilder sb = new StringBuilder(key.length());
        boolean capNext = true;
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (capNext && Character.isLetter(c)) {
                sb.append(Character.toUpperCase(c));
                capNext = false;
            } else {
                sb.append(c);
                capNext = (c == ' ' || c == '-' || c == '_');
            }
        }
        return sb.toString();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0x66000000);
        graphics.fill(panelX, panelY, panelX + PANEL_WIDTH, panelY + PANEL_HEIGHT, 0xEB14161D);
        graphics.fill(panelX, panelY, panelX + PANEL_WIDTH, panelY + 24, 0xFF1F2330);
        graphics.fill(panelX, panelY + 24, panelX + PANEL_WIDTH, panelY + 25, 0xFF5865F2);
        graphics.outline(panelX, panelY, PANEL_WIDTH, PANEL_HEIGHT, 0xFF32384D);

        graphics.centeredText(
                this.font,
                "MOB SCANNER (" + config.customMobs.size() + " saved)",
                panelX + PANEL_WIDTH / 2 - 14,
                panelY + 8,
                0xFFFFFFFF
        );

        int listX = panelX + 10;
        int listY = panelY + 53;
        int listW = 290;
        int listH = VISIBLE_ROWS * ROW_H;

        graphics.fill(listX, listY, listX + listW, listY + listH, 0xFF0E1016);
        graphics.outline(listX, listY, listW, listH, 0xFF282E40);

        if (visibleRows.isEmpty()) {
            String emptyMsg = showSavedOnly ? "No saved mob filters" : "No nearby mobs within 32 blocks";
            graphics.centeredText(this.font, emptyMsg, listX + listW / 2, listY + listH / 2 - 4, 0xFF8A90A6);
        } else {
            int end = Math.min(visibleRows.size(), scrollOffset + VISIBLE_ROWS);
            for (int i = scrollOffset; i < end; i++) {
                int rowIndex = i - scrollOffset;
                int rowY = listY + rowIndex * ROW_H;
                DisplayRow row = visibleRows.get(i);
                boolean added = config.isCustomMob(row.filterKey());
                boolean hovered = mouseX >= listX && mouseX < listX + listW
                        && mouseY >= rowY && mouseY < rowY + ROW_H;

                int rowBg = added
                        ? (hovered ? 0xCC1E3A2B : 0xAA162B20)
                        : (hovered ? 0xCC252A3A : (rowIndex % 2 == 0 ? 0x88151822 : 0x44151822));
                graphics.fill(listX + 1, rowY, listX + listW - 1, rowY + ROW_H - 1, rowBg);

                String badge = added ? "§a[ADDED]" : "§7[+ ADD]";
                int bw = this.font.width(badge);
                graphics.text(this.font, badge, listX + listW - bw - 6, rowY + 7, 0xFFFFFFFF);

                if (!row.rightInfo().isEmpty()) {
                    int iw = this.font.width(row.rightInfo());
                    graphics.text(this.font, row.rightInfo(), listX + listW - bw - iw - 12, rowY + 2, 0xFF9AA0B4);
                }

                graphics.text(this.font, row.title(), listX + 6, rowY + 2, added ? 0xFF55FF55 : 0xFFFFFFFF);
                graphics.text(this.font, truncate(row.subtitle(), 38), listX + 6, rowY + 12, 0xFF8A90A6);
            }
        }

        int trackX = panelX + 303;
        graphics.fill(trackX, listY, trackX + 5, listY + listH, 0xFF1A1E2B);
        int total = visibleRows.size();
        if (total > VISIBLE_ROWS) {
            int thumbH = Math.max(16, (int) ((double) VISIBLE_ROWS / total * listH));
            int maxScroll = total - VISIBLE_ROWS;
            int thumbY = listY + (int) ((double) scrollOffset / maxScroll * (listH - thumbH));
            graphics.fill(trackX, thumbY, trackX + 5, thumbY + thumbH, 0xFF5865F2);
        } else {
            graphics.fill(trackX, listY, trackX + 5, listY + listH, 0xFF32384D);
        }

        String footerCount = showSavedOnly
                ? visibleRows.size() + " saved"
                : visibleRows.size() + " types";
        graphics.text(this.font, footerCount, panelX + 262, panelY + 221, 0xFF9AA0B4);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int listX = panelX + 10;
        int listY = panelY + 53;
        int listW = 290;
        int listH = VISIBLE_ROWS * ROW_H;

        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && event.x() >= listX && event.x() < listX + listW
                && event.y() >= listY && event.y() < listY + listH) {
            int idx = scrollOffset + (int) ((event.y() - listY) / ROW_H);
            if (idx >= 0 && idx < visibleRows.size()) {
                DisplayRow row = visibleRows.get(idx);
                config.toggleCustomMob(row.filterKey());
                rebuildRows();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0) {
            int delta = scrollY > 0 ? -3 : 3;
            int maxScroll = Math.max(0, visibleRows.size() - VISIBLE_ROWS);
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset + delta));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void onClose() {
        config.save();
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(parent);
        }
    }

    private static String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) {
            return s == null ? "" : s;
        }
        return s.substring(0, maxLen - 2) + "..";
    }
}
