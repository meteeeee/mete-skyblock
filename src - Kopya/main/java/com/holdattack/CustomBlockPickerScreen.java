package com.holdattack;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class CustomBlockPickerScreen extends Screen {
    private static final int PANEL_WIDTH = 300;
    private static final int PANEL_HEIGHT = 236;
    private static final int VISIBLE_ROWS = 7;
    private static final int ROW_H = 22;

    private record BlockEntry(
            Block block,
            String idString,
            String path,
            String displayName,
            String searchKey,
            ItemStack icon
    ) {
    }

    private final Screen parent;
    private final HoldAttackConfig config;
    private final List<BlockEntry> allBlocks;
    private final List<BlockEntry> filteredBlocks = new ArrayList<>();

    private int panelX;
    private int panelY;
    private String currentQuery = "";
    private boolean showAddedOnly = false;
    private int scrollOffset = 0;

    private EditBox searchBox;
    private Button filterModeButton;
    private Button addCrosshairButton;

    public CustomBlockPickerScreen(Screen parent, HoldAttackConfig config) {
        super(Component.literal("Custom Blocks"));
        this.parent = parent;
        this.config = config;
        this.allBlocks = buildAllBlocks();
        applySearch();
    }

    private static List<BlockEntry> buildAllBlocks() {
        List<BlockEntry> entries = new ArrayList<>();
        BuiltInRegistries.BLOCK.stream().forEach(block -> {
            if (block.defaultBlockState().isAir() || block == Blocks.BEDROCK) {
                return;
            }
            Identifier id = BuiltInRegistries.BLOCK.getKey(block);
            String idStr = id.toString();
            String path = id.getPath();
            String name = block.getName().getString();
            String searchKey = (idStr + " " + path + " " + path.replace('_', ' ') + " " + name).toLowerCase(Locale.ROOT);
            Item item = block.asItem();
            ItemStack icon = (item != Items.AIR) ? new ItemStack(item) : ItemStack.EMPTY;
            entries.add(new BlockEntry(block, idStr, path, name, searchKey, icon));
        });
        entries.sort(Comparator.comparing(BlockEntry::path));
        return entries;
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

        this.addRenderableWidget(Button.builder(Component.literal("§cClear"), btn -> {
            config.clearCustomBlocks();
            applySearch();
        }).bounds(panelX + PANEL_WIDTH - 50, panelY + 3, 42, 18).build());

        searchBox = new EditBox(this.font, panelX + 10, panelY + 30, 196, 18, Component.literal("Search"));
        searchBox.setMaxLength(80);
        searchBox.setHint(Component.literal("§7Search e.g. light_blue_wool..."));
        searchBox.setValue(currentQuery);
        searchBox.setResponder(val -> {
            currentQuery = val;
            scrollOffset = 0;
            applySearch();
        });
        this.addRenderableWidget(searchBox);
        this.setInitialFocus(searchBox);

        filterModeButton = Button.builder(modeText(), btn -> {
            showAddedOnly = !showAddedOnly;
            btn.setMessage(modeText());
            scrollOffset = 0;
            applySearch();
        }).bounds(panelX + 210, panelY + 30, 80, 18).build();
        this.addRenderableWidget(filterModeButton);

        addCrosshairButton = Button.builder(Component.literal("+ Add Crosshair Block"), btn -> {
            if (this.minecraft != null && this.minecraft.level != null
                    && this.minecraft.hitResult instanceof BlockHitResult bhr
                    && this.minecraft.hitResult.getType() == HitResult.Type.BLOCK) {
                Block b = this.minecraft.level.getBlockState(bhr.getBlockPos()).getBlock();
                if (!b.defaultBlockState().isAir() && b != Blocks.BEDROCK) {
                    String idStr = BuiltInRegistries.BLOCK.getKey(b).toString();
                    if (!config.isCustomBlockId(idStr)) {
                        config.toggleCustomBlock(idStr, b);
                        applySearch();
                    }
                    btn.setMessage(Component.literal("§aAdded: " + truncate(b.getName().getString(), 18)));
                    return;
                }
            }
            btn.setMessage(Component.literal("§cNo block in crosshair"));
        }).bounds(panelX + 10, panelY + 213, 176, 18).build();
        this.addRenderableWidget(addCrosshairButton);
    }

    private Component modeText() {
        return Component.literal(showAddedOnly ? "Show: §aAdded" : "Show: §fAll");
    }

    private void applySearch() {
        filteredBlocks.clear();
        String trimmed = currentQuery == null ? "" : currentQuery.trim().toLowerCase(Locale.ROOT);
        String[] tokens = trimmed.isEmpty() ? new String[0] : trimmed.split("[\\s_]+");

        for (BlockEntry entry : allBlocks) {
            if (showAddedOnly && !config.isCustomBlockId(entry.idString())) {
                continue;
            }
            boolean match = true;
            for (String token : tokens) {
                if (!token.isEmpty() && !entry.searchKey().contains(token)) {
                    match = false;
                    break;
                }
            }
            if (match) {
                filteredBlocks.add(entry);
            }
        }
        int maxScroll = Math.max(0, filteredBlocks.size() - VISIBLE_ROWS);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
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
                "CUSTOM BLOCKS (" + config.customBlocks.size() + ")",
                panelX + PANEL_WIDTH / 2,
                panelY + 8,
                0xFFFFFFFF
        );

        int listX = panelX + 10;
        int listY = panelY + 53;
        int listW = 270;
        int listH = VISIBLE_ROWS * ROW_H;

        graphics.fill(listX, listY, listX + listW, listY + listH, 0xFF0E1016);
        graphics.outline(listX, listY, listW, listH, 0xFF282E40);

        if (filteredBlocks.isEmpty()) {
            graphics.centeredText(this.font, "No matching blocks", listX + listW / 2, listY + listH / 2 - 4, 0xFF8A90A6);
        } else {
            int end = Math.min(filteredBlocks.size(), scrollOffset + VISIBLE_ROWS);
            for (int i = scrollOffset; i < end; i++) {
                int rowIndex = i - scrollOffset;
                int rowY = listY + rowIndex * ROW_H;
                BlockEntry entry = filteredBlocks.get(i);
                boolean added = config.isCustomBlockId(entry.idString());
                boolean hovered = mouseX >= listX && mouseX < listX + listW
                        && mouseY >= rowY && mouseY < rowY + ROW_H;

                int rowBg = added
                        ? (hovered ? 0xCC1E3A2B : 0xAA162B20)
                        : (hovered ? 0xCC252A3A : (rowIndex % 2 == 0 ? 0x88151822 : 0x44151822));
                graphics.fill(listX + 1, rowY, listX + listW - 1, rowY + ROW_H - 1, rowBg);

                if (!entry.icon().isEmpty()) {
                    graphics.item(entry.icon(), listX + 4, rowY + 3);
                }

                String title = truncate(entry.displayName(), 28);
                String sub = truncate(entry.path(), 32);
                graphics.text(this.font, title, listX + 24, rowY + 2, added ? 0xFF55FF55 : 0xFFFFFFFF);
                graphics.text(this.font, sub, listX + 24, rowY + 12, 0xFF8A90A6);

                String badge = added ? "§a[ADDED]" : "§7[+ ADD]";
                int bw = this.font.width(badge);
                graphics.text(this.font, badge, listX + listW - bw - 6, rowY + 7, 0xFFFFFFFF);
            }
        }

        int trackX = panelX + 283;
        graphics.fill(trackX, listY, trackX + 5, listY + listH, 0xFF1A1E2B);
        int total = filteredBlocks.size();
        if (total > VISIBLE_ROWS) {
            int thumbH = Math.max(16, (int) ((double) VISIBLE_ROWS / total * listH));
            int maxScroll = total - VISIBLE_ROWS;
            int thumbY = listY + (int) ((double) scrollOffset / maxScroll * (listH - thumbH));
            graphics.fill(trackX, thumbY, trackX + 5, thumbY + thumbH, 0xFF5865F2);
        } else {
            graphics.fill(trackX, listY, trackX + 5, listY + listH, 0xFF32384D);
        }

        graphics.text(this.font, filteredBlocks.size() + " blocks", panelX + 192, panelY + 218, 0xFF9AA0B4);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int listX = panelX + 10;
        int listY = panelY + 53;
        int listW = 270;
        int listH = VISIBLE_ROWS * ROW_H;

        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && event.x() >= listX && event.x() < listX + listW
                && event.y() >= listY && event.y() < listY + listH) {
            int idx = scrollOffset + (int) ((event.y() - listY) / ROW_H);
            if (idx >= 0 && idx < filteredBlocks.size()) {
                BlockEntry entry = filteredBlocks.get(idx);
                config.toggleCustomBlock(entry.idString(), entry.block());
                if (showAddedOnly) {
                    applySearch();
                }
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0) {
            int delta = scrollY > 0 ? -3 : 3;
            int maxScroll = Math.max(0, filteredBlocks.size() - VISIBLE_ROWS);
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
