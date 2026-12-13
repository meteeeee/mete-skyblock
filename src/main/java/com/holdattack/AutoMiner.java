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
import net.minecraft.util.Mth;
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

    private static BlockPos currentTarget = null;
    private static Vec3 currentAimPoint = null;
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
    private static int hudTickCounter = 0;
    private static boolean freeLookActive = false;
    private static float freeLookYaw = 0.0f;
    private static float freeLookPitch = 0.0f;
    private static boolean preventUnfocusPause = false;

    private AutoMiner() {
    }

    public static boolean isActivelyMining() {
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

    public static boolean shouldPreventUnfocusPause() {
        return preventUnfocusPause;
    }

    public static void turnFreeLook(double dx, double dy) {
        freeLookYaw += (float) (dx * 0.15);
        freeLookPitch = Mth.clamp(freeLookPitch + (float) (dy * 0.15), -90.0f, 90.0f);
    }

    private static void updateFreeLookState(Minecraft client, HoldAttackConfig cfg, boolean active) {
        boolean wantFreeLook = active && cfg != null && cfg.minerFreeLook && client != null && client.player != null;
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

    private static boolean isBlockingScreen(Minecraft client, HoldAttackConfig cfg) {
        Screen s = client.gui.screen();
        if (s == null) {
            return false;
        }
        return !(cfg.minerWorkInChat && s instanceof ChatScreen);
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
        lastTargetBlock = null;
        wasDestroyingTarget = false;
        startedBreakingTarget = false;
        retriedStartAttack = false;
        lastCrackStage = -1;
    }

    public static void resetState(Minecraft client) {
        boolean wasActive = minerHoldingAttack || minerActiveThisTick || freeLookActive || currentTarget != null;
        releaseAttack(client);
        if (wasActive && client != null) {
            ((MinecraftAccessor) client).setMissTime(0);
            if (client.gameMode != null && client.gameMode.isDestroying()) {
                client.gameMode.stopDestroyBlock();
            }
        }
        updateFreeLookState(client, null, false);
        preventUnfocusPause = false;
        minerActiveThisTick = false;
        clearCurrentTarget();
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        if (cfg == null || !cfg.minerEnabled || client.player == null || client.level == null
                || client.gameMode == null || isBlockingScreen(client, cfg)
                || client.gui.overlay() != null || client.player.isUsingItem()) {
            resetState(client);
            hudTickCounter = 0;
            return;
        }

        minerActiveThisTick = true;
        preventUnfocusPause = cfg.minerWorkInChat;
        ((MinecraftAccessor) client).setMissTime(0);
        updateFreeLookState(client, cfg, true);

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
                // Block at the same BlockPos changed in-place (e.g. Mithril -> Titanium):
                // reset destroying state so a fresh START_DESTROY_BLOCK is sent for the new block.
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
                    // Slow server-mined block (e.g. Titanium/Mithril) is still present after client prediction cycle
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
                    double dist = eyePos.distanceTo(center);
                    if (dist > range) {
                        continue;
                    }

                    BlockPos immutablePos = cursor.immutable();
                    Vec3 aimPoint = findVisibleAimPoint(client.level, client.player, eyePos, immutablePos, center, range);
                    if (aimPoint == null) {
                        continue;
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
                    double tierOffset = (cfg.prioritizeTitanium && isTitanium(block)) ? 0.0 : 1000.0;
                    double hysteresis = isCurrent ? -1.5 : 0.0;
                    double score = tierOffset + hysteresis + dist + angle * 0.04;

                    if (score < bestScore) {
                        bestScore = score;
                        bestPos = immutablePos;
                        bestAim = aimPoint;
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
            }
            currentAimPoint = bestAim;
            lastTargetBlock = bestBlock;
        } else {
            releaseAttack(client);
            clearCurrentTarget();
        }

        if (cfg.minerHud && ++hudTickCounter >= 10) {
            hudTickCounter = 0;
            String status = (currentTarget != null && lastTargetBlock != null)
                    ? "§aMining §e" + describeBlock(lastTargetBlock)
                    : "§7Scanning...";
            client.player.sendOverlayMessage(Component.literal("§bAuto-Miner §7• " + status));
        }

        if (client.gui.screen() instanceof ChatScreen) {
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

        if (cfg == null || !cfg.minerEnabled || client.player == null || client.level == null
                || client.gameMode == null || isBlockingScreen(client, cfg)
                || client.gui.overlay() != null || client.player.isUsingItem()) {
            resetState(client);
            return;
        }

        updateFreeLookState(client, cfg, true);

        if (currentTarget == null || currentAimPoint == null) {
            releaseAttack(client);
            return;
        }

        Vec3 eye = client.player.getEyePosition();
        double dx = currentAimPoint.x - eye.x;
        double dy = currentAimPoint.y - eye.y;
        double dz = currentAimPoint.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);

        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float targetPitch = (float) Math.toDegrees(-Math.atan2(dy, horiz));

        float dYaw = Mth.wrapDegrees(targetYaw - client.player.getYRot());
        float dPitch = targetPitch - client.player.getXRot();
        double distDeg = Math.hypot(dYaw, dPitch);
        float maxStep = (float) (cfg.minerAimSpeed * dt);

        if (distDeg <= maxStep || cfg.minerAimSpeed >= 700.0) {
            client.player.setYRot(client.player.getYRot() + dYaw);
            client.player.setXRot(Mth.clamp(targetPitch, -90.0f, 90.0f));
        } else if (distDeg > 1e-4) {
            float scale = (float) (maxStep / distDeg);
            client.player.setYRot(client.player.getYRot() + dYaw * scale);
            client.player.setXRot(Mth.clamp(client.player.getXRot() + dPitch * scale, -90.0f, 90.0f));
        }

        if (freeLookActive) {
            client.player.yBob = client.player.yBobO = client.player.getYRot();
            client.player.xBob = client.player.xBobO = client.player.getXRot();
        }
        ((MinecraftAccessor) client).invokePick(1.0f);
        ((MinecraftAccessor) client).setMissTime(0);

        if (client.hitResult != null && client.hitResult.getType() == HitResult.Type.BLOCK) {
            BlockPos hitPos = ((BlockHitResult) client.hitResult).getBlockPos();
            boolean hitCurrent = hitPos.equals(currentTarget);
            if (hitCurrent || matchesFilter(client.level.getBlockState(hitPos), cfg)) {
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

        releaseAttack(client);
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
