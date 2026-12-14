package com.holdattack.mixin;

import com.holdattack.AutoCombat;
import com.holdattack.AutoMiner;
import com.holdattack.MinerFailsafe;
import com.holdattack.dojo.AutoDojo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(MouseHandler.class)
public class MouseHandlerMixin {
    @Redirect(
            method = "turnPlayer",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V")
    )
    private void holdattack$redirectMouseTurn(LocalPlayer player, double yRot, double xRot) {
        if (MinerFailsafe.isActive()) {
            if (MinerFailsafe.handleManualMouseMove(Minecraft.getInstance(), yRot, xRot)) {
                return;
            }
        }
        if (AutoMiner.isFreeLookActive()) {
            AutoMiner.turnFreeLook(yRot, xRot);
        } else if (AutoDojo.isFreeLookActive()) {
            AutoDojo.turnFreeLook(yRot, xRot);
        } else if (AutoCombat.isFreeLookActive()) {
            AutoCombat.turnFreeLook(yRot, xRot);
        } else {
            player.turn(yRot, xRot);
        }
    }
}
