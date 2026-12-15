package com.holdattack.dojo;

import com.holdattack.HoldAttackConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Automatic solver for the Crimson Isle Dojo "Mastery" challenge.
 * Scans Lime -> Yellow -> Red wool blocks, computes exact ballistic bow arc,
 * and releases with configurable ping compensation so arrows land on Red.
 */
public final class DojoMastery {
    private static final int SCAN_HORIZ_RADIUS = 18;
    private static final int SCAN_BELOW = 1;
    private static final int SCAN_ABOVE = 10;

    // Approximate Hypixel Mastery phase timings (ms)
    private static final long YELLOW_TO_RED_MS = 1950L;
    private static final long LIME_PRECHARGE_MS = 1800L;
    private static final long SHOT_IGNORE_MS = 1400L;
    private static final int MIN_RED_CHARGE_TICKS = 15;
    private static final int FULL_CHARGE_TICKS = 20;

    private static final class TrackedWool {
        final BlockPos pos;
        int stage; // 0 = Lime, 1 = Yellow, 2 = Red
        long stageChangedMs;
        long ignoreUntilMs;

        TrackedWool(BlockPos pos, int stage, long now) {
            this.pos = pos;
            this.stage = stage;
            this.stageChangedMs = now;
            this.ignoreUntilMs = 0L;
        }
    }

    private static final Map<BlockPos, TrackedWool> TRACKED = new LinkedHashMap<>();
    private static TrackedWool currentTarget = null;
    private static boolean holdingDraw = false;
    private static long lastReleaseMs = 0L;
    private static float computedYaw = 0.0f;
    private static float computedPitch = 0.0f;
    private static double computedFlightMs = 200.0;
    private static int fullScanCooldown = 0;

    private DojoMastery() {
    }

    public static boolean isDrawingBow() {
        return holdingDraw;
    }

    public static void reset(Minecraft client) {
        releaseBowKey(client);
        TRACKED.clear();
        currentTarget = null;
        lastReleaseMs = 0L;
        fullScanCooldown = 0;
    }

    private static void releaseBowKey(Minecraft client) {
        if (holdingDraw && client != null && client.options != null) {
            client.options.keyUse.setDown(false);
        }
        holdingDraw = false;
    }

    public static String getHudStatus() {
        if (currentTarget == null) {
            return "§7Scanning wool (" + TRACKED.size() + ")...";
        }
        String stageName = switch (currentTarget.stage) {
            case 2 -> "§cRED";
            case 1 -> "§eYELLOW";
            default -> "§aLIME";
        };
        return stageName + String.format(Locale.ROOT, " §7• flight %.0fms", computedFlightMs);
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null || client.gameMode == null) {
            reset(client);
            return;
        }

        int bowSlot = AutoDojo.findHotbarSlot(player, Items.BOW);
        if (bowSlot < 0) {
            releaseBowKey(client);
            currentTarget = null;
            return;
        }
        AutoDojo.selectHotbarSlot(client, player, bowSlot);

        long now = System.currentTimeMillis();
        scanWoolBlocks(client, player, now);

        // Pick highest-urgency target: Red > oldest Yellow > oldest Lime
        TrackedWool best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        Vec3 eye = player.getEyePosition();

        for (TrackedWool w : TRACKED.values()) {
            if (now < w.ignoreUntilMs) {
                continue;
            }
            double dist = eye.distanceTo(Vec3.atCenterOf(w.pos));
            if (dist < 1.5 || dist > 26.0) {
                continue;
            }

            long ageInStage = now - w.stageChangedMs;
            double stageBase = switch (w.stage) {
                case 2 -> 0.0;      // Red: urgent!
                case 1 -> 10000.0;  // Yellow: next up
                default -> 50000.0; // Lime: pre-aim
            };
            // Older in current stage = lower score (higher priority)
            double score = stageBase - Math.min(ageInStage, 9000L) + dist * 15.0;
            if (w == currentTarget && w.stage >= 1) {
                score -= 250.0; // small hysteresis so we don't flip-flop between two equal yellows
            }

            if (score < bestScore) {
                bestScore = score;
                best = w;
            }
        }

        currentTarget = best;

        if (currentTarget == null) {
            releaseBowKey(client);
            return;
        }

        // Compute ballistic angles & flight time for current target
        updateBallistics(player, Vec3.atCenterOf(currentTarget.pos));

        // Decide whether we should be drawing the bow right now
        long ageMs = now - currentTarget.stageChangedMs;
        boolean shouldDraw = currentTarget.stage >= 1
                || (currentTarget.stage == 0 && ageMs >= LIME_PRECHARGE_MS);

        if (now - lastReleaseMs < 110L) {
            // Brief 2-tick gap after releasing so vanilla cleanly starts a fresh draw
            releaseBowKey(client);
            return;
        }

        if (shouldDraw) {
            if (!player.isUsingItem()) {
                client.options.keyUse.setDown(true);
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                holdingDraw = true;
            } else {
                client.options.keyUse.setDown(true);
                holdingDraw = true;
            }
        } else {
            releaseBowKey(client);
        }

