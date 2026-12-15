package com.holdattack.dojo;

import com.holdattack.HoldAttackConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Automatic solver for the Crimson Isle Dojo "Mastery" challenge.
 * Captures wool state transitions directly from block update packets (3000ms Yellow->Red window),
 * waits cleanly after hotbar swaps, computes exact ballistic bow arc,
 * and releases with ping + flight-time compensation so arrows land on Red.
 */
public final class DojoMastery {
    private static final int SCAN_HORIZ_RADIUS = 18;
    private static final int SCAN_BELOW = 1;
    private static final int SCAN_ABOVE = 10;

    // Exact Hypixel Mastery Yellow -> Red countdown (verified against reference Mastery.kt)
    private static final long YELLOW_TO_RED_MS = 3000L;
    private static final long ESTIMATED_YELLOW_REMAINING_MS = 2200L;
    private static final long LIME_PRECHARGE_MS = 1600L;
    private static final long SHOT_IGNORE_MS = 1400L;
    private static final int MIN_RED_CHARGE_TICKS = 14;

    private static final class TrackedWool {
        final BlockPos pos;
        int stage; // 0 = Lime, 1 = Yellow, 2 = Red
        long stageChangedMs;
        long turnsRedAtMs;
        long ignoreUntilMs;

        TrackedWool(BlockPos pos, int stage, long now, long turnsRedAtMs) {
            this.pos = pos;
            this.stage = stage;
            this.stageChangedMs = now;
            this.turnsRedAtMs = turnsRedAtMs;
            this.ignoreUntilMs = 0L;
        }
    }

