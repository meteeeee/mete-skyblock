package com.holdattack;

import com.holdattack.mixin.MinecraftAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public final class AutoCombat {
    private static LivingEntity currentTarget = null;
    private static String currentTargetLabel = "";
    private static Vec3 currentAimPoint = null;
    private static boolean combatActiveThisTick = false;

    private static boolean freeLookActive = false;
    private static float freeLookYaw = 0.0f;
    private static float freeLookPitch = 0.0f;
    private static boolean movementFixEnabled = true;

    private static long lastFrameNs = 0L;
    private static long nextAttackMs = 0L;
    private static int hudTickCounter = 0;

    // Sub-GCD remainder accumulators so high-FPS monitors never stall smooth turns
    private static double yawRemainder = 0.0;
    private static double pitchRemainder = 0.0;

    private AutoCombat() {
    }

    public static boolean isFreeLookActive() {
        return freeLookActive;
    }

    public static float getFreeLookYaw() {
        return freeLookYaw;
    }

    public static float getFreeLookPitch() {
        return freeLookPitch;
    }

    public static boolean isActivelyControlling() {
        return combatActiveThisTick && currentTarget != null;
    }

    public static boolean shouldClearMissTime() {
        return combatActiveThisTick && currentTarget != null;
    }

    public static boolean shouldFixMovement() {
        return freeLookActive && movementFixEnabled;
    }

    public static void turnFreeLook(double dx, double dy) {
        freeLookYaw += (float) (dx * 0.15);
        freeLookPitch = Mth.clamp(freeLookPitch + (float) (dy * 0.15), -90.0f, 90.0f);
    }

    private static void updateFreeLookState(Minecraft client, HoldAttackConfig cfg, boolean active) {
        boolean wantFreeLook = active && cfg != null && cfg.combatFreeLook
                && !AutoMiner.isFreeLookActive()
                && client != null && client.player != null;
        movementFixEnabled = cfg != null && cfg.combatMovementFix;

        if (wantFreeLook && !freeLookActive) {
            freeLookYaw = client.player.getYRot();
            freeLookPitch = client.player.getXRot();
            freeLookActive = true;
        } else if (!wantFreeLook && freeLookActive) {
            freeLookActive = false;
            if (client != null && client.player != null) {
                client.player.setYRot(freeLookYaw);
                client.player.setXRot(freeLookPitch);
            }
        }
    }

    public static void resetState(Minecraft client) {
        updateFreeLookState(client, null, false);
        currentTarget = null;
        currentTargetLabel = "";
        currentAimPoint = null;
        combatActiveThisTick = false;
        nextAttackMs = 0L;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
    }

    private static boolean canRun(Minecraft client, HoldAttackConfig cfg) {
        if (cfg == null || !cfg.combatEnabled) {
            return false;
        }
        if (client.player == null || client.level == null || client.gameMode == null) {
            return false;
        }
        if (client.gui.screen() != null || client.gui.overlay() != null) {
            return false;
        }
        if (client.player.isUsingItem()) {
            return false;
        }
        if (AutoMiner.isActivelyMining() || AutoMiner.isFreeLookActive()) {
            return false;
        }
        if (cfg.combatHoldToActivate && !client.options.keyAttack.isDown()) {
            return false;
        }
        if (cfg.combatWeaponOnly) {
            ItemStack held = client.player.getMainHandItem();
            if (held.isEmpty() || (!held.typeHolder().is(ItemTags.SWORDS) && !held.typeHolder().is(ItemTags.AXES))) {
                return false;
            }
        }
        return true;
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        if (!canRun(client, cfg)) {
            resetState(client);
            hudTickCounter = 0;
            return;
        }

        combatActiveThisTick = true;
        updateFreeLookState(client, cfg, true);

        LocalPlayer player = client.player;
        Vec3 eyePos = player.getEyePosition();
        double range = cfg.combatRange;

        List<EntityScanner.ScannedMob> scanned = EntityScanner.scanNearby(
                client.level, player, range, false
        );

        EntityScanner.ScannedMob bestMob = null;
        Vec3 bestAim = null;
        double bestScore = Double.POSITIVE_INFINITY;

        for (EntityScanner.ScannedMob mob : scanned) {
            if (!EntityScanner.matchesCombatFilter(mob, cfg)) {
                continue;
            }
            LivingEntity entity = mob.entity();
            if (cfg.combatRequireLos && !player.hasLineOfSight(entity)) {
                continue;
            }

            Vec3 aimPoint = computeAimPoint(eyePos, entity.getBoundingBox());
            if (eyePos.distanceTo(aimPoint) > range) {
                continue;
            }

            double angle = computeAngleFromCamera(player, eyePos, aimPoint);
            boolean isCurrent = entity == currentTarget;
            if (cfg.combatFov < 360) {
                double maxHalfFov = cfg.combatFov * 0.5 + (isCurrent ? 15.0 : 0.0);
                if (angle > maxHalfFov) {
                    continue;
                }
            }

            // Slight hysteresis keeps lock steady on the active target until dead/out of range
            double hysteresis = isCurrent ? -1.0 : 0.0;
            double score = hysteresis + mob.distance() + angle * 0.025;
            if (score < bestScore) {
                bestScore = score;
                bestMob = mob;
                bestAim = aimPoint;
            }
        }

        if (bestMob != null) {
            currentTarget = bestMob.entity();
            currentTargetLabel = bestMob.rawDisplayName();
            currentAimPoint = bestAim;
        } else {
            currentTarget = null;
            currentTargetLabel = "";
            currentAimPoint = null;
        }

        if (cfg.combatHud && ++hudTickCounter >= 10) {
            hudTickCounter = 0;
            String status = (currentTarget != null)
                    ? "§aTargeting §e" + currentTargetLabel
                    : "§7Scanning...";
            player.sendOverlayMessage(Component.literal("§dAuto-Combat §7• " + status));
        }
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg) {
        long nowNs = System.nanoTime();
        float dt = (lastFrameNs == 0L) ? 0.016f : Math.min(0.1f, (nowNs - lastFrameNs) / 1_000_000_000.0f);
        lastFrameNs = nowNs;

        if (!canRun(client, cfg)) {
            resetState(client);
            return;
        }

        updateFreeLookState(client, cfg, true);
        LocalPlayer player = client.player;

        // Refresh live aim point every frame so tracking stays tight on moving mobs
        if (currentTarget != null) {
            if (!currentTarget.isAlive() || currentTarget.isRemoved()) {
                currentTarget = null;
                currentAimPoint = null;
            } else {
                Vec3 eye = player.getEyePosition();
                Vec3 liveAim = computeAimPoint(eye, currentTarget.getBoundingBox());
                if (eye.distanceTo(liveAim) > cfg.combatRange + 0.25) {
                    currentTarget = null;
                    currentAimPoint = null;
                } else {
                    currentAimPoint = liveAim;
                }
            }
        }

        float desiredYaw;
        float desiredPitch;

        if (currentTarget != null && currentAimPoint != null) {
            Vec3 eye = player.getEyePosition();
            double dx = currentAimPoint.x - eye.x;
            double dy = currentAimPoint.y - eye.y;
            double dz = currentAimPoint.z - eye.z;
            double horiz = Math.sqrt(dx * dx + dz * dz);

            desiredYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            desiredPitch = (float) Math.toDegrees(-Math.atan2(dy, horiz));
        } else if (freeLookActive) {
            // Smoothly re-align player body with FreeLook camera when idle
            desiredYaw = freeLookYaw;
            desiredPitch = freeLookPitch;
        } else {
            return;
        }

        applySmoothRotationWithGcd(client, player, desiredYaw, desiredPitch, cfg.combatAimSpeed, dt);

        if (freeLookActive) {
            player.yBob = player.yBobO = player.getYRot();
            player.xBob = player.xBobO = player.getXRot();
        }

        if (currentTarget == null) {
            return;
        }

        ((MinecraftAccessor) client).invokePick(1.0f);
        ((MinecraftAccessor) client).setMissTime(0);

        if (client.hitResult instanceof EntityHitResult ehr
                && client.hitResult.getType() == HitResult.Type.ENTITY) {
            Entity hitEntity = ehr.getEntity();
            if (hitEntity == currentTarget) {
                tryAttack(client, cfg);
            }
        }
    }

    private static void tryAttack(Minecraft client, HoldAttackConfig cfg) {
        if (cfg.combatRespectCooldown && client.player.getAttackStrengthScale(0.0f) < 1.0f) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < nextAttackMs) {
            return;
        }

        ((MinecraftAccessor) client).setMissTime(0);
        ((MinecraftAccessor) client).invokeStartAttack();

        double baseCps = Math.max(1.0, cfg.combatCps);
        double jitter = ThreadLocalRandom.current().nextDouble(0.85, 1.15);
        long delayMs = Math.max(45L, Math.round(1000.0 / (baseCps * jitter)));
        nextAttackMs = now + delayMs;
    }

    private static void applySmoothRotationWithGcd(
            Minecraft client,
            LocalPlayer player,
            float targetYaw,
            float targetPitch,
            double speedDegPerSec,
            float dt
    ) {
        float dYaw = Mth.wrapDegrees(targetYaw - player.getYRot());
        float dPitch = Mth.clamp(targetPitch, -90.0f, 90.0f) - player.getXRot();
        double distDeg = Math.hypot(dYaw, dPitch);
        if (distDeg < 1e-4) {
            yawRemainder = 0.0;
            pitchRemainder = 0.0;
            return;
        }

        double stepYaw;
        double stepPitch;
        double maxStep = speedDegPerSec * dt;

        if (distDeg <= maxStep || speedDegPerSec >= 700.0) {
            stepYaw = dYaw;
            stepPitch = dPitch;
        } else {
            double scale = maxStep / distDeg;
            stepYaw = dYaw * scale;
            stepPitch = dPitch * scale;
        }

        // Quantize to vanilla mouse-sensitivity GCD so rotations match genuine mouse counts
        double sens = client.options.sensitivity().get();
        double f = sens * 0.6 + 0.2;
        double gcd = f * f * f * 1.2;

        if (gcd > 1e-6) {
            double totalYaw = stepYaw + yawRemainder;
            double totalPitch = stepPitch + pitchRemainder;

            double qYaw = Math.round(totalYaw / gcd) * gcd;
            double qPitch = Math.round(totalPitch / gcd) * gcd;

            yawRemainder = totalYaw - qYaw;
            pitchRemainder = totalPitch - qPitch;

            stepYaw = qYaw;
            stepPitch = qPitch;
        }

        player.setYRot(player.getYRot() + (float) stepYaw);
        player.setXRot(Mth.clamp(player.getXRot() + (float) stepPitch, -90.0f, 90.0f));
    }

    private static Vec3 computeAimPoint(Vec3 eyePos, AABB box) {
        // Aim at closest point inside a slightly inset core of the hitbox (keeps aim reliably inside box)
        double insetX = Math.min(0.15, (box.maxX - box.minX) * 0.25);
        double insetZ = Math.min(0.15, (box.maxZ - box.minZ) * 0.25);
        double insetY = Math.min(0.20, (box.maxY - box.minY) * 0.20);

        double x = Mth.clamp(eyePos.x, box.minX + insetX, box.maxX - insetX);
        double y = Mth.clamp(eyePos.y, box.minY + insetY, box.maxY - insetY);
        double z = Mth.clamp(eyePos.z, box.minZ + insetZ, box.maxZ - insetZ);
        return new Vec3(x, y, z);
    }

    private static double computeAngleFromCamera(LocalPlayer player, Vec3 eyePos, Vec3 target) {
        double dx = target.x - eyePos.x;
        double dy = target.y - eyePos.y;
        double dz = target.z - eyePos.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float targetPitch = (float) Math.toDegrees(-Math.atan2(dy, horiz));
        float refYaw = freeLookActive ? freeLookYaw : player.getYRot();
        float refPitch = freeLookActive ? freeLookPitch : player.getXRot();
        float dYaw = Mth.wrapDegrees(targetYaw - refYaw);
        float dPitch = targetPitch - refPitch;
        return Math.hypot(dYaw, dPitch);
    }
}
