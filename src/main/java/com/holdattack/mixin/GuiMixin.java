package com.holdattack.mixin;

import com.holdattack.storage.StorageManager;
import com.holdattack.storage.StorageOverviewScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Keeps a transitional StorageOverviewScreen open when Hypixel closes the previous
 * backpack/EC container right before opening the next one, preventing vanilla's
 * setScreen(null) -> grabMouse() -> releaseMouse() SDL cursor snap & freeze.
 */
@Mixin(Gui.class)
public class GuiMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private Screen holdattack$bridgeStorageNavigation(Screen screen) {
        if (screen == null && StorageManager.shouldBridgeClose(this.minecraft)) {
            return new StorageOverviewScreen(null, true);
        }
        return screen;
    }
}