    private static final Map<BlockPos, TrackedWool> TRACKED = new LinkedHashMap<>();
    private static TrackedWool currentTarget = null;
    private static boolean holdingDraw = false;
    private static long lastReleaseMs = 0L;
    private static int lastSwapTick = Integer.MIN_VALUE;
    private static float computedYaw = 0.0f;
    private static float computedPitch = 0.0f;
    private static double computedFlightMs = 170.0;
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
        lastSwapTick = Integer.MIN_VALUE;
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
        long untilRed = Math.max(0L, currentTarget.turnsRedAtMs - System.currentTimeMillis());
        return stageName + String.format(Locale.ROOT, " §7• red %dms • flight %.0fms", untilRed, computedFlightMs);
    }

    /**
     * Packet-level block update listener for instant, drift-free 3000ms Yellow->Red timing.
     */
    public static void onBlockUpdate(BlockPos pos, BlockState state) {
        if (pos == null || state == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Block block = state.getBlock();
        int stage = woolStage(block);
        if (stage < 0) {
            TRACKED.remove(pos);
            if (currentTarget != null && currentTarget.pos.equals(pos)) {
                currentTarget = null;
            }
            return;
        }

        BlockPos imm = pos.immutable();
        TrackedWool existing = TRACKED.get(imm);
        if (existing == null) {
            long redAt = switch (stage) {
                case 2 -> now;
                case 1 -> now + YELLOW_TO_RED_MS;
                default -> now + YELLOW_TO_RED_MS + LIME_PRECHARGE_MS;
            };
            TRACKED.put(imm, new TrackedWool(imm, stage, now, redAt));
        } else if (existing.stage != stage) {
            existing.stage = stage;
            existing.stageChangedMs = now;
            if (stage == 1) {
                existing.turnsRedAtMs = now + YELLOW_TO_RED_MS;
            } else if (stage == 2) {
                existing.turnsRedAtMs = now;
                if (now > existing.ignoreUntilMs - 400L) {
                    existing.ignoreUntilMs = 0L;
                }
            }
        }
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
        if (player.getInventory().getSelectedSlot() != bowSlot) {
            AutoDojo.selectHotbarSlot(client, player, bowSlot);
            lastSwapTick = player.tickCount;
            releaseBowKey(client);
            return;
        }
        if (player.tickCount <= lastSwapTick) {
            return;
        }

        long now = System.currentTimeMillis();
        scanWoolBlocks(client, player, now);

        // Pick highest-urgency target: Red > earliest Yellow (smallest turnsRedAtMs) > oldest Lime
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

            long remainingMs = Math.max(-500L, w.turnsRedAtMs - now);
            double stageBase = switch (w.stage) {
                case 2 -> -2000.0;
                case 1 -> 0.0;
                default -> 40000.0;
            };
            double score = stageBase + remainingMs + dist * 12.0;
            if (w == currentTarget && w.stage >= 1) {
                score -= 220.0;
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

        updateBallistics(player, targetPoint(currentTarget.pos));

        long ageMs = now - currentTarget.stageChangedMs;
        boolean shouldDraw = currentTarget.stage >= 1
                || (currentTarget.stage == 0 && ageMs >= LIME_PRECHARGE_MS);

        if (now - lastReleaseMs < 110L) {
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

        if (player.isUsingItem() && player.getUseItem().getItem() == Items.BOW) {
            int drawTicks = player.getTicksUsingItem();
            float power = BowItem.getPowerForTime(drawTicks);
            double aimError = Math.hypot(
                    Mth.wrapDegrees(computedYaw - player.getYRot()),
                    computedPitch - player.getXRot()
            );

            if (aimError <= 4.0) {
                double totalLeadMs = computedFlightMs + cfg.dojoMasteryPingMs;
                long timeUntilRedMs = currentTarget.turnsRedAtMs - now;
                boolean readyToFire = false;

                if (currentTarget.stage == 2 && (power >= 1.0f || drawTicks >= MIN_RED_CHARGE_TICKS)) {
                    readyToFire = true;
                } else if (currentTarget.stage == 1 && power >= 1.0f && timeUntilRedMs <= totalLeadMs) {
                    readyToFire = true;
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

        updateBallistics(player, targetPoint(currentTarget.pos));
        AutoDojo.smoothAimWithGcd(client, player, computedYaw, computedPitch, Math.max(cfg.dojoAimSpeed, 360.0), dt, true);
    }

    private static Vec3 targetPoint(BlockPos pos) {
        return new Vec3(pos.getX() + 0.5, pos.getY() + 0.65, pos.getZ() + 0.5);
    }

    private static void scanWoolBlocks(Minecraft client, LocalPlayer player, long now) {
        BlockPos base = player.blockPosition();
        int minX = base.getX() - SCAN_HORIZ_RADIUS;
        int maxX = base.getX() + SCAN_HORIZ_RADIUS;
        int minY = base.getY() - SCAN_BELOW;
        int maxY = base.getY() + SCAN_ABOVE;
        int minZ = base.getZ() - SCAN_HORIZ_RADIUS;
        int maxZ = base.getZ() + SCAN_HORIZ_RADIUS;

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
                    if (stage == 1) {
                        w.turnsRedAtMs = now + YELLOW_TO_RED_MS;
                    } else if (stage == 2) {
                        w.turnsRedAtMs = now;
                        if (now > w.ignoreUntilMs - 400L) {
                            w.ignoreUntilMs = 0L;
                        }
                    }
                }
            }
        }

        if (--fullScanCooldown > 0) {
            return;
        }
        fullScanCooldown = 4;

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
                        long redAt = (stage == 2) ? now
                                : (stage == 1 ? now + ESTIMATED_YELLOW_REMAINING_MS : now + YELLOW_TO_RED_MS + LIME_PRECHARGE_MS);
                        TRACKED.put(imm, new TrackedWool(imm, stage, now, redAt));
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

        int drawTicks = (player.isUsingItem() && player.getUseItem().getItem() == Items.BOW)
                ? Math.max(player.getTicksUsingItem(), 18)
                : 20;
        float power = BowItem.getPowerForTime(drawTicks);
        double v0 = Math.max(1.2, power * 3.0);

        double pitchRad = Math.atan2(dy, Math.max(horiz, 0.001));
        double estTicks = horiz / v0;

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
