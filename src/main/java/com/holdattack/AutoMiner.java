package com.holdattack;

import com.holdattack.mixin.MinecraftAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StainedGlassBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

public final class AutoMiner {
    private record RecentEntry(BlockPos pos, Block blockAtBreak, long timeMs) {
    }

    private static final Map<BlockPos, RecentEntry> RECENT_CACHE = new LinkedHashMap<>();
    private static final Map<BlockPos, Long> STUCK_COOLDOWN = new LinkedHashMap<>();
    private static final long RECENT_TTL_MS = 1200L;
    private static final long NO_PROGRESS_STUCK_MS = 5000L;
    private static final long NO_CRACK_RETRY_MS = 1200L;
    private static final long HARD_TARGET_CAP_MS = 20000L;
    private static final long STUCK_COOLDOWN_MS = 6000L;
    private static final double RETURN_ALIGN_EPSILON_DEG = 0.6;

    private static BlockPos currentTarget = null;
    private static Vec3 currentAimPoint = null;
    private static Direction currentTargetFace = Direction.UP;
    private static boolean currentTargetOccluded = false;
    private static boolean directMiningThroughBlock = false;
    private static Block lastTargetBlock = null;
    private static long targetLockedAtMs = 0L;
    private static long lastProgressMs = 0L;
    private static int lastCrackStage = -1;
    private static boolean wasDestroyingTarget = false;
    private static boolean startedBreakingTarget = false;
    private static boolean retriedStartAttack = false;
    private static boolean minerHoldingAttack = false;
    private static boolean minerActiveThisTick = false;
    private static long lastFrameNs = 0L;

    private static boolean freeLookActive = false;
    private static boolean returningToCamera = false;
    private static float freeLookYaw = 0.0f;
    private static float freeLookPitch = 0.0f;
    private static boolean movementFixEnabled = true;
    private static boolean preventUnfocusPause = false;

    private static double yawRemainder = 0.0;
    private static double pitchRemainder = 0.0;

    private AutoMiner() {
    }

    public static boolean isActivelyMining() {
        return minerHoldingAttack || directMiningThroughBlock;
    }

    public static boolean isDirectMiningThroughBlock() {
        return directMiningThroughBlock;
    }

    public static boolean isHoldingAttackKey() {
        return minerHoldingAttack;
    }

    public static boolean shouldClearMissTime() {
        return minerActiveThisTick;
    }

