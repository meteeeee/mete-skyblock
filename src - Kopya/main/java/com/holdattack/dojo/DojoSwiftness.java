package com.holdattack.dojo;

import com.holdattack.HoldAttackConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Automatic solver for the Crimson Isle Dojo "Swiftness" parkour trial.
 * Captures lime wool spawns straight from block update packets,
 * ignores the initial underfoot pad at startup, brakes on landing to prevent sliding off,
 * and supports Sneak-tap to pause/resume cleanly.
 */
public final class DojoSwiftness {
    private static final int SCAN_RADIUS = 8;
    private static final Set<Block> ALL_WOOL = new HashSet<>(Blocks.WOOL.asList());

    private static final class WoolEntry {
        long seenMs;
        long seq;

        WoolEntry(long seenMs, long seq) {
            this.seenMs = seenMs;
            this.seq = seq;
        }
    }

    private static final Map<BlockPos, WoolEntry> WOOL_MAP = new LinkedHashMap<>();
    private static long nextSeq = 1L;
    private static boolean active = false;
    private static boolean paused = false;
    private static BlockPos startupIgnoredBlock = null;
    private static int startupIgnoreUntilTick = -1;
    private static BlockPos targetBlock = null;
    private static boolean wasAirborne = false;
    private static int postJumpBrakeTicks = 0;

    private static AutoDojo.MoveOverride moveOverride = AutoDojo.MoveOverride.NONE;
    private static boolean overrideActive = false;

    private DojoSwiftness() {
    }

    public static void reset() {
        WOOL_MAP.clear();
        nextSeq = 1L;
        active = false;
        paused = false;
        startupIgnoredBlock = null;
        startupIgnoreUntilTick = -1;
        targetBlock = null;
        wasAirborne = false;
        postJumpBrakeTicks = 0;
        moveOverride = AutoDojo.MoveOverride.NONE;
        overrideActive = false;
    }

    public static boolean hasMoveOverride() {
        return overrideActive;
    }

    public static AutoDojo.MoveOverride getMoveOverride() {
        return moveOverride;
    }

    public static String getHudStatus() {
        if (paused) {
            return "§cPAUSED §7(Sneak to resume)";
        }
        if (targetBlock == null) {
            return "§7Waiting for next wool...";
        }
        return String.format(Locale.ROOT, "§bTarget (%d,%d,%d)",
                targetBlock.getX(), targetBlock.getY(), targetBlock.getZ());
    }

