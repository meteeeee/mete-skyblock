package com.metes.autoexperiments.config;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * Tabbed configuration screen for AutoExperiments, Bazaar Tracker, Auto Forge, and Auto Sell.
 */
public class ConfigGui extends Screen {
    private enum Page {
        MAIN,
        AUTO_EXPERIMENTS,
        BAZAAR_TRACKER
    }

    private static final int MIN_DELAY = 0;
    private static final int MAX_DELAY = 2000;

    private Page currentPage = Page.MAIN;
    private DelaySlider delaySlider;
    private EditBox delayTextField;
    private boolean syncingDelayWidgets = false;

    public ConfigGui() {
        super(Component.literal("AutoExperiments Config"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        delaySlider = null;
        delayTextField = null;

        int centerX = this.width / 2;
        int startY = this.height / 4;
        int buttonWidth = 200;
        int buttonHeight = 20;
        int spacing = 26;

        switch (currentPage) {
            case MAIN -> initMainPage(centerX, startY, buttonWidth, buttonHeight, spacing);
            case AUTO_EXPERIMENTS -> initAutoExperimentsPage(centerX, startY, buttonWidth, buttonHeight, spacing);
            case BAZAAR_TRACKER -> initBazaarTrackerPage(centerX, startY, buttonWidth, buttonHeight, spacing);
        }
    }

    private void initMainPage(int centerX, int startY, int buttonWidth, int buttonHeight, int spacing) {
        this.addRenderableWidget(Button.builder(
                Component.literal("§b§lAuto Experiments §7>"),
                btn -> switchPage(Page.AUTO_EXPERIMENTS)
        ).bounds(centerX - buttonWidth / 2, startY, buttonWidth, buttonHeight).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("§e§lBazaar Tracker §7>"),
                btn -> switchPage(Page.BAZAAR_TRACKER)
        ).bounds(centerX - buttonWidth / 2, startY + spacing, buttonWidth, buttonHeight).build());

        this.addRenderableWidget(Button.builder(
                getAutoForgeText(),
                btn -> {
                    Config.INSTANCE.setAutoForgeEnabled(!Config.INSTANCE.getAutoForgeEnabled());
                    btn.setMessage(getAutoForgeText());
                }
        ).bounds(centerX - buttonWidth / 2, startY + spacing * 2, buttonWidth, buttonHeight).build());

        this.addRenderableWidget(Button.builder(
                getAutoSellText(),
                btn -> {
                    Config.INSTANCE.setAutoSellEnabled(!Config.INSTANCE.getAutoSellEnabled());
                    btn.setMessage(getAutoSellText());
                }
        ).bounds(centerX - buttonWidth / 2, startY + spacing * 3, buttonWidth, buttonHeight).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("Close"),
                btn -> this.onClose()
        ).bounds(centerX - 50, startY + spacing * 4 + 6, 100, buttonHeight).build());
    }

    private void initAutoExperimentsPage(int centerX, int startY, int buttonWidth, int buttonHeight, int spacing) {
        this.addRenderableWidget(Button.builder(
                getAutoExperimentsText(),
                btn -> {
                    Config.INSTANCE.toggleAutoExperiments();
                    btn.setMessage(getAutoExperimentsText());
                }
        ).bounds(centerX - buttonWidth / 2, startY, buttonWidth, buttonHeight).build());

        this.addRenderableWidget(Button.builder(
                getAutoCloseText(),
                btn -> {
                    Config.INSTANCE.setAutoCloseExperiments(!Config.INSTANCE.getAutoCloseExperiments());
                    btn.setMessage(getAutoCloseText());
                }
        ).bounds(centerX - buttonWidth / 2, startY + spacing, buttonWidth, buttonHeight).build());

        int sliderX = centerX - buttonWidth / 2;
        int sliderY = startY + spacing * 2 + 16;

        delaySlider = this.addRenderableWidget(new DelaySlider(
                sliderX, sliderY, buttonWidth, buttonHeight, Config.INSTANCE.getAutoExperimentsDelay()
        ));

        delayTextField = this.addRenderableWidget(new EditBox(
                this.font,
                centerX + buttonWidth / 2 + 8,
                sliderY,
                52,
                buttonHeight,
                Component.literal("Delay ms")
        ));
        delayTextField.setMaxLength(4);
        delayTextField.setValue(String.valueOf(Config.INSTANCE.getAutoExperimentsDelay()));
        delayTextField.setResponder(text -> {
            if (syncingDelayWidgets) {
                return;
            }
            String trimmed = text.trim();
            if (trimmed.isEmpty()) {
                return;
            }
            try {
                long parsed = Long.parseLong(trimmed);
                long clamped = Math.max(MIN_DELAY, Math.min(MAX_DELAY, parsed));
                Config.INSTANCE.setAutoExperimentsDelay(clamped);
                if (delaySlider != null) {
                    syncingDelayWidgets = true;
                    delaySlider.syncValue(clamped);
                    syncingDelayWidgets = false;
                }
            } catch (NumberFormatException ignored) {
            }
        });

        this.addRenderableWidget(Button.builder(
                Component.literal("§c< Back"),
                btn -> {
                    applyDelayFromTextField();
                    switchPage(Page.MAIN);
                }
        ).bounds(centerX - 50, startY + spacing * 4 + 18, 100, buttonHeight).build());
    }

