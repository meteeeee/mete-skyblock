package com.holdattack;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

public class FailsafeScreen extends Screen {
    private static final int PANEL_WIDTH = 276;
    private static final int PANEL_HEIGHT = 246;

    private final Screen parent;
    private final HoldAttackConfig config;

    private int panelX;
    private int panelY;
    private EditBox chatMsgBox;

    public FailsafeScreen(Screen parent, HoldAttackConfig config) {
        super(Component.literal("Miner Failsafe"));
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

        int x = panelX + 14;
        int w = PANEL_WIDTH - 28; // 248
        int halfW = (w - 4) / 2;
        int y = panelY + 34;
        int step = 25;

        // Row 1: Master Failsafe + Look Around
        this.addRenderableWidget(Button.builder(toggleText("Failsafe", config.failsafeEnabled), btn -> {
            config.failsafeEnabled = !config.failsafeEnabled;
            btn.setMessage(toggleText("Failsafe", config.failsafeEnabled));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("Look Around", config.failsafeLookAround), btn -> {
            config.failsafeLookAround = !config.failsafeLookAround;
            btn.setMessage(toggleText("Look Around", config.failsafeLookAround));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        // Row 2: Alarm Sound + Auto-Chat ("huh")
        this.addRenderableWidget(Button.builder(toggleText("Alarm", config.failsafeAlarm), btn -> {
            config.failsafeAlarm = !config.failsafeAlarm;
            btn.setMessage(toggleText("Alarm", config.failsafeAlarm));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("Say Chat", config.failsafeAutoChat), btn -> {
            config.failsafeAutoChat = !config.failsafeAutoChat;
            btn.setMessage(toggleText("Say Chat", config.failsafeAutoChat));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        // Row 3: Triggers (Teleport + Forced Head Turn)
        this.addRenderableWidget(Button.builder(toggleText("TP Detect", config.failsafeDetectTeleport), btn -> {
            config.failsafeDetectTeleport = !config.failsafeDetectTeleport;
            btn.setMessage(toggleText("TP Detect", config.failsafeDetectTeleport));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("Head Snap", config.failsafeDetectRotation), btn -> {
            config.failsafeDetectRotation = !config.failsafeDetectRotation;
            btn.setMessage(toggleText("Head Snap", config.failsafeDetectRotation));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        // Row 4: Alarm Volume slider (0% - 100%) + Test Alarm button
        int volW = 156;
        this.addRenderableWidget(new ValueSlider(x, y, volW, 20, 0.0, 1.0, 0.05, config.failsafeVolume,
                val -> String.format(Locale.ROOT, "Alarm Vol: %.0f%%", val * 100.0),
                val -> config.failsafeVolume = val));

        this.addRenderableWidget(Button.builder(Component.literal("§b♪ Test Alarm"), btn -> {
            if (this.minecraft != null) {
                MinerFailsafe.playTestAlarm(this.minecraft, config);
            }
        }).bounds(x + volW + 4, y, w - volW - 4, 20).build());
        y += step;

        // Row 5: Teleport distance threshold
        this.addRenderableWidget(new ValueSlider(x, y, w, 20, 2.5, 10.0, 0.5, config.failsafeTpDistance,
                val -> String.format(Locale.ROOT, "TP Threshold: %.1f blocks", val),
                val -> config.failsafeTpDistance = val));
        y += step;

        // Row 6: Chat reply text box (defaults to "huh")
        int labelW = 66;
        chatMsgBox = new EditBox(this.font, x + labelW, y + 1, w - labelW, 18, Component.literal("Chat Reply"));
        chatMsgBox.setMaxLength(32);
        chatMsgBox.setHint(Component.literal("§7e.g. huh"));
        chatMsgBox.setValue(config.failsafeChatMessage == null ? "huh" : config.failsafeChatMessage);
        chatMsgBox.setResponder(val -> config.failsafeChatMessage = val);
        this.addRenderableWidget(chatMsgBox);
        y += step;

        // Row 7: Test Full Sequence button (closes GUI and runs full humanlike test safely)
        this.addRenderableWidget(Button.builder(Component.literal("§e▶ Test Full Sequence (No Real Chat)"), btn -> {
            config.save();
            if (this.minecraft != null) {
                MinerFailsafe.startTestSequence(this.minecraft, config);
            }
        }).bounds(x, y + 2, w, 20).build());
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
                "MINER FAILSAFE",
                panelX + PANEL_WIDTH / 2 + 12,
                panelY + 8,
                0xFFFFFFFF
        );

        int chatRowY = panelY + 34 + 25 * 5;
        graphics.text(this.font, "Chat Msg:", panelX + 14, chatRowY + 6, 0xFFB8BED0);

        graphics.centeredText(
                this.font,
                "Ignores lobby evacuates  •  Move mouse/WASD to cancel",
                panelX + PANEL_WIDTH / 2,
                panelY + PANEL_HEIGHT - 14,
                0xFF9AA0B4
        );
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        config.sanitize();
        config.save();
        if (this.minecraft != null) {
            this.minecraft.gui.setScreen(parent);
        }
    }

    private static Component toggleText(String label, boolean state) {
        return Component.literal(label + ": " + (state ? "§aON" : "§cOFF"));
    }

    private class ValueSlider extends AbstractSliderButton {
        private final double min;
        private final double max;
        private final double step;
        private final DoubleFunction<String> formatter;
        private final DoubleConsumer onChange;

        ValueSlider(int x, int y, int width, int height, double min, double max, double step,
                    double initialValue, DoubleFunction<String> formatter, DoubleConsumer onChange) {
            super(x, y, width, height, Component.empty(), toNormalized(initialValue, min, max));
            this.min = min;
            this.max = max;
            this.step = step;
            this.formatter = formatter;
            this.onChange = onChange;
            this.updateMessage();
        }

        private static double toNormalized(double value, double min, double max) {
            double clamped = Math.max(min, Math.min(max, value));
            return (clamped - min) / (max - min);
        }

        private double toSteppedValue() {
            double raw = min + this.value * (max - min);
            double stepped = Math.round(raw / step) * step;
            return Math.max(min, Math.min(max, stepped));
        }

        @Override
        protected void updateMessage() {
            this.setMessage(Component.literal(formatter.apply(toSteppedValue())));
        }

        @Override
        protected void applyValue() {
            onChange.accept(toSteppedValue());
        }

        @Override
        public void onRelease(MouseButtonEvent event) {
            super.onRelease(event);
            config.save();
        }
    }
}
