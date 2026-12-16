package com.metes.autoexperiments.config;

import com.metes.autoexperiments.util.ItemUtils;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Registers and handles keybinds for opening the Config GUI (J) and toggling the solver (K).
 */
public class KeybindHandler {
    public static final KeybindHandler INSTANCE = new KeybindHandler();

    private KeyMapping openGuiKey;
    private KeyMapping toggleKey;

    public void registerKeybinds() {
        openGuiKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autoexperiments.config",
                InputConstants.KEY_J,
                KeyMapping.Category.GAMEPLAY
        ));

        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.autoexperiments.toggle",
                InputConstants.KEY_K,
                KeyMapping.Category.GAMEPLAY
        ));
    }

    public void onTick(Minecraft client) {
        if (openGuiKey != null) {
            while (openGuiKey.consumeClick()) {
                if (client.gui.screen() == null && client.gui.overlay() == null) {
                    client.gui.setScreen(new ConfigGui());
                }
            }
        }

        if (toggleKey != null) {
            while (toggleKey.consumeClick()) {
                Config.INSTANCE.toggleAutoExperiments();
                String status = Config.INSTANCE.getAutoExperiments() ? "§aEnabled" : "§cDisabled";
                ItemUtils.sendChat("§6[AutoExperiments] §fSolver: " + status);
            }
        }
    }
}
