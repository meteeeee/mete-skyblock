package com.holdattack.dojo;

import com.holdattack.HoldAttackConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Automatic solver for the Crimson Isle Dojo "Control" challenge.
 * Leads ahead of the Wither Skeleton to compensate for Hypixel ping + client entity interpolation,
 * with sub-tick frame smoothing, instant reversal detection, and wall-overshoot clamping.
 */
public final class DojoControl {
    private static final double SCAN_RADIUS = 26.0;
    private static final double MAX_LEAD_BLOCKS = 2.6;
    private static final double MIN_SPEED_SQ = 1e-4;

    private static WitherSkeleton currentSkeleton = null;
    private static Vec3 lastTickPos = null;
    private static Vec3 smoothedVel = Vec3.ZERO;
    private static long lastTickNs = 0L;
    private static double lastDist = 0.0;
    private static double lastLeadBlocks = 0.0;

    private DojoControl() {
    }

    public static void reset() {
        currentSkeleton = null;
        lastTickPos = null;
        smoothedVel = Vec3.ZERO;
        lastTickNs = 0L;
        lastDist = 0.0;
        lastLeadBlocks = 0.0;
    }

    public static String getHudStatus() {
        if (currentSkeleton == null) {
            return "§7Waiting for Wither Skeleton...";
        }
        return String.format(Locale.ROOT, "§aLocked §7(%.1fm • +%.2fb lead)", lastDist, lastLeadBlocks);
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
        lastTickNs = System.nanoTime();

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
                // If the Wither Skeleton sharply changes or reverses direction, snap velocity immediately
                double dot = smoothedVel.x * rawVel.x + smoothedVel.z * rawVel.z;
                if (dot < 0.0) {
                    smoothedVel = rawVel;
                } else {
                    smoothedVel = smoothedVel.scale(0.35).add(rawVel.scale(0.65));
                }
            }
            lastTickPos = nowPos;
        }

        lastDist = player.distanceTo(best);
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg, float dt) {
        LocalPlayer player = client.player;
        ClientLevel level = client.level;
        if (player == null || level == null
                || currentSkeleton == null || !currentSkeleton.isAlive() || currentSkeleton.isRemoved()) {
            return;
        }

        // Sub-tick fractional progress since last 20 TPS tick for buttery continuous tracking
        double partialTick = (lastTickNs == 0L)
                ? 0.0
                : Math.min(1.0, (System.nanoTime() - lastTickNs) / 50_000_000.0);

        double totalLeadTicks = cfg.dojoControlLeadTicks + partialTick;
        Vec3 basePos = currentSkeleton.position();
        double aimY = basePos.y + currentSkeleton.getBbHeight() * 0.72;

        double leadX = smoothedVel.x * totalLeadTicks;
        double leadZ = smoothedVel.z * totalLeadTicks;
        double leadY = smoothedVel.y * totalLeadTicks * 0.4;

        // Clamp horizontal lead to keep aim inside realistic arena bounds
        double horizLead = Math.hypot(leadX, leadZ);
        if (horizLead > MAX_LEAD_BLOCKS && horizLead > 1e-4) {
            double scale = MAX_LEAD_BLOCKS / horizLead;
            leadX *= scale;
            leadZ *= scale;
            horizLead = MAX_LEAD_BLOCKS;
        }

        // Pull lead back if it would project past a solid arena wall
        if (horizLead > 0.25 && (smoothedVel.x * smoothedVel.x + smoothedVel.z * smoothedVel.z) > MIN_SPEED_SQ) {
            double clampedFactor = clampLeadAgainstWalls(level, basePos.x, aimY, basePos.z, leadX, leadZ);
            leadX *= clampedFactor;
            leadZ *= clampedFactor;
            horizLead = Math.hypot(leadX, leadZ);
        }

        lastLeadBlocks = horizLead;

        Vec3 predicted = new Vec3(
                basePos.x + leadX,
                aimY + leadY,
                basePos.z + leadZ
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

    /**
     * Steps along the horizontal lead ray and stops before any solid block so turning near a wall never overshoots.
     */
    private static double clampLeadAgainstWalls(ClientLevel level, double startX, double y, double startZ,
                                                double dx, double dz) {
        final int steps = 6;
        for (int i = 1; i <= steps; i++) {
            double f = (double) i / steps;
            BlockPos checkPos = BlockPos.containing(startX + dx * f, y, startZ + dz * f);
            if (!level.getBlockState(checkPos).getCollisionShape(level, checkPos).isEmpty()) {
                return Math.max(0.0, (double) (i - 1) / steps);
            }
        }
        return 1.0;
    }
}
