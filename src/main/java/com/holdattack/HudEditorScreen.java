package com.holdattack;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Interactive drag-and-drop editor for positioning and configuring the Status HUD.
 */
public class HudEditorScreen extends Screen {
    private final Screen parent;
    private final HoldAttackConfig config;

    private StatusHud.HudBounds lastBounds = new StatusHud.HudBounds(6, 6, 120, 40);
    private boolean dragging = false;
    private double dragOffsetX = 0.0;
    private double dragOffsetY = 0.0;

    public HudEditorScreen(Screen parent, HoldAttackConfig config) {
        super(Component.literal("HUD Position Editor"));
        this.parent = parent;
        this.config = config;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        int btnY = Math.max(40, this.height - 32);
        int totalW = 340;
        int startX = (this.width - totalW) / 2;

        this.addRenderableWidget(Button.builder(hudToggleText(), btn -> {
            config.hudEnabled = !config.hudEnabled;
            btn.setMessage(hudToggleText());
            config.save();
        }).bounds(startX, btnY, 82, 20).build());

        this.addRenderableWidget(Button.builder(modeText(), btn -> {
            config.hudShowAllModules = !config.hudShowAllModules;
            btn.setMessage(modeText());
            config.save();
        }).bounds(startX + 86, btnY, 108, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("Reset Pos"), btn -> {
            config.hudXFrac = 0.012;
            config.hudYFrac = 0.28;
            config.save();
        }).bounds(startX + 198, btnY, 76, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal("§aDone"), btn -> this.onClose())
                .bounds(startX + 278, btnY, 62, 20).build());
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0x44000000);

        StatusHud.HudBounds bounds = StatusHud.renderBox(this.minecraft, graphics, config, true);
        if (bounds != null) {
            if (!config.hudEnabled) {
                graphics.fill(bounds.x(), bounds.y(), bounds.x() + bounds.width(), bounds.y() + bounds.height(), 0x77000000);
            }
            lastBounds = bounds;
            int outlineColor = dragging ? 0xFF55FF55 : (!config.hudEnabled ? 0xFFAA4444 : 0xFF5865F2);
            graphics.outline(bounds.x() - 2, bounds.y() - 2, bounds.width() + 4, bounds.height() + 4, outlineColor);

            String hint = !config.hudEnabled
                    ? "§c[HUD DISABLED] §7(Click 'HUD: OFF' below to enable)"
                    : (dragging ? "§aMoving HUD..." : "§b✥ Drag HUD anywhere");
            int hintY = bounds.y() >= 18 ? bounds.y() - 13 : bounds.y() + bounds.height() + 5;
            graphics.text(this.font, hint, bounds.x(), hintY, 0xFFFFFFFF, true);
        }

        graphics.centeredText(
                this.font,
                "§fDrag the Status HUD box (or click anywhere) to move it",
                this.width / 2,
                10,
                0xFFE0E6F5
        );
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            double mx = event.x();
            double my = event.y();
            if (lastBounds != null
                    && mx >= lastBounds.x() - 6 && mx <= lastBounds.x() + lastBounds.width() + 6
                    && my >= lastBounds.y() - 6 && my <= lastBounds.y() + lastBounds.height() + 6) {
                dragOffsetX = mx - lastBounds.x();
                dragOffsetY = my - lastBounds.y();
            } else if (lastBounds != null) {
                dragOffsetX = lastBounds.width() * 0.5;
                dragOffsetY = lastBounds.height() * 0.5;
                updatePositionFromMouse(mx, my);
            }
            dragging = true;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            updatePositionFromMouse(event.x(), event.y());
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            dragging = false;
            config.save();
            return true;
        }
        return super.mouseReleased(event);
    }

    private void updatePositionFromMouse(double mx, double my) {
        int boxW = lastBounds != null ? lastBounds.width() : 120;
        int boxH = lastBounds != null ? lastBounds.height() : 40;
        double newX = mx - dragOffsetX;
        double newY = my - dragOffsetY;
        double availW = Math.max(1.0, this.width - boxW);
        double availH = Math.max(1.0, this.height - boxH);
        config.hudXFrac = Math.max(0.0, Math.min(1.0, newX / availW));
        config.hudYFrac = Math.max(0.0, Math.min(1.0, newY / availH));
    }

    @Override
    public void onClose() {
        dragging = false;
        config.save();
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(parent);
        }
    }

    private Component hudToggleText() {
        return Component.literal("HUD: " + (config.hudEnabled ? "§aON" : "§cOFF"));
    }

    private Component modeText() {
        return Component.literal("Show: " + (config.hudShowAllModules ? "§bAll" : "§aActive Only"));
    }
}
