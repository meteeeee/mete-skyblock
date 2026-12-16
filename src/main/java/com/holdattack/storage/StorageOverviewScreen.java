package com.holdattack.storage;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Standalone / transitional Storage Overview screen (/sbo or "View Storage ->" in menu).
 * In bridgeMode (while waiting 1-2 ticks between closing one page and opening another on Hypixel),
 * it stays up seamlessly until either the new ContainerScreen opens or navigation times out.
 */
public class StorageOverviewScreen extends Screen {
    private final Screen parent;
    private final boolean bridgeMode;
    private final StorageOverlayView view = new StorageOverlayView();

    public StorageOverviewScreen(Screen parent, boolean bridgeMode) {
        super(Component.literal("Storage Overview"));
        this.parent = parent;
        this.bridgeMode = bridgeMode;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        this.addWidget(view.ensureSearchBox(this.font));
    }

    @Override
    public void tick() {
        if (bridgeMode && !StorageManager.isNavigating()) {
            this.onClose();
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // Drawn directly inside StorageOverlayView#render
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        view.render(this, this.minecraft, graphics, mouseX, mouseY, partialTick, null, false, null);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (view.mouseClicked(this, this.minecraft, event, doubleClick, null, false, null)) {
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (view.mouseReleased(event)) {
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (view.mouseDragged(event, dx, dy)) {
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (view.mouseScrolled(mouseX, mouseY, scrollX, scrollY)) {
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (view.keyPressed(this, this.minecraft, event, null)) {
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        StorageManager.cancelNavigation();
        if (this.minecraft != null && parent != null) {
            this.minecraft.gui.setScreen(parent);
            return;
        }
        StorageOverlayView.resetScrollIfConfigured();
        super.onClose();
    }
}