        // Release timing check (compensated for arrow flight time + user's Mastery Ping slider)
        if (player.isUsingItem() && player.getUseItem().getItem() == Items.BOW) {
            int drawTicks = player.getTicksUsingItem();
            double aimError = Math.hypot(
                    Mth.wrapDegrees(computedYaw - player.getYRot()),
                    computedPitch - player.getXRot()
            );

            if (aimError <= 4.0) {
                double totalLeadMs = computedFlightMs + cfg.dojoMasteryPingMs;
                boolean readyToFire = false;

                if (currentTarget.stage == 2 && drawTicks >= MIN_RED_CHARGE_TICKS) {
                    // Already Red: fire immediately as soon as bow has solid velocity
                    readyToFire = true;
                } else if (currentTarget.stage == 1 && drawTicks >= FULL_CHARGE_TICKS) {
                    // Yellow approaching Red: release so arrow hits right after server flips it Red
                    if (ageMs + totalLeadMs >= YELLOW_TO_RED_MS) {
                        readyToFire = true;
                    }
                }

                if (readyToFire) {
                    client.options.keyUse.setDown(false);
                    holdingDraw = false;
                    client.gameMode.releaseUsingItem(player);
                    currentTarget.ignoreUntilMs = now + SHOT_IGNORE_MS;
                    lastReleaseMs = now;
                }
            }
        }
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg, float dt) {
        LocalPlayer player = client.player;
        if (player == null || currentTarget == null) {
            return;
        }

        updateBallistics(player, Vec3.atCenterOf(currentTarget.pos));
        AutoDojo.smoothAimWithGcd(client, player, computedYaw, computedPitch, cfg.dojoAimSpeed, dt, true);
    }

    private static void scanWoolBlocks(Minecraft client, LocalPlayer player, long now) {
        BlockPos base = player.blockPosition();
        int minX = base.getX() - SCAN_HORIZ_RADIUS;
        int maxX = base.getX() + SCAN_HORIZ_RADIUS;
        int minY = base.getY() - SCAN_BELOW;
        int maxY = base.getY() + SCAN_ABOVE;
        int minZ = base.getZ() - SCAN_HORIZ_RADIUS;
        int maxZ = base.getZ() + SCAN_HORIZ_RADIUS;

        // First prune tracked blocks that vanished or turned non-wool
        Iterator<Map.Entry<BlockPos, TrackedWool>> it = TRACKED.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, TrackedWool> entry = it.next();
            int stage = woolStage(client.level.getBlockState(entry.getKey()).getBlock());
            if (stage < 0) {
                it.remove();
            } else {
                TrackedWool w = entry.getValue();
                if (w.stage != stage) {
                    w.stage = stage;
                    w.stageChangedMs = now;
                    // If block transitioned to Red, clear any old pre-shot cooldown so it can be finished if needed
                    if (stage == 2 && now > w.ignoreUntilMs - 400L) {
                        w.ignoreUntilMs = 0L;
                    }
                }
            }
        }

        if (--fullScanCooldown > 0) {
            return;
        }
        fullScanCooldown = 3;

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    cursor.set(x, y, z);
                    Block b = client.level.getBlockState(cursor).getBlock();
                    int stage = woolStage(b);
                    if (stage < 0) {
                        continue;
                    }
                    if (!TRACKED.containsKey(cursor)) {
                        BlockPos imm = cursor.immutable();
                        TRACKED.put(imm, new TrackedWool(imm, stage, now));
                    }
                }
            }
        }
    }

    private static int woolStage(Block b) {
        if (b == Blocks.WOOL.lime() || b == Blocks.WOOL.green()) {
            return 0;
        }
        if (b == Blocks.WOOL.yellow()) {
            return 1;
        }
        if (b == Blocks.WOOL.red()) {
            return 2;
        }
        return -1;
    }

    /**
     * Iterative ballistic solver for Minecraft bow arrows (drag = 0.99/tick, gravity = 0.05/tick^2).
     * Computes exact yaw, pitch, and arrow flight duration in milliseconds.
     */
    private static void updateBallistics(LocalPlayer player, Vec3 targetCenter) {
        Vec3 eye = player.getEyePosition();
        double dx = targetCenter.x - eye.x;
        double dy = targetCenter.y - eye.y;
        double dz = targetCenter.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);

        computedYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));

        // Use full-charge velocity (3.0 blocks/tick) for planning so pitch stays rock-steady while drawing
        int drawTicks = (player.isUsingItem() && player.getUseItem().getItem() == Items.BOW)
                ? Math.max(player.getTicksUsingItem(), 18)
                : 20;
        float f = Math.min(1.0f, drawTicks / 20.0f);
        float power = Math.min(1.0f, (f * f + f * 2.0f) / 3.0f);
        double v0 = Math.max(1.2, power * 3.0);

        double pitchRad = Math.atan2(dy, Math.max(horiz, 0.001));
        double estTicks = horiz / v0;

        // 4 iterations of exact tick-by-tick drag/gravity refinement converges to <0.05°
        for (int iter = 0; iter < 4; iter++) {
            double cosP = Math.cos(pitchRad);
            double sinP = Math.sin(pitchRad);
            double vx = v0 * cosP;
            double vy = v0 * sinP;
            double px = 0.0;
            double py = 0.0;
            int ticks = 0;
            while (px < horiz && ticks < 80) {
                px += vx;
                py += vy;
                vx *= 0.99;
                vy = vy * 0.99 - 0.05;
                ticks++;
            }
            estTicks = ticks;
            double errY = dy - py;
            pitchRad += Math.atan2(errY, Math.max(horiz, 1.0)) * 0.85;
            pitchRad = Mth.clamp(pitchRad, -Math.toRadians(88.0), Math.toRadians(88.0));
        }

        computedPitch = (float) -Math.toDegrees(pitchRad);
        computedFlightMs = estTicks * 50.0;
    }
}
