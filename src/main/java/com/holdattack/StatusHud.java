package com.holdattack;

import com.holdattack.dojo.AutoDojo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Renders non-intrusive top-left status pills so active modules don't overwrite Hypixel SkyBlock's action bar.
 */
public final class StatusHud {
    private StatusHud() {
    }

    public static void render(Minecraft client, GuiGraphicsExtractor graphics) {
        if (client == null || client.player == null || client.level == null) {
            return;
        }
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg == null) {
            return;
        }

        int x = 6;
        int y = 6;

        y = drawLine(client, graphics, x, y, MinerFailsafe.getHudStatus(), 0xFFFF5555);
        y = drawLine(client, graphics, x, y, AutoMiner.getHudStatus(cfg), 0xFF55FFFF);
        y = drawLine(client, graphics, x, y, AutoDojo.getHudStatus(cfg), 0xFFFFAA00);
        drawLine(client, graphics, x, y, AutoCombat.getHudStatus(cfg), 0xFFFF55FF);
    }

    private static int drawLine(Minecraft client, GuiGraphicsExtractor graphics, int x, int y,
                                String text, int accentColor) {
        if (text == null || text.isEmpty()) {
            return y;
        }
        int textW = client.font.width(text);
        graphics.fill(x, y, x + textW + 10, y + 13, 0xAA14161D);
        graphics.fill(x, y, x + 2, y + 13, accentColor);
        graphics.text(client.font, text, x + 5, y + 3, 0xFFFFFFFF, true);
        return y + 15;
    }
}
