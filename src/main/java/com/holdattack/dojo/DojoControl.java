package com.holdattack.dojo;

import com.holdattack.HoldAttackConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Automatic solver for the Crimson Isle Dojo "Control" challenge.
 * Smoothly tracks the arena Wither Skeleton with EMA velocity lead prediction + GCD turns.
 */
public final class DojoControl {
    private static final double SCAN_RADIUS = 26.0;

    private static WitherSkeleton currentSkeleton = null;
    private static Vec3 lastTickPos = null;
    private static Vec3 smoothedVel = Vec3.ZERO;
    private static double lastDist = 0.0;

    private DojoControl() {
    }

    public static void reset() {
        currentSkeleton = null;
        lastTickPos = null;
        smoothedVel = Vec3.ZERO;
        lastDist = 0.0;
    }

    public static String getHudStatus() {
        if (currentSkeleton == null) {
            return "§7Waiting for Wither Skeleton...";
        }
        return String.format(Locale.ROOT, "§aLocked §7(%.1fm)", lastDist);
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            reset();
            return;
        }

        AABB searchBox = player.getBoundingBox().inflate(SCAN_RADIUS);
        List<WitherSkeleton> skeletons = client.level.getEntitiesOfClass(
                WitherSkeleton.class,
                searchBox,
                e -> e.isAlive() && !e.isRemoved()
        );

        WitherSkeleton best = skeletons.stream()
                .min(Comparator.comparingDouble(player::distanceToSqr))
                .orElse(null);

        if (best == null) {
            reset();
            return;
        }

        Vec3 nowPos = best.position();
        if (best != currentSkeleton || lastTickPos == null) {
            currentSkeleton = best;
            lastTickPos = nowPos;
            smoothedVel = Vec3.ZERO;
        } else {
            Vec3 rawVel = nowPos.subtract(lastTickPos);
            // Ignore sudden teleports/resets (>1.5 blocks/tick)
            if (rawVel.lengthSqr() > 2.25) {
                smoothedVel = Vec3.ZERO;
            } else {
                // Smooth EMA velocity so minor server jitter doesn't cause aim wobble
                smoothedVel = smoothedVel.scale(0.45).add(rawVel.scale(0.55));
            }
            lastTickPos = nowPos;
        }

        lastDist = player.distanceTo(best);
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg, float dt) {
        LocalPlayer player = client.player;
        if (player == null || currentSkeleton == null || !currentSkeleton.isAlive() || currentSkeleton.isRemoved()) {
            return;
        }

        // Predict slightly ahead by configurable lead ticks to compensate for movement + Hypixel ping
        double leadTicks = cfg.dojoControlLeadTicks;
        Vec3 basePos = currentSkeleton.position();
        double aimY = basePos.y + currentSkeleton.getBbHeight() * 0.72;
        Vec3 predicted = new Vec3(
                basePos.x + smoothedVel.x * leadTicks,
                aimY + smoothedVel.y * leadTicks * 0.5,
                basePos.z + smoothedVel.z * leadTicks
        );

        Vec3 eye = player.getEyePosition();
        double dx = predicted.x - eye.x;
        double dy = predicted.y - eye.y;
        double dz = predicted.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz < 1e-4 && Math.abs(dy) < 1e-4) {
            return;
        }

        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float targetPitch = (float) Math.toDegrees(-Math.atan2(dy, horiz));

        AutoDojo.smoothAimWithGcd(client, player, targetYaw, targetPitch, cfg.dojoAimSpeed, dt, true);
    }
}
