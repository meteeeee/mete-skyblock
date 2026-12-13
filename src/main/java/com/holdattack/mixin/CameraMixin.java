package com.holdattack.mixin;

import com.holdattack.AutoMiner;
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
        if (AutoMiner.isFreeLookActive() && entity == Minecraft.getInstance().player) {
            return AutoMiner.getFreeLookYaw();
        }
        return entity.getViewYRot(partialTick);
    }

    @Redirect(
            method = "alignWithEntity",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getViewXRot(F)F")
    )
    private float holdattack$redirectViewXRot(Entity entity, float partialTick) {
        if (AutoMiner.isFreeLookActive() && entity == Minecraft.getInstance().player) {
            return AutoMiner.getFreeLookPitch();
        }
        return entity.getViewXRot(partialTick);
    }
}