    private void initBazaarTrackerPage(int centerX, int startY, int buttonWidth, int buttonHeight, int spacing) {
        this.addRenderableWidget(Button.builder(
                getBazaarTrackerText(),
                btn -> {
                    Config.INSTANCE.setBazaarTrackerEnabled(!Config.INSTANCE.getBazaarTrackerEnabled());
                    btn.setMessage(getBazaarTrackerText());
                }
        ).bounds(centerX - buttonWidth / 2, startY, buttonWidth, buttonHeight).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("§c< Back"),
                btn -> switchPage(Page.MAIN)
        ).bounds(centerX - 50, startY + spacing * 3, 100, buttonHeight).build());
    }

    private void switchPage(Page page) {
        this.currentPage = page;
        this.rebuildWidgets();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0x77000000);
        int startY = this.height / 4;

        switch (currentPage) {
            case MAIN -> {
                graphics.centeredText(this.font, "§l§6AutoExperiments Mod", this.width / 2, startY - 30, 0xFFFFFFFF);
                graphics.centeredText(this.font, "§7Select a category:", this.width / 2, startY - 15, 0xFFAAAAAA);
            }
            case AUTO_EXPERIMENTS -> {
                graphics.centeredText(this.font, "§l§bAuto Experiments Settings", this.width / 2, startY - 30, 0xFFFFFFFF);
                graphics.centeredText(this.font, "Click Delay (ms)", this.width / 2, startY + 55, 0xFFAAAAAA);
                long delay = Config.INSTANCE.getAutoExperimentsDelay();
                if (delay < 200) {
                    int sliderY = startY + 26 * 2 + 16;
                    graphics.centeredText(
                            this.font,
                            "§c§lWARNING: §eNot recommended below 200ms!",
                            this.width / 2,
                            sliderY + 25,
                            0xFFFFAAAA
                    );
                }
            }
            case BAZAAR_TRACKER -> {
                graphics.centeredText(this.font, "§l§eBazaar Tracker Settings", this.width / 2, startY - 30, 0xFFFFFFFF);
                graphics.centeredText(
                        this.font,
                        "§7Shows Mithril Plate cost & automation in Bazaar",
                        this.width / 2,
                        startY + 30,
                        0xFFAAAAAA
                );
            }
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == InputConstants.KEY_ESCAPE) {
            if (currentPage != Page.MAIN) {
                if (currentPage == Page.AUTO_EXPERIMENTS) {
                    applyDelayFromTextField();
                }
                switchPage(Page.MAIN);
                return true;
            }
            this.onClose();
            return true;
        }
        if (currentPage == Page.AUTO_EXPERIMENTS && delayTextField != null && delayTextField.isFocused()) {
            if (event.key() == InputConstants.KEY_RETURN) {
                applyDelayFromTextField();
                return true;
            }
        }
        return super.keyPressed(event);
    }

    private void applyDelayFromTextField() {
        if (delayTextField == null) {
            return;
        }
        try {
            String text = delayTextField.getValue().trim();
            if (!text.isEmpty()) {
                long delay = Math.max(MIN_DELAY, Math.min(MAX_DELAY, Long.parseLong(text)));
                Config.INSTANCE.setAutoExperimentsDelay(delay);
                syncingDelayWidgets = true;
                delayTextField.setValue(String.valueOf(delay));
                if (delaySlider != null) {
                    delaySlider.syncValue(delay);
                }
                syncingDelayWidgets = false;
            }
        } catch (NumberFormatException e) {
            syncingDelayWidgets = true;
            delayTextField.setValue(String.valueOf(Config.INSTANCE.getAutoExperimentsDelay()));
            syncingDelayWidgets = false;
        }
    }

    private static Component getAutoExperimentsText() {
        return Component.literal("Auto Experiments: " + (Config.INSTANCE.getAutoExperiments() ? "§aON" : "§cOFF"));
    }

    private static Component getAutoCloseText() {
        return Component.literal("Auto Close: " + (Config.INSTANCE.getAutoCloseExperiments() ? "§aON" : "§cOFF"));
    }

    private static Component getBazaarTrackerText() {
        return Component.literal("Bazaar Tracker: " + (Config.INSTANCE.getBazaarTrackerEnabled() ? "§aON" : "§cOFF"));
    }

    private static Component getAutoForgeText() {
        return Component.literal("§6Auto Forge: " + (Config.INSTANCE.getAutoForgeEnabled() ? "§aON" : "§cOFF"));
    }

    private static Component getAutoSellText() {
        return Component.literal("§bAuto Sell: " + (Config.INSTANCE.getAutoSellEnabled() ? "§aON" : "§cOFF"));
    }

    private class DelaySlider extends AbstractSliderButton {
        DelaySlider(int x, int y, int width, int height, long initialValue) {
            super(x, y, width, height, Component.empty(), toNormalized(initialValue));
            updateMessage();
        }

        private static double toNormalized(long val) {
            long clamped = Math.max(MIN_DELAY, Math.min(MAX_DELAY, val));
            return (double) (clamped - MIN_DELAY) / (MAX_DELAY - MIN_DELAY);
        }

        private long toDelay() {
            return Math.round(MIN_DELAY + this.value * (MAX_DELAY - MIN_DELAY));
        }

        void syncValue(long val) {
            this.value = toNormalized(val);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            this.setMessage(Component.literal(toDelay() + "ms"));
        }

        @Override
        protected void applyValue() {
            long delay = toDelay();
            Config.INSTANCE.setAutoExperimentsDelay(delay);
            if (!syncingDelayWidgets && delayTextField != null) {
                syncingDelayWidgets = true;
                delayTextField.setValue(String.valueOf(delay));
                syncingDelayWidgets = false;
            }
        }

        @Override
        public void onRelease(MouseButtonEvent event) {
            super.onRelease(event);
            Config.INSTANCE.save();
        }
    }
}