    public static void notifyBreakProgress(BlockPos pos, int progress) {
        if (pos != null && pos.equals(currentTarget) && progress != lastCrackStage) {
            lastCrackStage = progress;
            lastProgressMs = System.currentTimeMillis();
        }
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

    public static boolean shouldFixMovement() {
        return freeLookActive && movementFixEnabled;
    }

    public static boolean shouldPreventUnfocusPause() {
        return preventUnfocusPause;
    }

    public static void turnFreeLook(double dx, double dy) {
        freeLookYaw += (float) (dx * 0.15);
        freeLookPitch = Mth.clamp(freeLookPitch + (float) (dy * 0.15), -90.0f, 90.0f);
    }

    private static void engageFreeLook(Minecraft client, HoldAttackConfig cfg) {
        if (cfg == null || !cfg.minerFreeLook || client == null || client.player == null) {
            return;
        }
        movementFixEnabled = cfg.minerMovementFix;
        if (!freeLookActive) {
            freeLookYaw = client.player.getYRot();
            freeLookPitch = client.player.getXRot();
            freeLookActive = true;
        }
        returningToCamera = false;
    }

    private static void beginSmoothReturn() {
        if (freeLookActive) {
            returningToCamera = true;
        }
    }

    private static boolean isBlockingScreen(Minecraft client, HoldAttackConfig cfg) {
        Screen s = client.gui.screen();
        if (s == null) {
            return false;
        }
        return !(cfg != null && cfg.minerWorkInChat && s instanceof ChatScreen);
    }

    public static void releaseAttack(Minecraft client) {
        if (minerHoldingAttack && client != null && client.options != null) {
            client.options.keyAttack.setDown(false);
            minerHoldingAttack = false;
        }
    }

    private static void clearCurrentTarget() {
        currentTarget = null;
        currentAimPoint = null;
        currentTargetFace = Direction.UP;
        currentTargetOccluded = false;
        directMiningThroughBlock = false;
        lastTargetBlock = null;
        wasDestroyingTarget = false;
        startedBreakingTarget = false;
        retriedStartAttack = false;
        lastCrackStage = -1;
    }

    /**
     * Failsafe emergency stop: stops mining & drops FreeLook IMMEDIATELY while preserving
     * the player's current server-assigned yaw/pitch (no snap back to old FreeLook angle).
     */
    public static void emergencyStop(Minecraft client) {
        boolean wasActive = minerHoldingAttack || minerActiveThisTick || freeLookActive || currentTarget != null;
        releaseAttack(client);
        if (wasActive && client != null) {
            ((MinecraftAccessor) client).setMissTime(0);
            if (client.gameMode != null && client.gameMode.isDestroying()) {
                client.gameMode.stopDestroyBlock();
            }
        }
        freeLookActive = false;
        returningToCamera = false;
        preventUnfocusPause = false;
        minerActiveThisTick = false;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
        clearCurrentTarget();
    }

    /**
     * Soft stop: stops mining cleanly and smoothly rotates head back to the FreeLook camera
     * instead of snapping.
     */
    public static void softStop(Minecraft client) {
        boolean wasActive = minerHoldingAttack || minerActiveThisTick || currentTarget != null;
        releaseAttack(client);
        if (wasActive && client != null) {
            ((MinecraftAccessor) client).setMissTime(0);
            if (client.gameMode != null && client.gameMode.isDestroying()) {
                client.gameMode.stopDestroyBlock();
            }
        }
        preventUnfocusPause = false;
        minerActiveThisTick = false;
        clearCurrentTarget();

        if (client == null || client.player == null || client.level == null
                || client.gui.overlay() != null) {
            resetState(client);
            return;
        }
        beginSmoothReturn();
    }

    /**
     * Hard reset: used on world unload, blocking GUI, or disabling FreeLook itself.
     */
    public static void resetState(Minecraft client) {
        boolean wasActive = minerHoldingAttack || minerActiveThisTick || freeLookActive || currentTarget != null;
        releaseAttack(client);
        if (wasActive && client != null) {
            ((MinecraftAccessor) client).setMissTime(0);
            if (client.gameMode != null && client.gameMode.isDestroying()) {
                client.gameMode.stopDestroyBlock();
            }
        }
        if (freeLookActive) {
            freeLookActive = false;
            if (client != null && client.player != null) {
                client.player.setYRot(freeLookYaw);
                client.player.setXRot(freeLookPitch);
            }
        }
        returningToCamera = false;
        preventUnfocusPause = false;
        minerActiveThisTick = false;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
        clearCurrentTarget();
    }

    private static boolean isWorldUnavailable(Minecraft client, HoldAttackConfig cfg) {
        return client == null || client.player == null || client.level == null
                || client.gameMode == null
                || isBlockingScreen(client, cfg) || client.gui.overlay() != null;
    }

    public static String getHudStatus(HoldAttackConfig cfg) {
        if (cfg == null || !cfg.minerEnabled || !cfg.minerHud || MinerFailsafe.isActive()) {
            return null;
        }
        return "§bAuto-Miner §7• " + getShortDetail(cfg);
    }

    public static String getShortDetail(HoldAttackConfig cfg) {
        if (currentTarget != null && lastTargetBlock != null) {
            return "§aMining §e" + describeBlock(lastTargetBlock) + (directMiningThroughBlock ? " §7(Thru)" : "");
        }
        return "§7Scanning";
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        if (isWorldUnavailable(client, cfg)) {
            resetState(client);
            return;
        }

        if (cfg != null) {
            movementFixEnabled = cfg.minerMovementFix;
            if (!cfg.minerFreeLook && freeLookActive) {
                resetState(client);
            }
        }

        if (cfg == null || !cfg.minerEnabled || client.player.isUsingItem() || MinerFailsafe.isActive()) {
            softStop(client);
            return;
        }

        minerActiveThisTick = true;
        preventUnfocusPause = cfg.minerWorkInChat;
        ((MinecraftAccessor) client).setMissTime(0);

        long now = System.currentTimeMillis();
        pruneRecentCache(client.level, cfg, now);
        pruneStuckCooldown(client.level, now);

        if (currentTarget != null) {
            BlockState curState = client.level.getBlockState(currentTarget);
            Block curBlock = curState.getBlock();

            if (!matchesFilter(curState, cfg) || curState.getDestroySpeed(client.level, currentTarget) < 0.0f) {
                if (client.gameMode.isDestroying()) {
                    client.gameMode.stopDestroyBlock();
                }
                releaseAttack(client);
                clearCurrentTarget();
            } else if (lastTargetBlock != null && curBlock != lastTargetBlock) {
                if (client.gameMode.isDestroying()) {
                    client.gameMode.stopDestroyBlock();
                }
                lastTargetBlock = curBlock;
                targetLockedAtMs = now;
                lastProgressMs = now;
                lastCrackStage = -1;
                startedBreakingTarget = false;
                retriedStartAttack = false;
                wasDestroyingTarget = false;
            } else if (wasDestroyingTarget && !client.gameMode.isDestroying()) {
                if (!isSlowMiningBlock(curBlock)) {
                    if (cfg.recentCutoff > 0) {
                        RECENT_CACHE.put(currentTarget, new RecentEntry(currentTarget, curBlock, now));
                    }
                    clearCurrentTarget();
                } else {
                    wasDestroyingTarget = false;
                    startedBreakingTarget = false;
                }
            } else if (now - lastProgressMs >= NO_PROGRESS_STUCK_MS || now - targetLockedAtMs >= HARD_TARGET_CAP_MS) {
                if (client.gameMode.isDestroying()) {
                    client.gameMode.stopDestroyBlock();
                }
                releaseAttack(client);
                STUCK_COOLDOWN.put(currentTarget, now + STUCK_COOLDOWN_MS);
                clearCurrentTarget();
            } else if (startedBreakingTarget && !retriedStartAttack && lastCrackStage < 0
                    && now - targetLockedAtMs >= NO_CRACK_RETRY_MS) {
                if (client.gameMode.isDestroying()) {
                    client.gameMode.stopDestroyBlock();
                }
                startedBreakingTarget = false;
                retriedStartAttack = true;
            }
        }

        Vec3 eyePos = client.player.getEyePosition();
        double range = cfg.minerRange;

        int minX = (int) Math.floor(eyePos.x - range);
        int maxX = (int) Math.ceil(eyePos.x + range);
        int minY = (int) Math.floor(eyePos.y - range);
        int maxY = (int) Math.ceil(eyePos.y + range);
        int minZ = (int) Math.floor(eyePos.z - range);
        int maxZ = (int) Math.ceil(eyePos.z + range);

        BlockPos bestPos = null;
        Vec3 bestAim = null;
        Direction bestFace = Direction.UP;
        boolean bestOccluded = false;
        Block bestBlock = null;
        double bestScore = Double.POSITIVE_INFINITY;

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    cursor.set(x, y, z);
                    if (RECENT_CACHE.containsKey(cursor) || STUCK_COOLDOWN.containsKey(cursor)) {
                        continue;
                    }

                    BlockState state = client.level.getBlockState(cursor);
                    if (!matchesFilter(state, cfg)) {
                        continue;
                    }
                    if (state.getDestroySpeed(client.level, cursor) < 0.0f) {
                        continue;
                    }

                    Vec3 center = Vec3.atCenterOf(cursor);
                    Direction face = closestFace(eyePos, center);
                    Vec3 facePoint = center.add(face.getStepX() * 0.45, face.getStepY() * 0.45, face.getStepZ() * 0.45);
                    double dist = Math.min(eyePos.distanceTo(center), eyePos.distanceTo(facePoint));
                    if (dist > range) {
                        continue;
                    }

                    BlockPos immutablePos = cursor.immutable();
                    Vec3 aimPoint = findVisibleAimPoint(client.level, client.player, eyePos, immutablePos, center, range);
                    boolean occluded = false;
                    if (aimPoint == null) {
                        if (!cfg.minerThroughBlocks) {
                            continue;
                        }
                        if (eyePos.distanceTo(facePoint) > range) {
                            continue;
                        }
                        aimPoint = facePoint;
                        occluded = true;
                    }

                    double angle = computeAngleTo(client.player, eyePos, aimPoint);
                    boolean isCurrent = immutablePos.equals(currentTarget);
                    if (cfg.minerFov < 360) {
                        double maxHalfFov = cfg.minerFov * 0.5 + (isCurrent ? 15.0 : 0.0);
                        if (angle > maxHalfFov) {
                            continue;
                        }
                    }

                    Block block = state.getBlock();
                    // Strong stickiness for the block currently being mined so newly respawned
                    // blocks don't interrupt an in-progress break (unless Titanium priority overrides).
                    boolean isTitaniumTarget = cfg.prioritizeTitanium && isTitanium(block);
                    boolean currentIsTitanium = currentTarget != null && lastTargetBlock != null
                            && cfg.prioritizeTitanium && isTitanium(lastTargetBlock);
                    double tierOffset = isTitaniumTarget ? 0.0 : 1000.0;
                    double stickiness = 0.0;
                    if (isCurrent) {
                        stickiness = -25.0;
                    } else if (wasDestroyingTarget && client.gameMode.isDestroying()
                            && !(isTitaniumTarget && !currentIsTitanium)) {
                        // Do not drop an active break just because a closer block popped in
                        stickiness = 20.0;
                    }
                    double occludedPenalty = occluded ? 0.5 : 0.0;
                    double score = tierOffset + stickiness + occludedPenalty + dist + angle * 0.04;

                    if (score < bestScore) {
                        bestScore = score;
                        bestPos = immutablePos;
                        bestAim = aimPoint;
                        bestFace = face;
                        bestOccluded = occluded;
                        bestBlock = block;
                    }
                }
            }
        }

        if (bestPos != null) {
            if (!bestPos.equals(currentTarget)) {
                if (client.gameMode.isDestroying()) {
                    client.gameMode.stopDestroyBlock();
                }
                currentTarget = bestPos;
                targetLockedAtMs = now;
                lastProgressMs = now;
                lastCrackStage = -1;
                startedBreakingTarget = false;
                retriedStartAttack = false;
                wasDestroyingTarget = false;
                directMiningThroughBlock = false;
            }
            currentAimPoint = bestAim;
            currentTargetFace = bestFace;
            currentTargetOccluded = bestOccluded;
            lastTargetBlock = bestBlock;
            engageFreeLook(client, cfg);

            // Drive direct through-block mining at vanilla 20 TPS tick rate when target is behind another block
            if (cfg.minerThroughBlocks && currentAimPoint != null) {
                ((MinecraftAccessor) client).invokePick(1.0f);
                boolean directHitCurrent = client.hitResult instanceof BlockHitResult bhr
                        && client.hitResult.getType() == HitResult.Type.BLOCK
                        && bhr.getBlockPos().equals(currentTarget);
                double aimErr = computePlayerAimError(client.player, eyePos, currentAimPoint);
                boolean shouldDirectMine = !directHitCurrent
                        && ((currentTargetOccluded && aimErr <= 12.0)
                                || aimErr <= 3.5
                                || (directMiningThroughBlock && startedBreakingTarget && aimErr <= 18.0));
                if (shouldDirectMine) {
                    releaseAttack(client);
                    directMiningThroughBlock = true;
                    if (!startedBreakingTarget) {
                        if (client.gameMode.isDestroying()) {
                            client.gameMode.stopDestroyBlock();
                        }
                        client.gameMode.startDestroyBlock(currentTarget, currentTargetFace);
                        swingMiningHand(client.player);
                        startedBreakingTarget = true;
                        if (client.gameMode.isDestroying()) {
                            wasDestroyingTarget = true;
                        }
                    } else {
                        if (client.gameMode.continueDestroyBlock(currentTarget, currentTargetFace)) {
                            swingMiningHand(client.player);
                        }
                        if (client.gameMode.isDestroying()) {
                            wasDestroyingTarget = true;
                        }
                    }
                } else {
                    directMiningThroughBlock = false;
                }
            } else {
                directMiningThroughBlock = false;
            }
        } else {
            releaseAttack(client);
            clearCurrentTarget();
            beginSmoothReturn();
        }

        if (client.gui.screen() instanceof ChatScreen && !directMiningThroughBlock) {
            ((MinecraftAccessor) client).setMissTime(0);
            ((MinecraftAccessor) client).invokePick(1.0f);
            if (minerHoldingAttack) {
                client.options.keyAttack.setDown(true);
                if (!startedBreakingTarget) {
                    if (client.gameMode.isDestroying()) {
                        client.gameMode.stopDestroyBlock();
                    }
                    ((MinecraftAccessor) client).invokeStartAttack();
                    startedBreakingTarget = true;
                }
                ((MinecraftAccessor) client).invokeContinueAttack(true);
                if (client.gameMode.isDestroying()) {
                    wasDestroyingTarget = true;
                }
            } else {
                ((MinecraftAccessor) client).invokeContinueAttack(false);
            }
        }
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg) {
        long nowNs = System.nanoTime();
        float dt = (lastFrameNs == 0L) ? 0.016f : Math.min(0.1f, (nowNs - lastFrameNs) / 1_000_000_000.0f);
        lastFrameNs = nowNs;

        if (isWorldUnavailable(client, cfg)) {
            resetState(client);
            return;
        }

        if (MinerFailsafe.isActive()) {
            return;
        }

        LocalPlayer player = client.player;
        boolean runnable = cfg != null && cfg.minerEnabled && !player.isUsingItem();

        if (runnable && currentTarget != null && currentAimPoint != null) {
            engageFreeLook(client, cfg);

            Vec3 eye = player.getEyePosition();
            double dx = currentAimPoint.x - eye.x;
            double dy = currentAimPoint.y - eye.y;
            double dz = currentAimPoint.z - eye.z;
            double horiz = Math.sqrt(dx * dx + dz * dz);

            float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float targetPitch = (float) Math.toDegrees(-Math.atan2(dy, horiz));

            applySmoothRotationWithGcd(client, player, targetYaw, targetPitch, cfg.minerAimSpeed, dt, false);

            if (freeLookActive) {
                player.yBob = player.yBobO = player.getYRot();
                player.xBob = player.xBobO = player.getXRot();
            }
            ((MinecraftAccessor) client).invokePick(1.0f);
            ((MinecraftAccessor) client).setMissTime(0);

            if (client.hitResult != null && client.hitResult.getType() == HitResult.Type.BLOCK) {
                BlockPos hitPos = ((BlockHitResult) client.hitResult).getBlockPos();
                boolean hitCurrent = hitPos.equals(currentTarget);
                if (hitCurrent || (!directMiningThroughBlock && matchesFilter(client.level.getBlockState(hitPos), cfg))) {
                    directMiningThroughBlock = false;
                    if (hitCurrent && !startedBreakingTarget) {
                        if (client.gameMode.isDestroying()) {
                            client.gameMode.stopDestroyBlock();
                        }
                        ((MinecraftAccessor) client).invokeStartAttack();
                        startedBreakingTarget = true;
                    }
                    client.options.keyAttack.setDown(true);
                    minerHoldingAttack = true;
                    if (client.gameMode.isDestroying() && hitCurrent) {
                        wasDestroyingTarget = true;
                    }
                    return;
                }
            }

            // If target is behind another block and Thru Blocks is enabled, keep directMiningThroughBlock
            // active (driven at 20 TPS in onTick) instead of holding LMB against the blocking wall.
            double aimErr = computePlayerAimError(player, eye, currentAimPoint);
            if (cfg.minerThroughBlocks
                    && ((currentTargetOccluded && aimErr <= 12.0)
                            || aimErr <= 3.5
                            || (directMiningThroughBlock && startedBreakingTarget && aimErr <= 18.0))) {
                releaseAttack(client);
                directMiningThroughBlock = true;
                return;
            }

            directMiningThroughBlock = false;
            releaseAttack(client);
            return;
        }

        releaseAttack(client);

        if (freeLookActive && returningToCamera) {
            double cfgSpeed = (cfg != null) ? cfg.minerAimSpeed : 200.0;
            boolean aligned = stepSmoothReturnToCamera(client, player, cfgSpeed, dt);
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

    private static boolean stepSmoothReturnToCamera(Minecraft client, LocalPlayer player, double cfgAimSpeed, float dt) {
        float dYaw = Mth.wrapDegrees(freeLookYaw - player.getYRot());
        float dPitch = Mth.clamp(freeLookPitch, -90.0f, 90.0f) - player.getXRot();
        double distDeg = Math.hypot(dYaw, dPitch);
        if (distDeg <= RETURN_ALIGN_EPSILON_DEG) {
            return true;
        }

        double maxReturnSpeed = Math.min(cfgAimSpeed, 210.0);
        double easedSpeed = Math.max(55.0, Math.min(maxReturnSpeed, distDeg * 6.0));
        applySmoothRotationWithGcd(client, player, freeLookYaw, freeLookPitch, easedSpeed, dt, true);

        float remYaw = Mth.wrapDegrees(freeLookYaw - player.getYRot());
        float remPitch = Mth.clamp(freeLookPitch, -90.0f, 90.0f) - player.getXRot();
        return Math.hypot(remYaw, remPitch) <= RETURN_ALIGN_EPSILON_DEG;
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

    private static void pruneStuckCooldown(ClientLevel level, long now) {
        Iterator<Map.Entry<BlockPos, Long>> it = STUCK_COOLDOWN.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, Long> entry = it.next();
            if (now >= entry.getValue() || level.getBlockState(entry.getKey()).isAir()) {
                it.remove();
            }
        }
    }

    private static boolean isSlowMiningBlock(Block b) {
        return isTitanium(b) || isMithril(b) || isGemstone(b) || b == Blocks.GOLD_BLOCK || isOre(b);
    }

    private static void pruneRecentCache(ClientLevel level, HoldAttackConfig cfg, long now) {
        if (cfg.recentCutoff <= 0) {
            RECENT_CACHE.clear();
            return;
        }
        Iterator<Map.Entry<BlockPos, RecentEntry>> it = RECENT_CACHE.entrySet().iterator();
        while (it.hasNext()) {
            RecentEntry entry = it.next().getValue();
            if (now - entry.timeMs > RECENT_TTL_MS
                    || level.getBlockState(entry.pos).getBlock() != entry.blockAtBreak) {
                it.remove();
            }
        }
        if (RECENT_CACHE.size() > cfg.recentCutoff) {
            RECENT_CACHE.clear();
        }
    }

    private static Vec3 findVisibleAimPoint(ClientLevel level, LocalPlayer player, Vec3 eyePos,
                                            BlockPos pos, Vec3 center, double maxRange) {
        BlockHitResult centerHit = level.clip(new ClipContext(
                eyePos, center, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (centerHit.getType() == HitResult.Type.BLOCK && centerHit.getBlockPos().equals(pos)) {
            return center;
        }

        Vec3 closestVisible = null;
        double closestDist = Double.POSITIVE_INFINITY;
        for (Direction dir : Direction.values()) {
            Vec3 facePt = center.add(dir.getStepX() * 0.45, dir.getStepY() * 0.45, dir.getStepZ() * 0.45);
            double d = eyePos.distanceTo(facePt);
            if (d > maxRange || d >= closestDist) {
                continue;
            }
            BlockHitResult hit = level.clip(new ClipContext(
                    eyePos, facePt, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos)) {
                closestVisible = facePt;
                closestDist = d;
            }
        }
        return closestVisible;
    }

    private static void swingMiningHand(LocalPlayer player) {
        ItemStack held = player.getItemInHand(InteractionHand.MAIN_HAND);
        if (held.has(net.minecraft.core.component.DataComponents.PIERCING_WEAPON)) {
            return;
        }
        player.swing(InteractionHand.MAIN_HAND, held.getAttackAnimation(), false);
        player.connection.send(ServerboundPunchPacket.INSTANCE);
    }

    private static Direction closestFace(Vec3 eyePos, Vec3 center) {
        double dx = eyePos.x - center.x;
        double dy = eyePos.y - center.y;
        double dz = eyePos.z - center.z;
        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);
        if (ay >= ax && ay >= az) {
            return dy >= 0.0 ? Direction.UP : Direction.DOWN;
        }
        if (ax >= az) {
            return dx >= 0.0 ? Direction.EAST : Direction.WEST;
        }
        return dz >= 0.0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static double computePlayerAimError(LocalPlayer player, Vec3 eyePos, Vec3 target) {
        double dx = target.x - eyePos.x;
        double dy = target.y - eyePos.y;
        double dz = target.z - eyePos.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float targetPitch = (float) Math.toDegrees(-Math.atan2(dy, horiz));
        float dYaw = Mth.wrapDegrees(targetYaw - player.getYRot());
        float dPitch = targetPitch - player.getXRot();
        return Math.hypot(dYaw, dPitch);
    }

    private static double computeAngleTo(LocalPlayer player, Vec3 eyePos, Vec3 target) {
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

    public static boolean matchesFilter(BlockState state, HoldAttackConfig cfg) {
        if (state == null || state.isAir()) {
            return false;
        }
        Block b = state.getBlock();
        if (b == Blocks.BEDROCK) {
            return false;
        }
        if (cfg.filterTitanium && isTitanium(b)) return true;
        if (cfg.filterMithril && isMithril(b)) return true;
        if (cfg.filterGemstones && isGemstone(b)) return true;
        if (cfg.filterGold && b == Blocks.GOLD_BLOCK) return true;
        if (cfg.filterOres && isOre(b)) return true;
        if (cfg.filterStone && isStone(b)) return true;
        if (cfg.filterCustom && cfg.hasCustomBlock(b)) return true;
        return false;
    }

    private static boolean isTitanium(Block b) {
        return b == Blocks.POLISHED_DIORITE;
    }

    private static boolean isMithril(Block b) {
        return b == Blocks.WOOL.cyan()
                || b == Blocks.WOOL.lightBlue()
                || b == Blocks.WOOL.gray()
                || b == Blocks.DYED_TERRACOTTA.cyan()
                || b == Blocks.PRISMARINE
                || b == Blocks.PRISMARINE_BRICKS
                || b == Blocks.DARK_PRISMARINE;
    }

    private static boolean isGemstone(Block b) {
        return b instanceof StainedGlassBlock || b instanceof StainedGlassPaneBlock;
    }

    private static boolean isOre(Block b) {
        return b == Blocks.COAL_ORE || b == Blocks.DEEPSLATE_COAL_ORE
                || b == Blocks.IRON_ORE || b == Blocks.DEEPSLATE_IRON_ORE
                || b == Blocks.GOLD_ORE || b == Blocks.DEEPSLATE_GOLD_ORE || b == Blocks.NETHER_GOLD_ORE
                || b == Blocks.DIAMOND_ORE || b == Blocks.DEEPSLATE_DIAMOND_ORE
                || b == Blocks.EMERALD_ORE || b == Blocks.DEEPSLATE_EMERALD_ORE
                || b == Blocks.LAPIS_ORE || b == Blocks.DEEPSLATE_LAPIS_ORE
                || b == Blocks.REDSTONE_ORE || b == Blocks.DEEPSLATE_REDSTONE_ORE
                || b == Blocks.COPPER_ORE || b == Blocks.DEEPSLATE_COPPER_ORE
                || b == Blocks.NETHER_QUARTZ_ORE;
    }

    private static boolean isStone(Block b) {
        return b == Blocks.STONE || b == Blocks.COBBLESTONE;
    }

    private static String describeBlock(Block b) {
        if (isTitanium(b)) return "Titanium";
        if (isMithril(b)) return "Mithril";
        if (isGemstone(b)) return "Gemstone";
        if (b == Blocks.GOLD_BLOCK) return "Gold";
        if (isOre(b)) return "Ore";
        if (isStone(b)) return "Stone";
        return b.getName().getString();
    }
}
