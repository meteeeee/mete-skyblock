package com.holdattack;

import com.holdattack.dojo.AutoDojo;
import com.holdattack.mixin.MinecraftAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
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
    private static final double RETURN_ALIGN_EPSILON_DEG = 0.6;

    private static LivingEntity currentTarget = null;
    private static String currentTargetLabel = "";
    private static Vec3 currentAimPoint = null;
    private static boolean combatActiveThisTick = false;

    private static boolean freeLookActive = false;
    private static boolean returningToCamera = false;
    private static float freeLookYaw = 0.0f;
    private static float freeLookPitch = 0.0f;
    private static boolean movementFixEnabled = true;

    private static long lastFrameNs = 0L;
    private static long nextAttackMs = 0L;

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

    private static void engageFreeLook(Minecraft client, HoldAttackConfig cfg) {
        if (cfg == null || !cfg.combatFreeLook || AutoMiner.isFreeLookActive()
                || client == null || client.player == null) {
            return;
        }
        movementFixEnabled = cfg.combatMovementFix;
        if (!freeLookActive) {
            freeLookYaw = client.player.getYRot();
            freeLookPitch = client.player.getXRot();
            freeLookActive = true;
        }
        returningToCamera = false;
    }

    private static void beginSmoothReturn() {
        currentTarget = null;
        currentTargetLabel = "";
        currentAimPoint = null;
        nextAttackMs = 0L;
        if (freeLookActive) {
            returningToCamera = true;
        }
    }

    /**
     * Soft stop: clears combat lock and rotates head back to the FreeLook camera
     * at the configured combatReturnSpeed.
     */
    public static String getHudStatus(HoldAttackConfig cfg) {
        if (cfg == null || !cfg.combatEnabled || !cfg.combatHud || !combatActiveThisTick) {
            return null;
        }
        return "§dAuto-Combat §7• " + getShortDetail(cfg);
    }

    public static String getShortDetail(HoldAttackConfig cfg) {
        if (currentTarget != null && !currentTargetLabel.isEmpty()) {
            String name = currentTargetLabel.length() > 18
                    ? currentTargetLabel.substring(0, 16) + ".."
                    : currentTargetLabel;
            return "§a" + name;
        }
        if (cfg != null && cfg.combatHoldToActivate && !combatActiveThisTick) {
            return "§eHold LMB";
        }
        return "§7Scanning";
    }

    public static void softStop(Minecraft client) {
        combatActiveThisTick = false;
        if (client == null || client.player == null || client.level == null
                || client.gui.screen() != null || client.gui.overlay() != null) {
            resetState(client);
            return;
        }
        beginSmoothReturn();
    }

    /**
     * Hard reset: used only when disconnecting, opening a blocking GUI, or disabling FreeLook itself.
     */
    public static void resetState(Minecraft client) {
        if (freeLookActive) {
            freeLookActive = false;
            if (client != null && client.player != null) {
                client.player.setYRot(freeLookYaw);
                client.player.setXRot(freeLookPitch);
            }
        }
        returningToCamera = false;
        currentTarget = null;
        currentTargetLabel = "";
        currentAimPoint = null;
        combatActiveThisTick = false;
        nextAttackMs = 0L;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
    }

    private static boolean isWorldUnavailable(Minecraft client) {
        return client == null || client.player == null || client.level == null
                || client.gameMode == null
                || client.gui.screen() != null || client.gui.overlay() != null;
    }

    private static boolean canRun(Minecraft client, HoldAttackConfig cfg) {
        if (cfg == null || !cfg.combatEnabled || isWorldUnavailable(client)) {
            return false;
        }
        if (client.player.isUsingItem()) {
            return false;
        }
        if (AutoDojo.isActive() || AutoDojo.isFreeLookActive() || AutoMiner.isActivelyMining() || AutoMiner.isFreeLookActive()) {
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
        if (isWorldUnavailable(client)) {
            resetState(client);
            return;
        }

        if (cfg != null) {
            movementFixEnabled = cfg.combatMovementFix;
            if (!cfg.combatFreeLook && freeLookActive) {
                resetState(client);
            }
        }

        if (!canRun(client, cfg)) {
            combatActiveThisTick = false;
            if (AutoMiner.isFreeLookActive()) {
                resetState(client);
            } else {
                beginSmoothReturn();
            }
            return;
        }

        combatActiveThisTick = true;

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
            engageFreeLook(client, cfg);
        } else {
            beginSmoothReturn();
        }
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg) {
        long nowNs = System.nanoTime();
        float dt = (lastFrameNs == 0L) ? 0.016f : Math.min(0.1f, (nowNs - lastFrameNs) / 1_000_000_000.0f);
        lastFrameNs = nowNs;

        if (isWorldUnavailable(client)) {
            resetState(client);
            return;
        }

        if (AutoMiner.isFreeLookActive()) {
            if (freeLookActive) {
                resetState(client);
            }
            return;
        }

        LocalPlayer player = client.player;
        boolean runnable = canRun(client, cfg);

        // Live validation of current target every frame
        if (!runnable) {
            if (currentTarget != null) {
                beginSmoothReturn();
            }
        } else if (currentTarget != null) {
            if (!currentTarget.isAlive() || currentTarget.isRemoved()) {
                beginSmoothReturn();
            } else {
                Vec3 eye = player.getEyePosition();
                Vec3 liveAim = computeAimPoint(eye, currentTarget.getBoundingBox());
                if (eye.distanceTo(liveAim) > cfg.combatRange + 0.25) {
                    beginSmoothReturn();
                } else {
                    currentAimPoint = liveAim;
                    engageFreeLook(client, cfg);
                }
            }
        }

        // Case 1: Actively tracking a target mob
        if (runnable && currentTarget != null && currentAimPoint != null) {
            Vec3 eye = player.getEyePosition();
            double dx = currentAimPoint.x - eye.x;
            double dy = currentAimPoint.y - eye.y;
            double dz = currentAimPoint.z - eye.z;
            double horiz = Math.sqrt(dx * dx + dz * dz);

            float desiredYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float desiredPitch = (float) Math.toDegrees(-Math.atan2(dy, horiz));

            applySmoothRotationWithGcd(client, player, desiredYaw, desiredPitch, cfg.combatAimSpeed, dt, false);

            if (freeLookActive) {
                player.yBob = player.yBobO = player.getYRot();
                player.xBob = player.xBobO = player.getXRot();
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
            return;
        }

        // Case 2: Target gone or combat toggled off -> return head to FreeLook camera at configured combatReturnSpeed
        if (freeLookActive && returningToCamera) {
            double returnSpeed = (cfg != null) ? cfg.combatReturnSpeed : 420.0;
            boolean aligned = stepSmoothReturnToCamera(client, player, returnSpeed, dt);
            if (freeLookActive) {
                player.yBob = player.yBobO = player.getYRot();
                player.xBob = player.xBobO = player.getXRot();
            }
            if (aligned) {
                player.setYRot(freeLookYaw);
                player.setXRot(freeLookPitch);
                freeLookActive = false;
                returningToCamera = false;
                yawRemainder = 0.0;
                pitchRemainder = 0.0;
            }
        }
    }

    private static boolean stepSmoothReturnToCamera(Minecraft client, LocalPlayer player, double returnSpeed, float dt) {
        // Max slider value = Instant snap back to FreeLook camera
        if (returnSpeed >= 980.0) {
            return true;
        }

        float dYaw = Mth.wrapDegrees(freeLookYaw - player.getYRot());
        float dPitch = Mth.clamp(freeLookPitch, -90.0f, 90.0f) - player.getXRot();
        double distDeg = Math.hypot(dYaw, dPitch);
        if (distDeg <= RETURN_ALIGN_EPSILON_DEG || distDeg <= returnSpeed * dt) {
            return true;
        }

        // Keep full configured speed until the final 15 degrees, then gently settle
        double effectiveSpeed = (distDeg < 15.0)
                ? Math.max(returnSpeed * 0.45, returnSpeed * (distDeg / 15.0))
                : returnSpeed;
        applySmoothRotationWithGcd(client, player, freeLookYaw, freeLookPitch, effectiveSpeed, dt, true);

        float remYaw = Mth.wrapDegrees(freeLookYaw - player.getYRot());
        float remPitch = Mth.clamp(freeLookPitch, -90.0f, 90.0f) - player.getXRot();
        return Math.hypot(remYaw, remPitch) <= RETURN_ALIGN_EPSILON_DEG;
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
            float dt,
            boolean neverInstant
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

        if (distDeg <= maxStep || (!neverInstant && speedDegPerSec >= 700.0)) {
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