    public static void onBlockUpdate(BlockPos pos, BlockState state) {
        if (pos == null || state == null) {
            return;
        }
        Block b = state.getBlock();
        if (!isSwiftnessWool(b)) {
            WOOL_MAP.remove(pos);
            if (pos.equals(targetBlock)) {
                targetBlock = null;
            }
            return;
        }
        long now = System.currentTimeMillis();
        BlockPos imm = pos.immutable();
        if (b == Blocks.WOOL.lime()) {
            // Prioritize lime spawns immediately on arrival
            WOOL_MAP.put(imm, new WoolEntry(now, nextSeq++));
        } else {
            WOOL_MAP.putIfAbsent(imm, new WoolEntry(now, nextSeq++));
        }
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        LocalPlayer player = client.player;
        ClientLevel level = client.level;
        if (player == null || level == null) {
            reset();
            return;
        }

        if (!active) {
            active = true;
            paused = false;
            wasAirborne = false;
            postJumpBrakeTicks = 0;
            BlockPos standing = player.blockPosition().below();
            startupIgnoredBlock = isSwiftnessWool(level.getBlockState(standing).getBlock()) ? standing.immutable() : null;
            startupIgnoreUntilTick = player.tickCount + 100;
        }

        if (AutoDojo.consumeSneakTap()) {
            paused = !paused;
            if (paused) {
                overrideActive = false;
                moveOverride = AutoDojo.MoveOverride.NONE;
                return;
            }
        }
        if (paused) {
            overrideActive = false;
            moveOverride = AutoDojo.MoveOverride.NONE;
            return;
        }

        if (!player.onGround()) {
            wasAirborne = true;
        } else if (wasAirborne) {
            wasAirborne = false;
            postJumpBrakeTicks = 2;
        }

        if (postJumpBrakeTicks > 0) {
            postJumpBrakeTicks--;
            overrideActive = true;
            moveOverride = new AutoDojo.MoveOverride(false, false, false, false, false, true, false);
            return;
        }

        long now = System.currentTimeMillis();
        BlockPos feet = player.blockPosition();
        BlockPos standing = feet.below();

        Iterator<Map.Entry<BlockPos, WoolEntry>> it = WOOL_MAP.entrySet().iterator();
        while (it.hasNext()) {
            BlockPos pos = it.next().getKey();
            if (!isSwiftnessWool(level.getBlockState(pos).getBlock())) {
                it.remove();
            }
        }

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dx = -SCAN_RADIUS; dx <= SCAN_RADIUS; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -SCAN_RADIUS; dz <= SCAN_RADIUS; dz++) {
                    cursor.set(feet.getX() + dx, feet.getY() + dy, feet.getZ() + dz);
                    Block b = level.getBlockState(cursor).getBlock();
                    if (isSwiftnessWool(b) && !WOOL_MAP.containsKey(cursor)) {
                        WOOL_MAP.put(cursor.immutable(), new WoolEntry(now, nextSeq++));
                    }
                }
            }
        }

        WoolEntry standingEntry = WOOL_MAP.get(standing);
        long standingSeq = (standingEntry != null) ? standingEntry.seq : 0L;

        BlockPos best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (Map.Entry<BlockPos, WoolEntry> entry : WOOL_MAP.entrySet()) {
            BlockPos pos = entry.getKey();
            if (pos.equals(standing)) {
                continue;
            }
            if (startupIgnoredBlock != null && player.tickCount < startupIgnoreUntilTick && pos.equals(startupIgnoredBlock)) {
                continue;
            }
            // Only move forward to newer pads; never turn back to an older pad we already passed
            if (entry.getValue().seq <= standingSeq) {
                continue;
            }
            Block b = level.getBlockState(pos).getBlock();
            if (b != Blocks.WOOL.lime() && b != Blocks.WOOL.green() && b != Blocks.WOOL.white()) {
                continue;
            }
            if (!level.getBlockState(pos.above()).isAir()
                    || !level.getBlockState(pos.above(2)).isAir()) {
                continue;
            }

            double dx = (pos.getX() + 0.5) - player.getX();
            double dz = (pos.getZ() + 0.5) - player.getZ();
            double horiz = Math.hypot(dx, dz);
            int dy = pos.getY() - standing.getY();

            if (horiz < 0.85 || horiz > 4.4 || dy > 1 || dy < -2) {
                continue;
            }

            double colorBonus = colorFreshnessBonus(b);
            double seqBonus = (entry.getValue().seq - standingSeq) * 6.0;
            double keepBonus = pos.equals(targetBlock) ? 3.5 : 0.0;
            double score = colorBonus + seqBonus + keepBonus - Math.abs(horiz - 2.3) * 0.5;

            if (score > bestScore) {
                bestScore = score;
                best = pos;
            }
        }

        targetBlock = best;

        if (targetBlock == null) {
            overrideActive = false;
            moveOverride = AutoDojo.MoveOverride.NONE;
            return;
        }

        Vec3 targetCenter = new Vec3(targetBlock.getX() + 0.5, targetBlock.getY() + 1.0, targetBlock.getZ() + 0.5);
        double dx = targetCenter.x - player.getX();
        double dz = targetCenter.z - player.getZ();
        double horizDist = Math.hypot(dx, dz);

        if (horizDist < 0.28) {
            overrideActive = false;
            moveOverride = AutoDojo.MoveOverride.NONE;
            return;
        }

        float desiredYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float yawErr = Math.abs(Mth.wrapDegrees(desiredYaw - player.getYRot()));

        double stepX = dx / horizDist;
        double stepZ = dz / horizDist;
        BlockPos aheadFeet = BlockPos.containing(player.getX() + stepX * 0.72, player.getY() - 0.5, player.getZ() + stepZ * 0.72);
        boolean gapAhead = level.getBlockState(aheadFeet).isAir();
        boolean stepUp = targetBlock.getY() > standing.getY();

        boolean shouldJump = yawErr <= 18.0f && player.onGround() && (gapAhead || (stepUp && horizDist < 2.2));
        boolean shouldSprint = yawErr <= 22.0f && horizDist > 1.75;

        overrideActive = true;
        moveOverride = new AutoDojo.MoveOverride(yawErr <= 45.0f, false, false, false, shouldJump, false, shouldSprint);
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg, float dt) {
        LocalPlayer player = client.player;
        if (player == null || targetBlock == null || paused) {
            return;
        }
        double dx = (targetBlock.getX() + 0.5) - player.getX();
        double dz = (targetBlock.getZ() + 0.5) - player.getZ();
        if (Math.hypot(dx, dz) < 0.25) {
            return;
        }

        float desiredYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float desiredPitch = Mth.clamp(player.getXRot(), -15.0f, 35.0f);
        AutoDojo.smoothAimWithGcd(client, player, desiredYaw, desiredPitch, Math.max(cfg.dojoAimSpeed, 420.0), dt, true);
    }

    private static boolean isSwiftnessWool(Block b) {
        return ALL_WOOL.contains(b);
    }

    private static double colorFreshnessBonus(Block b) {
        if (b == Blocks.WOOL.lime() || b == Blocks.WOOL.green() || b == Blocks.WOOL.white()) {
            return 28.0;
        }
        if (b == Blocks.WOOL.yellow()) {
            return 8.0;
        }
        if (b == Blocks.WOOL.red()) {
            return -12.0;
        }
        return 10.0;
    }
}
