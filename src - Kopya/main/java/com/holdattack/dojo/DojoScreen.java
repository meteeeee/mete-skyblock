package com.holdattack.dojo;

import com.holdattack.HoldAttackConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

public class DojoScreen extends Screen {
    private static final int PANEL_WIDTH = 276;
    private static final int PANEL_HEIGHT = 262;

    private final Screen parent;
    private final HoldAttackConfig config;

    private int panelX;
    private int panelY;

    public DojoScreen(Screen parent, HoldAttackConfig config) {
        super(Component.literal("Auto Dojo"));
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
        int step = 24;

        // Row 1: Master Auto-Dojo + Force
        this.addRenderableWidget(Button.builder(toggleText("Auto Dojo", config.dojoEnabled), btn -> {
            config.dojoEnabled = !config.dojoEnabled;
            if (!config.dojoEnabled && this.minecraft != null) {
                AutoDojo.resetAll(this.minecraft);
            }
            btn.setMessage(toggleText("Auto Dojo", config.dojoEnabled));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("Force", config.dojoForce), btn -> {
            config.dojoForce = !config.dojoForce;
            if (!config.dojoForce) {
                DojoForce.reset();
            }
            btn.setMessage(toggleText("Force", config.dojoForce));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        // Row 2: Control + Mastery
        this.addRenderableWidget(Button.builder(toggleText("Control", config.dojoControl), btn -> {
            config.dojoControl = !config.dojoControl;
            btn.setMessage(toggleText("Control", config.dojoControl));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("Mastery", config.dojoMastery), btn -> {
            config.dojoMastery = !config.dojoMastery;
            btn.setMessage(toggleText("Mastery", config.dojoMastery));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        // Row 3: Discipline + Swiftness (Beta)
        this.addRenderableWidget(Button.builder(toggleText("Discipline", config.dojoDiscipline), btn -> {
            config.dojoDiscipline = !config.dojoDiscipline;
            btn.setMessage(toggleText("Discipline", config.dojoDiscipline));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("Swift(Beta)", config.dojoSwiftness), btn -> {
            config.dojoSwiftness = !config.dojoSwiftness;
            if (!config.dojoSwiftness) {
                DojoSwiftness.reset();
            }
            btn.setMessage(toggleText("Swift(Beta)", config.dojoSwiftness));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        // Row 4: Force Move mode + Discipline mode
        this.addRenderableWidget(Button.builder(forceMoveText(), btn -> {
            config.dojoForceAutoMove = !config.dojoForceAutoMove;
            btn.setMessage(forceMoveText());
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(discModeText(), btn -> {
            config.dojoDisciplineAutoHit = !config.dojoDisciplineAutoHit;
            btn.setMessage(discModeText());
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        // Row 5: Discipline FreeLook + Dojo HUD
        this.addRenderableWidget(Button.builder(toggleText("Disc FreeLk", config.dojoDisciplineFreeLook), btn -> {
            config.dojoDisciplineFreeLook = !config.dojoDisciplineFreeLook;
            if (!config.dojoDisciplineFreeLook && this.minecraft != null) {
                DojoDiscipline.reset(this.minecraft);
            }
            btn.setMessage(toggleText("Disc FreeLk", config.dojoDisciplineFreeLook));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("Dojo HUD", config.dojoHud), btn -> {
            config.dojoHud = !config.dojoHud;
            btn.setMessage(toggleText("Dojo HUD", config.dojoHud));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        // Row 6: Aim Speed + Discipline CPS
        this.addRenderableWidget(new ValueSlider(x, y, halfW, 20, 120.0, 720.0, 20.0, config.dojoAimSpeed,
                val -> val >= 700.0 ? "Aim: Instant" : String.format(Locale.ROOT, "Aim: %.0f°/s", val),
                val -> config.dojoAimSpeed = val));

        this.addRenderableWidget(new ValueSlider(x + halfW + 4, y, w - halfW - 4, 20, 4.0, 14.0, 0.5, config.dojoDisciplineCps,
                val -> String.format(Locale.ROOT, "Disc CPS: %.1f", val),
                val -> config.dojoDisciplineCps = val));
        y += step;

        // Row 7: Mastery Ping Offset + Control Lead Prediction
        this.addRenderableWidget(new ValueSlider(x, y, halfW, 20, 0.0, 350.0, 10.0, config.dojoMasteryPingMs,
                val -> String.format(Locale.ROOT, "Mast Ping: %.0fms", val),
                val -> config.dojoMasteryPingMs = (int) Math.round(val)));

        this.addRenderableWidget(new ValueSlider(x + halfW + 4, y, w - halfW - 4, 20, 0.0, 10.0, 0.25, config.dojoControlLeadTicks,
                val -> val <= 0.05 ? "Lead: Auto (Ping)" : String.format(Locale.ROOT, "Lead: %.2ft (%.0fms)", val, val * 50.0),
                val -> config.dojoControlLeadTicks = val));
        y += step;

        // Row 8: Trial Detect / Singleplayer Force-Test selector
        this.addRenderableWidget(Button.builder(forceModeText(), btn -> {
            config.dojoForceTrial = (config.dojoForceTrial + 1) % 6;
            btn.setMessage(forceModeText());
            config.save();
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
                "AUTO DOJO",
                panelX + PANEL_WIDTH / 2 + 10,
                panelY + 8,
                0xFFFFFFFF
        );

        String detected = AutoDojo.getDetectedTrial().displayName();
        String active = AutoDojo.getActiveTrial().displayName();
        graphics.centeredText(
                this.font,
                "Detected: §b" + detected + "  §7•  Active: §e" + active,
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

    private Component forceMoveText() {
        return Component.literal("Force Move: " + (config.dojoForceAutoMove ? "§aAuto" : "§eAim Only"));
    }

    private Component discModeText() {
        return Component.literal("Disc: " + (config.dojoDisciplineAutoHit ? "§aFull Auto" : "§eSwap Only"));
    }

    private Component forceModeText() {
        String label = switch (config.dojoForceTrial) {
            case 1 -> "§dForce Test: Force";
            case 2 -> "§dForce Test: Control";
            case 3 -> "§dForce Test: Mastery";
            case 4 -> "§dForce Test: Discipline";
            case 5 -> "§dForce Test: Swiftness";
            default -> "§bTrial Detect: Auto (Board+Chat)";
        };
        return Component.literal(label);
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
