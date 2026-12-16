package com.holdattack.mixin;

import com.holdattack.AutoCombat;
import com.holdattack.AutoMiner;
import com.holdattack.dojo.AutoDojo;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Camera.class)
public class CameraMixin {
    @Redirect(
            method = "alignWithEntity",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getViewYRot(F)F")
    )
    private float holdattack$redirectViewYRot(Entity entity, float partialTick) {
        if (entity == Minecraft.getInstance().player) {
            if (AutoMiner.isFreeLookActive()) {
                return AutoMiner.getFreeLookYaw();
            }
            if (AutoDojo.isFreeLookActive()) {
                return AutoDojo.getFreeLookYaw();
            }
            if (AutoCombat.isFreeLookActive()) {
                return AutoCombat.getFreeLookYaw();
            }
        }
        return entity.getViewYRot(partialTick);
    }

    @Redirect(
            method = "alignWithEntity",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getViewXRot(F)F")
    )
    private float holdattack$redirectViewXRot(Entity entity, float partialTick) {
        if (entity == Minecraft.getInstance().player) {
            if (AutoMiner.isFreeLookActive()) {
                return AutoMiner.getFreeLookPitch();
            }
            if (AutoDojo.isFreeLookActive()) {
                return AutoDojo.getFreeLookPitch();
            }
            if (AutoCombat.isFreeLookActive()) {
                return AutoCombat.getFreeLookPitch();
            }
        }
        return entity.getViewXRot(partialTick);
    }
}
