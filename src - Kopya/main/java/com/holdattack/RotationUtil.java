package com.holdattack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * Shared GCD-quantized smooth camera rotation helpers used by AutoMiner, AutoCombat, AutoDojo, and MinerFailsafe.
 */
public final class RotationUtil {
    public static final class GcdState {
        private double yawRemainder = 0.0;
        private double pitchRemainder = 0.0;

        public void reset() {
            this.yawRemainder = 0.0;
            this.pitchRemainder = 0.0;
        }
    }

    private RotationUtil() {
    }

    public static void applySmoothRotationWithGcd(
            Minecraft client,
            LocalPlayer player,
            float targetYaw,
            float targetPitch,
            double speedDegPerSec,
            float dt,
            boolean allowInstant,
            GcdState state
    ) {
        if (client == null || player == null) {
            return;
        }
        float dYaw = Mth.wrapDegrees(targetYaw - player.getYRot());
        float dPitch = Mth.clamp(targetPitch, -90.0f, 90.0f) - player.getXRot();
        double distDeg = Math.hypot(dYaw, dPitch);
        if (distDeg < 1e-4) {
            if (state != null) {
                state.reset();
            }
            return;
        }

        double stepYaw;
        double stepPitch;
        double maxStep = speedDegPerSec * dt;

        if (distDeg <= maxStep || (allowInstant && speedDegPerSec >= 700.0)) {
            stepYaw = dYaw;
            stepPitch = dPitch;
        } else {
            double scale = maxStep / distDeg;
            stepYaw = dYaw * scale;
            stepPitch = dPitch * scale;
        }

        applyGcdDelta(client, player, stepYaw, stepPitch, state);
    }

    public static void applyGcdDelta(
            Minecraft client,
            LocalPlayer player,
            double stepYaw,
            double stepPitch,
            GcdState state
    ) {
        if (client == null || player == null) {
            return;
        }
        double sens = client.options.sensitivity().get();
        double f = sens * 0.6 + 0.2;
        double gcd = f * f * f * 1.2;

        if (gcd > 1e-6) {
            double remYaw = (state != null) ? state.yawRemainder : 0.0;
            double remPitch = (state != null) ? state.pitchRemainder : 0.0;

            double totalYaw = stepYaw + remYaw;
            double totalPitch = stepPitch + remPitch;

            double qYaw = Math.round(totalYaw / gcd) * gcd;
            double qPitch = Math.round(totalPitch / gcd) * gcd;

            if (state != null) {
                state.yawRemainder = totalYaw - qYaw;
                state.pitchRemainder = totalPitch - qPitch;
            }

            stepYaw = qYaw;
            stepPitch = qPitch;
        }

        player.setYRot(player.getYRot() + (float) stepYaw);
        player.setXRot(Mth.clamp(player.getXRot() + (float) stepPitch, -90.0f, 90.0f));
    }
}
