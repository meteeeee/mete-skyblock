package com.holdattack;

import com.holdattack.dojo.AutoDojo;
import com.metes.autoexperiments.config.Config;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Renders an adjustable module status list on screen via HudMixin
 * without overwriting Hypixel SkyBlock's action bar.
 */
public final class StatusHud {
    public record HudLine(String text, int accentColor) {
    }

    public record HudBounds(int x, int y, int width, int height) {
    }

    private static String toastText = null;
    private static int toastColor = 0xFF5865F2;
    private static long toastUntilMs = 0L;

    private StatusHud() {
    }

    public static void register() {
        // Rendered via HudMixin#holdattack$renderStatusHud directly on Hud#extractRenderState TAIL.
    }

    /**
     * Shows a temporary notification banner inside StatusHud without touching the vanilla action bar.
     */
    public static void pushToast(String text, int accentColor, long durationMs) {
        if (text == null || text.isBlank()) {
            return;
        }
        toastText = text;
        toastColor = accentColor;
        toastUntilMs = System.currentTimeMillis() + Math.max(500L, durationMs);
    }

    public static void render(Minecraft client, GuiGraphicsExtractor graphics) {
        if (client == null || client.player == null || client.level == null) {
            return;
        }
        if ((client.gui.hud != null && client.gui.hud.isHidden())
                || (client.debugEntries != null && client.debugEntries.isOverlayVisible())) {
            return;
        }
        if (client.gui.screen() instanceof HudEditorScreen) {
            return;
        }
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg == null || !cfg.hudEnabled) {
            return;
        }
        graphics.nextStratum();
        renderBox(client, graphics, cfg, false);
    }

    public static HudBounds renderBox(Minecraft client, GuiGraphicsExtractor graphics, HoldAttackConfig cfg,
                                      boolean forcePreview) {
        if (client == null || cfg == null) {
            return new HudBounds(6, 6, 120, 14);
        }
        List<HudLine> lines = buildLines(cfg, forcePreview);
        if (lines.isEmpty()) {
            return null;
        }

        int maxTextW = 0;
        for (HudLine line : lines) {
            maxTextW = Math.max(maxTextW, client.font.width(line.text()));
        }

        int boxW = maxTextW + 10;
        int rowStep = 14;
        int boxH = lines.size() * rowStep - 1;

        int screenW = Math.max(1, graphics.guiWidth());
        int screenH = Math.max(1, graphics.guiHeight());

        int maxX = Math.max(4, screenW - boxW - 4);
        int maxY = Math.max(4, screenH - boxH - 4);
        int boxX = Math.max(4, Math.min(maxX, (int) Math.round(cfg.hudXFrac * Math.max(0, screenW - boxW))));
        int boxY = Math.max(4, Math.min(maxY, (int) Math.round(cfg.hudYFrac * Math.max(0, screenH - boxH))));

        boolean rightAlign = cfg.hudXFrac > 0.5;
        int y = boxY;
        for (HudLine line : lines) {
            int pillW = client.font.width(line.text()) + 10;
            int pillX = rightAlign ? (boxX + boxW - pillW) : boxX;
            graphics.fill(pillX, y, pillX + pillW, y + 13, 0xB814161D);
            if (rightAlign) {
                graphics.fill(pillX + pillW - 2, y, pillX + pillW, y + 13, line.accentColor());
            } else {
                graphics.fill(pillX, y, pillX + 2, y + 13, line.accentColor());
            }
            graphics.text(client.font, line.text(), pillX + 5, y + 3, 0xFFFFFFFF, true);
            y += rowStep;
        }

        return new HudBounds(boxX, boxY, boxW, boxH);
    }

    public static List<HudLine> buildLines(HoldAttackConfig cfg, boolean forcePreview) {
        List<HudLine> lines = new ArrayList<>();

        String failsafe = MinerFailsafe.getHudStatus();
        if (failsafe != null) {
            lines.add(new HudLine(failsafe, 0xFFFF5555));
        }

        if (toastText != null && System.currentTimeMillis() < toastUntilMs) {
            lines.add(new HudLine(toastText, toastColor));
        }

        if (cfg.enabled) {
            String cps = String.format(Locale.ROOT, "%.0f-%.0f", cfg.minCps, cfg.maxCps);
            lines.add(new HudLine("§fClicker: §aON §7(" + cps + ")", 0xFF55FF55));
        } else if (cfg.hudShowAllModules) {
            lines.add(new HudLine("§7Clicker: §cOFF", 0xFF4B5266));
        }

        if (cfg.minerEnabled && cfg.minerHud) {
            lines.add(new HudLine("§fMiner: §aON §7• " + AutoMiner.getShortDetail(cfg), 0xFF55FFFF));
        } else if (cfg.minerHud && cfg.hudShowAllModules) {
            lines.add(new HudLine("§7Miner: §cOFF", 0xFF4B5266));
        }

        if (cfg.combatEnabled && cfg.combatHud) {
            lines.add(new HudLine("§fCombat: §aON §7• " + AutoCombat.getShortDetail(cfg), 0xFFFF55FF));
        } else if (cfg.combatHud && cfg.hudShowAllModules) {
            lines.add(new HudLine("§7Combat: §cOFF", 0xFF4B5266));
        }

        if (cfg.dojoEnabled && cfg.dojoHud) {
            lines.add(new HudLine("§fDojo: §aON §7• " + AutoDojo.getShortDetail(cfg), 0xFFFFAA00));
        } else if (cfg.dojoHud && cfg.hudShowAllModules) {
            lines.add(new HudLine("§7Dojo: §cOFF", 0xFF4B5266));
        }

        if (Config.INSTANCE.getAutoExperiments()) {
            lines.add(new HudLine("§fExperiments: §aON", 0xFF5865F2));
        } else if (cfg.hudShowAllModules) {
            lines.add(new HudLine("§7Experiments: §cOFF", 0xFF4B5266));
        }

        if (lines.isEmpty() && forcePreview) {
            lines.add(new HudLine("§bMete HUD §7(No active modules)", 0xFF5865F2));
        }

        return lines;
    }
}
