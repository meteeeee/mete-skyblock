package com.holdattack.dojo;

import com.holdattack.HoldAttackConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Automatic solver for the Crimson Isle Dojo "Control" challenge.
 * Leads ahead of the Wither Skeleton using ping + velocity + jump-phase arc prediction,
 * with solid-block height clearance and wall-overshoot clamping.
 */
public final class DojoControl {
    private static final double SCAN_RADIUS = 26.0;
    private static final double MAX_LEAD_BLOCKS = 3.25;
    private static final double MIN_SPEED_SQ = 1e-4;

    private static WitherSkeleton currentSkeleton = null;
    private static Vec3 smoothedVel = Vec3.ZERO;
    private static long lastTickNs = 0L;
    private static double lastDist = 0.0;
    private static double lastLeadBlocks = 0.0;
    private static String jumpPhaseLabel = "GROUND";

    private DojoControl() {
    }

    public static void reset() {
        currentSkeleton = null;
        smoothedVel = Vec3.ZERO;
        lastTickNs = 0L;
        lastDist = 0.0;
        lastLeadBlocks = 0.0;
        jumpPhaseLabel = "GROUND";
    }

    public static String getHudStatus() {
        if (currentSkeleton == null) {
            return "§7Waiting for Wither Skeleton...";
        }
        return String.format(Locale.ROOT, "§aLocked §7(%.1fm • +%.2fb • %s)", lastDist, lastLeadBlocks, jumpPhaseLabel);
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        LocalPlayer player = client.player;
        ClientLevel level = client.level;
        if (player == null || level == null) {
            reset();
            return;
        }

        AABB searchBox = player.getBoundingBox().inflate(SCAN_RADIUS);
        List<WitherSkeleton> skeletons = level.getEntitiesOfClass(
                WitherSkeleton.class,
                searchBox,
                e -> e.isAlive() && !e.isRemoved()
                        && e.getItemBySlot(EquipmentSlot.HEAD).getItem() != Items.REDSTONE_BLOCK
        );

        WitherSkeleton best = skeletons.stream()
                .max(Comparator
                        .comparingInt(DojoControl::skeletonQuality)
                        .thenComparingDouble((WitherSkeleton e) -> -player.distanceToSqr(e)))
                .orElse(null);

        if (best == null) {
            reset();
            return;
        }

        lastTickNs = System.nanoTime();
        Vec3 rawVel = new Vec3(best.getX() - best.xo, best.getY() - best.yo, best.getZ() - best.zo);

        if (best != currentSkeleton || rawVel.lengthSqr() > 2.25) {
            currentSkeleton = best;
            smoothedVel = rawVel.lengthSqr() > 2.25 ? Vec3.ZERO : rawVel;
        } else {
            double dot = smoothedVel.x * rawVel.x + smoothedVel.z * rawVel.z;
            smoothedVel = (dot < 0.0)
                    ? rawVel
                    : smoothedVel.scale(0.35).add(rawVel.scale(0.65));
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

        double partialTick = (lastTickNs == 0L)
                ? 0.0
                : Math.min(1.0, (System.nanoTime() - lastTickNs) / 50_000_000.0);

        // Use live server ping if slider is at 0.0 (Auto), or the user's manual lead ticks + sub-tick interpolation
        double configuredLead = (cfg.dojoControlLeadTicks <= 0.05)
                ? (AutoDojo.getLivePingMs(client, 150) / 50.0)
                : cfg.dojoControlLeadTicks;
        double leadTicks = configuredLead + partialTick;
        double horizSpeed = Math.hypot(smoothedVel.x, smoothedVel.z);

        // Cap effective lookahead so ultra-fast directional swaps don't throw crosshair off target
        if (horizSpeed > 0.05) {
            double maxTicksForCap = Math.max(0.5, MAX_LEAD_BLOCKS / horizSpeed);
            leadTicks = Math.min(leadTicks, maxTicksForCap);
        }

        double leadX = smoothedVel.x * leadTicks;
        double leadZ = smoothedVel.z * leadTicks;
        double horizLead = Math.hypot(leadX, leadZ);

        if (horizLead > 0.25 && (smoothedVel.x * smoothedVel.x + smoothedVel.z * smoothedVel.z) > MIN_SPEED_SQ) {
            double clampedFactor = clampLeadAgainstWalls(level, currentSkeleton.getX(), currentSkeleton.getY() + currentSkeleton.getEyeHeight(), currentSkeleton.getZ(), leadX, leadZ);
            leadX *= clampedFactor;
            leadZ *= clampedFactor;
            horizLead = Math.hypot(leadX, leadZ);
        }
        lastLeadBlocks = horizLead;

        // Jump phase vertical compensation (from reference Control.soopyStylePingAimPos)
        double dyTick = currentSkeleton.getY() - currentSkeleton.yo;
        double vertOffset;
        if (dyTick > 0.04) {
            jumpPhaseLabel = "JUMP↑";
            vertOffset = Math.max(0.0, dyTick * 2.2);
        } else if (dyTick < -0.04) {
            jumpPhaseLabel = "JUMP↓";
            vertOffset = Math.min(0.0, dyTick * 2.8);
        } else {
            jumpPhaseLabel = "GROUND";
            vertOffset = dyTick * Math.min(leadTicks, 1.0) * 0.1;
        }
        vertOffset = Mth.clamp(vertOffset, -0.85, 0.95);

        double predX = currentSkeleton.getX() + leadX;
        double predY = currentSkeleton.getY() + currentSkeleton.getEyeHeight() + vertOffset;
        double predZ = currentSkeleton.getZ() + leadZ;

        // Step upward if the predicted aim point dips inside a non-air block
        for (int i = 0; i < 12; i++) {
            if (level.getBlockState(BlockPos.containing(predX, predY, predZ)).isAir()) {
                break;
            }
            predY += 0.2;
        }

        Vec3 eye = player.getEyePosition();
        double dx = predX - eye.x;
        double dy = predY - eye.y;
        double dz = predZ - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        if (horiz < 1e-4 && Math.abs(dy) < 1e-4) {
            return;
        }

        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float targetPitch = (float) Math.toDegrees(-Math.atan2(dy, horiz));

        AutoDojo.smoothAimWithGcd(client, player, targetYaw, targetPitch, Math.max(cfg.dojoAimSpeed, 360.0), dt, true);
    }

    private static int skeletonQuality(WitherSkeleton skeleton) {
        Item head = skeleton.getItemBySlot(EquipmentSlot.HEAD).getItem();
        if (head == Items.DIAMOND_BLOCK) return 3;
        if (head == Items.GOLD_BLOCK) return 2;
        if (head == Items.IRON_BLOCK) return 1;
        return 0;
    }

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
