package com.holdattack.mixin;

import com.holdattack.AutoCombat;
import com.holdattack.AutoMiner;
import com.holdattack.dojo.AutoDojo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardInput.class)
public abstract class KeyboardInputMixin extends ClientInput {
    private static final double SECTOR_THRESHOLD = 0.3826834323650898; // sin(22.5 deg)

    @Inject(method = "tick", at = @At("TAIL"))
    private void holdattack$applyFreeLookMovementFix(CallbackInfo ci) {
        AutoDojo.observeRawSneak(this.keyPresses.shift());

        // 1. Auto-Dojo movement override (Force / Swiftness when ON and in trial)
        if (AutoDojo.hasMovementOverride()) {
            AutoDojo.MoveOverride ov = AutoDojo.getMoveOverride();
            this.keyPresses = new Input(
                    ov.forward(),
                    ov.backward(),
                    ov.left(),
                    ov.right(),
                    ov.jump(),
                    ov.sneak(),
                    ov.sprint()
            );
            float ovLeft = (ov.left() ? 1.0f : 0.0f) - (ov.right() ? 1.0f : 0.0f);
            float ovForward = (ov.forward() ? 1.0f : 0.0f) - (ov.backward() ? 1.0f : 0.0f);
            this.moveVector = (ovLeft == 0.0f && ovForward == 0.0f)
                    ? Vec2.ZERO
                    : new Vec2(ovLeft, ovForward).normalized();
            return;
        }

        // 2. Discrete WASD movement fix for FreeLook (Miner / Dojo Discipline / Combat)
        boolean fixMiner = AutoMiner.shouldFixMovement();
        boolean fixDojo = !fixMiner && AutoDojo.shouldFixMovement();
        boolean fixCombat = !fixMiner && !fixDojo && AutoCombat.shouldFixMovement();
        if (!fixMiner && !fixDojo && !fixCombat) {
            return;
        }

        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }

        Input orig = this.keyPresses;
        float forward = (orig.forward() ? 1.0f : 0.0f) - (orig.backward() ? 1.0f : 0.0f);
        float left = (orig.left() ? 1.0f : 0.0f) - (orig.right() ? 1.0f : 0.0f);
        if (forward == 0.0f && left == 0.0f) {
            return;
        }

        float len = (float) Math.hypot(left, forward);
        double nx = left / len;
        double nz = forward / len;

        float freeLookYaw = fixMiner
                ? AutoMiner.getFreeLookYaw()
                : (fixDojo ? AutoDojo.getFreeLookYaw() : AutoCombat.getFreeLookYaw());

        // Rotate raw camera-relative WASD vector into the player's actual aim yaw
        double rad = Math.toRadians(freeLookYaw - player.getYRot());
        double cos = Math.cos(rad);
        double sin = Math.sin(rad);

        double rotLeft = nx * cos - nz * sin;
        double rotForward = nx * sin + nz * cos;

        boolean newForward = rotForward > SECTOR_THRESHOLD;
        boolean newBackward = rotForward < -SECTOR_THRESHOLD;
        boolean newLeft = rotLeft > SECTOR_THRESHOLD;
        boolean newRight = rotLeft < -SECTOR_THRESHOLD;

        this.keyPresses = new Input(
                newForward,
                newBackward,
                newLeft,
                newRight,
                orig.jump(),
                orig.shift(),
                orig.sprint() && newForward
        );

        float newLeftImpulse = (newLeft ? 1.0f : 0.0f) - (newRight ? 1.0f : 0.0f);
        float newForwardImpulse = (newForward ? 1.0f : 0.0f) - (newBackward ? 1.0f : 0.0f);
        this.moveVector = new Vec2(newLeftImpulse, newForwardImpulse).normalized();
    }
}
