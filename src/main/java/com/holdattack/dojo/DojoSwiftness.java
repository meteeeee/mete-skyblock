package com.holdattack.dojo;

import com.holdattack.HoldAttackConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Experimental solver for the Crimson Isle Dojo "Swiftness" parkour trial.
 * Disabled by default (zero CPU/movement impact unless explicitly toggled ON).
 * Tracks newly spawned wool blocks, steers smoothly toward the freshest reachable block,
 * and applies clean KeyboardInput movement overrides so WASD keys never stick.
 */
public final class DojoSwiftness {
    private static final int SCAN_RADIUS = 8;
    private static final Set<Block> ALL_WOOL = new HashSet<>(Blocks.WOOL.asList());

    private static final Map<BlockPos, Long> WOOL_FIRST_SEEN = new LinkedHashMap<>();
    private static BlockPos targetBlock = null;
    private static AutoDojo.MoveOverride moveOverride = AutoDojo.MoveOverride.NONE;
    private static boolean overrideActive = false;

    private DojoSwiftness() {
    }

    public static void reset() {
        WOOL_FIRST_SEEN.clear();
        targetBlock = null;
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
        if (targetBlock == null) {
            return "§7Waiting for next wool...";
        }
        return String.format(Locale.ROOT, "§bTarget (%d,%d,%d)",
                targetBlock.getX(), targetBlock.getY(), targetBlock.getZ());
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            reset();
            return;
        }

        long now = System.currentTimeMillis();
        BlockPos feet = player.blockPosition();
        BlockPos standing = feet.below();

        // Update tracked wool timestamps
        Iterator<Map.Entry<BlockPos, Long>> it = WOOL_FIRST_SEEN.entrySet().iterator();
        while (it.hasNext()) {
            BlockPos pos = it.next().getKey();
            if (!isSwiftnessWool(client.level.getBlockState(pos).getBlock())) {
                it.remove();
            }
        }

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dx = -SCAN_RADIUS; dx <= SCAN_RADIUS; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -SCAN_RADIUS; dz <= SCAN_RADIUS; dz++) {
                    cursor.set(feet.getX() + dx, feet.getY() + dy, feet.getZ() + dz);
                    Block b = client.level.getBlockState(cursor).getBlock();
                    if (isSwiftnessWool(b) && !WOOL_FIRST_SEEN.containsKey(cursor)) {
                        WOOL_FIRST_SEEN.put(cursor.immutable(), now);
                    }
                }
            }
        }

        long standingSeen = WOOL_FIRST_SEEN.getOrDefault(standing, 0L);

        // Pick the newest reachable wool block (preferring Lime/Green/White over Yellow/Red)
        BlockPos best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (Map.Entry<BlockPos, Long> entry : WOOL_FIRST_SEEN.entrySet()) {
            BlockPos pos = entry.getKey();
            if (pos.equals(standing)) {
                continue;
            }
            // Must have 2 air blocks headroom above the landing wool
            if (!client.level.getBlockState(pos.above()).isAir()
                    || !client.level.getBlockState(pos.above(2)).isAir()) {
                continue;
            }

            double dx = (pos.getX() + 0.5) - player.getX();
            double dz = (pos.getZ() + 0.5) - player.getZ();
            double horiz = Math.hypot(dx, dz);
            int dy = pos.getY() - standing.getY();

            // Reachable jump/walk envelope
            if (horiz < 0.85 || horiz > 4.4 || dy > 1 || dy < -2) {
                continue;
            }

            Block b = client.level.getBlockState(pos).getBlock();
            double freshnessBonus = colorFreshnessBonus(b);
            long seenAt = entry.getValue();
            // Newer spawn time gets a strong bonus so we always follow the advancing path forward
            double recencyScore = (seenAt - standingSeen) * 0.01;
            double keepBonus = pos.equals(targetBlock) ? 3.0 : 0.0;
            double score = freshnessBonus + recencyScore + keepBonus - Math.abs(horiz - 2.3) * 0.5;

            if (score > bestScore) {
                bestScore = score;
                best = pos;
            }
        }

        targetBlock = best;

        if (targetBlock == null) {
            // Stay safely centered on current block while waiting for next wool to spawn
            overrideActive = false;
            moveOverride = AutoDojo.MoveOverride.NONE;
            return;
        }

        Vec3 targetCenter = new Vec3(targetBlock.getX() + 0.5, targetBlock.getY() + 1.0, targetBlock.getZ() + 0.5);
        double dx = targetCenter.x - player.getX();
        double dz = targetCenter.z - player.getZ();
        double horizDist = Math.hypot(dx, dz);

        if (horizDist < 0.32) {
            overrideActive = false;
            moveOverride = AutoDojo.MoveOverride.NONE;
            return;
        }

        // Check if there is a gap right in front of the player along the direction to the target
        double stepX = dx / horizDist;
        double stepZ = dz / horizDist;
        BlockPos aheadFeet = BlockPos.containing(player.getX() + stepX * 0.72, player.getY() - 0.5, player.getZ() + stepZ * 0.72);
        boolean gapAhead = client.level.getBlockState(aheadFeet).isAir();
        boolean stepUp = targetBlock.getY() > standing.getY();

        boolean shouldJump = player.onGround() && (gapAhead || (stepUp && horizDist < 2.2));
        boolean shouldSprint = horizDist > 1.75;

        overrideActive = true;
        moveOverride = new AutoDojo.MoveOverride(true, false, false, false, shouldJump, shouldSprint);
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg, float dt) {
        LocalPlayer player = client.player;
        if (player == null || targetBlock == null) {
            return;
        }
        double dx = (targetBlock.getX() + 0.5) - player.getX();
        double dz = (targetBlock.getZ() + 0.5) - player.getZ();
        if (Math.hypot(dx, dz) < 0.25) {
            return;
        }

        float desiredYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float desiredPitch = Mth.clamp(player.getXRot(), -15.0f, 35.0f);
        AutoDojo.smoothAimWithGcd(client, player, desiredYaw, desiredPitch, Math.max(cfg.dojoAimSpeed, 360.0), dt, true);
    }

    private static boolean isSwiftnessWool(Block b) {
        return ALL_WOOL.contains(b);
    }

    private static double colorFreshnessBonus(Block b) {
        if (b == Blocks.WOOL.lime() || b == Blocks.WOOL.green() || b == Blocks.WOOL.white()) {
            return 25.0;
        }
        if (b == Blocks.WOOL.yellow()) {
            return 10.0;
        }
        if (b == Blocks.WOOL.red()) {
            return -10.0;
        }
        return 12.0;
    }
}
