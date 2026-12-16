package com.holdattack.dojo;

import com.holdattack.EntityScanner;
import com.holdattack.HoldAttackConfig;
import com.holdattack.mixin.MinecraftAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Automatic solver for the Crimson Isle Dojo "Force" challenge.
 *  - Classifies positive vs negative-point zombies via holograms + helmet tier.
 *  - Strictly refuses to swing when any negative zombie is near/under crosshair or in the attack cone.
 *  - Detects the walkable Dojo arena platform and shortest pit edge for each zombie.
 *  - Moves behind targets safely (floor-checked so the player never walks off the edge),
 *    uses 1-tick W-tap sprint resets for strong knockback combos, and abandons stalled zombies.
 */
public final class DojoForce {
    private enum BrainState {
        SCAN("Scanning"),
        POSITION("Positioning"),
        COMBO("Combo"),
        RESET_SPRINT("Sprint Reset"),
        RECENTER("Recentering"),
        PAUSED("Paused");

        final String label;

        BrainState(String label) {
            this.label = label;
        }
    }

    private enum NegativeRisk {
        NONE,
        CROSSHAIR_NEGATIVE,
        SWEPT_CONE,
        CLUSTERED
    }

    private static final class TrackedZombie {
        long expiresAtMs;
        int lastSeenTick;
        int hitCount;
        int comboStartedTick = -1;
        double comboStartEdgeDist = Double.NaN;
        double lastEdgeDist = Double.NaN;
        double bestEdgeDist = Double.NaN;
        double edgeVel = 0.0;
        int lastProgressTick = -1;
        int lastUsefulHitTick = -1;
        int pendingHitTick = -1;
        double pendingHitEdgeDist = Double.NaN;
        int consecutiveBadHits = 0;
        int abandonedUntilTick = -1;
        boolean hardAbandoned = false;

        TrackedZombie(long expiresAtMs, int tick) {
            this.expiresAtMs = expiresAtMs;
            this.lastSeenTick = tick;
        }
    }

    private record EdgeInfo(double dirX, double dirZ, double distance, boolean valid) {
    }

    private record LaneInfo(boolean usable, double alignment, Vec3 anchor, double anchorDist) {
    }

    private record PlatformSnapshot(Vec3 center) {
    }

    private record Candidate(
            Zombie zombie,
            int id,
            double distSqr,
            int pointValue,
            boolean negative,
            long expiresAtMs,
            EdgeInfo edge,
            LaneInfo lane,
            double nearestNegativeDist,
            boolean attackReachable,
            boolean oneStepReachable,
            boolean isCurrent,
            int hitCount,
            int ticksOnTarget,
            double outwardProgress,
            double bestEdgeDist,
            double edgeVel,
            int ticksSinceProgress,
            int ticksSinceUsefulHit,
            int consecutiveBadHits,
            NegativeRisk negativeRisk,
            boolean abandoned
    ) {
        double edgeDistance() {
            return edge.distance();
        }
    }

    private static final long ZOMBIE_LIFETIME_MS = 10_100L;
    private static final double FINISH_EDGE_DIST = 1.35;
    private static final double COMMIT_EDGE_DIST = 2.25;
    private static final double LANE_READY_ALIGNMENT = 0.62;
    private static final double NEGATIVE_CONE_RADIUS = 0.82;
    private static final double NEGATIVE_CLUSTER_DIST = 1.22;
    private static final double MAX_TARGET_RANGE = 22.0;
    private static final double ATTACK_RANGE = 3.75;
    private static final long MIN_SWING_MS = 105L;

    private static final Pattern POINT_PATTERN = Pattern.compile("[-+]?\\d+");

    private static final Map<Integer, TrackedZombie> TRACKED = new HashMap<>();
    private static Integer currentTargetId = null;
    private static Zombie activeAimZombie = null;
    private static Vec3 activeAimPoint = null;
    private static boolean paused = false;
    private static BrainState brainState = BrainState.SCAN;
    private static int currentTargetPoints = 0;

    private static int sprintResetUntilTick = -1;
    private static int lastHitTick = -100;
    private static long lastSwingMs = 0L;
    private static double lastBestEdgeDist = Double.NaN;

    private static AutoDojo.MoveOverride moveOverride = AutoDojo.MoveOverride.NONE;
    private static boolean moveOverrideActive = false;

    private DojoForce() {
    }

    public static void reset() {
        TRACKED.clear();
        currentTargetId = null;
        activeAimZombie = null;
        activeAimPoint = null;
        paused = false;
        brainState = BrainState.SCAN;
        currentTargetPoints = 0;
        sprintResetUntilTick = -1;
        lastHitTick = -100;
        lastSwingMs = 0L;
        lastBestEdgeDist = Double.NaN;
        stopMovement();
    }

    private static void stopMovement() {
        moveOverride = AutoDojo.MoveOverride.NONE;
        moveOverrideActive = false;
    }

    public static boolean hasMoveOverride() {
        return moveOverrideActive;
    }

    public static AutoDojo.MoveOverride getMoveOverride() {
        return moveOverride;
    }

    public static String getHudStatus() {
        if (paused) {
            return "§cPAUSED §7(Sneak to resume)";
        }
        if (activeAimZombie != null) {
            String edge = Double.isNaN(lastBestEdgeDist)
                    ? ""
                    : String.format(Locale.ROOT, " %.1fm edge", lastBestEdgeDist);
            return String.format(Locale.ROOT, "§a+%d §7• %s%s", currentTargetPoints, brainState.label, edge);
        }
        if (brainState == BrainState.RECENTER) {
            return "§eRecentering";
        }
        return "§7Scanning (+pts)...";
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        LocalPlayer player = client.player;
        ClientLevel level = client.level;
        if (player == null || level == null) {
            reset();
            return;
        }

        if (AutoDojo.consumeSneakTap()) {
            paused = !paused;
            if (paused) {
                currentTargetId = null;
                activeAimZombie = null;
                activeAimPoint = null;
                brainState = BrainState.PAUSED;
                stopMovement();
                return;
            }
            brainState = BrainState.SCAN;
        }

        if (paused) {
            brainState = BrainState.PAUSED;
            stopMovement();
            return;
        }

        long now = System.currentTimeMillis();
        scanForceZombies(level, player, now);
        PlatformSnapshot platform = detectPlatform(level, player);

        List<ArmorStand> namedStands = level.getEntitiesOfClass(
                ArmorStand.class,
                player.getBoundingBox().inflate(MAX_TARGET_RANGE + 2.0, 4.5, MAX_TARGET_RANGE + 2.0),
                stand -> stand.isAlive() && stand.hasCustomName()
        );

        List<Zombie> nearbyZombies = level.getEntitiesOfClass(
                Zombie.class,
                player.getBoundingBox().inflate(MAX_TARGET_RANGE, 3.0, MAX_TARGET_RANGE),
                z -> isPotentialForceTarget(player, z)
        );

        List<Zombie> negEntities = new ArrayList<>();
        List<Vec3> negCenters = new ArrayList<>();
        Set<Integer> negIds = new HashSet<>();
        List<Zombie> posZombies = new ArrayList<>();
        Map<Integer, Integer> posPoints = new HashMap<>();

        for (Zombie z : nearbyZombies) {
            String label = resolveForceLabel(z, namedStands);
            int pts = forcePointValue(z, label);
            boolean neg = (pts <= 0) || isNegativeName(label);
            if (neg) {
                negEntities.add(z);
                negIds.add(z.getId());
                negCenters.add(chestPoint(z));
            } else {
                posZombies.add(z);
                posPoints.put(z.getId(), pts);
            }
        }

        Integer crosshairNegId = negativeUnderCrosshair(client, negIds);
        Vec3 eye = player.getEyePosition();

        List<Candidate> candidates = new ArrayList<>(posZombies.size());
        for (Zombie z : posZombies) {
            TrackedZombie tz = TRACKED.get(z.getId());
            if (tz == null) {
                continue;
            }

            EdgeInfo edge = nearestEdgeInfo(level, z.position(), platform);
            updateEdgeProgress(tz, edge.distance(), player.tickCount);
            LaneInfo lane = computePushLane(level, player, z, edge);
            double nearestNeg = nearestNegativeDistance(z, negEntities);

            List<Vec3> otherNegs = new ArrayList<>(negCenters.size());
            for (int i = 0; i < negEntities.size(); i++) {
                if (negEntities.get(i).getId() != z.getId()) {
                    otherNegs.add(negCenters.get(i));
                }
            }
            NegativeRisk coneRisk = negativeConeRisk(eye, chestPoint(z), otherNegs, NEGATIVE_CONE_RADIUS);

            NegativeRisk risk;
            if (crosshairNegId != null && crosshairNegId != z.getId()) {
                risk = NegativeRisk.CROSSHAIR_NEGATIVE;
            } else if (coneRisk != NegativeRisk.NONE) {
                risk = coneRisk;
            } else if (nearestNeg < NEGATIVE_CLUSTER_DIST) {
                risk = NegativeRisk.CLUSTERED;
            } else {
                risk = NegativeRisk.NONE;
            }

            int ticksOnTarget = (tz.comboStartedTick >= 0) ? (player.tickCount - tz.comboStartedTick) : 0;
            double outwardProgress = !Double.isNaN(tz.comboStartEdgeDist)
                    ? (tz.comboStartEdgeDist - edge.distance())
                    : 0.0;
            int ticksSinceProgress = (tz.lastProgressTick >= 0) ? (player.tickCount - tz.lastProgressTick) : Integer.MAX_VALUE;
            int ticksSinceUsefulHit = (tz.lastUsefulHitTick >= 0) ? (player.tickCount - tz.lastUsefulHitTick) : Integer.MAX_VALUE;

            boolean abandoned = player.tickCount < tz.abandonedUntilTick;
            boolean isCurrent = currentTargetId != null && currentTargetId == z.getId();

            candidates.add(new Candidate(
                    z,
                    z.getId(),
                    player.distanceToSqr(z),
                    posPoints.getOrDefault(z.getId(), 10),
                    false,
                    tz.expiresAtMs,
                    edge,
                    lane,
                    nearestNeg,
                    isNearAttackRange(player, z),
                    isOneStepReachable(level, player, z),
                    isCurrent,
                    tz.hitCount,
                    ticksOnTarget,
                    outwardProgress,
                    tz.bestEdgeDist,
                    tz.edgeVel,
                    ticksSinceProgress,
                    ticksSinceUsefulHit,
                    tz.consecutiveBadHits,
                    risk,
                    abandoned
            ));
        }

        boolean inSprintReset = player.tickCount <= sprintResetUntilTick;
        DecisionResult decision = selectDecision(candidates, now, inSprintReset);
        if (decision.abandonedCurrent) {
            markCurrentTargetAbandoned(player);
        }

        Candidate selected = decision.selected;
        if (selected == null) {
            currentTargetId = null;
            activeAimZombie = null;
            activeAimPoint = null;
            currentTargetPoints = 0;
            lastBestEdgeDist = Double.NaN;
            if (cfg.dojoForceAutoMove && tryRecenter(level, player, platform)) {
                return;
            }
            brainState = BrainState.SCAN;
            stopMovement();
            return;
        }

        if (currentTargetId == null || currentTargetId != selected.id()) {
            beginTarget(player, selected);
        }

        activeAimZombie = selected.zombie();
        currentTargetPoints = selected.pointValue();
        lastBestEdgeDist = selected.edgeDistance();

        if (cfg.dojoForceAutoMove && player.tickCount <= sprintResetUntilTick && !decision.finishNow) {
            brainState = BrainState.RESET_SPRINT;
            activeAimPoint = chestPoint(selected.zombie());
            player.setSprinting(false);
            moveOverrideActive = true;
            moveOverride = AutoDojo.MoveOverride.NONE;
            return;
        }

        if (cfg.dojoForceAutoMove && shouldReposition(selected)) {
            brainState = BrainState.POSITION;
            positionForLane(level, player, selected);
            return;
        }

        brainState = BrainState.COMBO;
        activeAimPoint = chestPoint(selected.zombie());

        if (cfg.dojoForceAutoMove) {
            driveComboMovement(level, player, selected);
        } else {
            stopMovement();
        }
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg, float dt) {
        LocalPlayer player = client.player;
        ClientLevel level = client.level;
        if (player == null || level == null || paused) {
            return;
        }

        if (activeAimZombie != null && (!activeAimZombie.isAlive() || activeAimZombie.isRemoved())) {
            activeAimZombie = null;
            activeAimPoint = null;
        }

        if (activeAimZombie != null && brainState != BrainState.POSITION && brainState != BrainState.RECENTER) {
            activeAimPoint = chestPoint(activeAimZombie);
        }

        if (activeAimPoint != null) {
            Vec3 eye = player.getEyePosition();
            double dx = activeAimPoint.x - eye.x;
            double dy = activeAimPoint.y - eye.y;
            double dz = activeAimPoint.z - eye.z;
            double horiz = Math.sqrt(dx * dx + dz * dz);
            if (horiz > 1e-4 || Math.abs(dy) > 1e-4) {
                float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                float targetPitch = (float) Math.toDegrees(-Math.atan2(dy, horiz));
                double speed = (brainState == BrainState.POSITION || brainState == BrainState.RECENTER)
                        ? Math.max(cfg.dojoAimSpeed, 340.0)
                        : Math.max(cfg.dojoAimSpeed, 380.0);
                AutoDojo.smoothAimWithGcd(client, player, targetYaw, targetPitch, speed, dt, true);
            }
        }

        if (brainState != BrainState.COMBO || activeAimZombie == null || currentTargetId == null) {
            return;
        }

        // Only attack if no sprint-reset pause and no cooldown
        if (player.tickCount <= sprintResetUntilTick || (player.tickCount - lastHitTick) < 2) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastSwingMs < MIN_SWING_MS) {
            return;
        }
        if (!isNearAttackRange(player, activeAimZombie)) {
            return;
        }

        ((MinecraftAccessor) client).invokePick(1.0f);
        ((MinecraftAccessor) client).setMissTime(0);

        if (!(client.hitResult instanceof EntityHitResult ehr) || ehr.getEntity().getId() != activeAimZombie.getId()) {
            return;
        }

        // Double-verify live negative clearance at the exact moment of swing
        if (!isSwingSafeAtMoment(level, player, activeAimZombie)) {
            return;
        }

        ((MinecraftAccessor) client).invokeStartAttack();
        lastSwingMs = now;
        lastHitTick = player.tickCount;
        onAttackDispatched(player, activeAimZombie.getId());
    }

    private static boolean isSwingSafeAtMoment(ClientLevel level, LocalPlayer player, Zombie target) {
        List<ArmorStand> namedStands = level.getEntitiesOfClass(
                ArmorStand.class,
                target.getBoundingBox().inflate(3.5, 3.0, 3.5),
                stand -> stand.isAlive() && stand.hasCustomName()
        );
        List<Zombie> nearby = level.getEntitiesOfClass(
                Zombie.class,
                player.getBoundingBox().inflate(6.0, 3.0, 6.0),
                z -> isPotentialForceTarget(player, z) && z.getId() != target.getId()
        );
        List<Vec3> negCenters = new ArrayList<>();
        for (Zombie other : nearby) {
            String label = resolveForceLabel(other, namedStands);
            int pts = forcePointValue(other, label);
            if (pts <= 0 || isNegativeName(label)) {
                if (other.distanceTo(target) < NEGATIVE_CLUSTER_DIST) {
                    return false;
                }
                negCenters.add(chestPoint(other));
            }
        }
        return negativeConeRisk(player.getEyePosition(), chestPoint(target), negCenters, NEGATIVE_CONE_RADIUS)
                == NegativeRisk.NONE;
    }

    private static void onAttackDispatched(LocalPlayer player, int targetId) {
        TrackedZombie tz = TRACKED.get(targetId);
        if (tz != null) {
            tz.hitCount++;
            tz.pendingHitTick = player.tickCount;
            tz.pendingHitEdgeDist = tz.lastEdgeDist;
            if (tz.comboStartedTick < 0) {
                tz.comboStartedTick = player.tickCount;
            }
        }
        if (currentTargetId != null && currentTargetId == targetId) {
            sprintResetUntilTick = player.tickCount + 1;
        }
    }

    private static void scanForceZombies(ClientLevel level, LocalPlayer player, long now) {
        Set<Integer> aliveIds = new HashSet<>();
        for (Zombie z : level.getEntitiesOfClass(
                Zombie.class,
                player.getBoundingBox().inflate(MAX_TARGET_RANGE, 3.0, MAX_TARGET_RANGE),
                e -> isPotentialForceTarget(player, e))) {
            int id = z.getId();
            aliveIds.add(id);
            TrackedZombie tz = TRACKED.computeIfAbsent(id, k -> new TrackedZombie(now + ZOMBIE_LIFETIME_MS, player.tickCount));
            tz.lastSeenTick = player.tickCount;
        }
        TRACKED.entrySet().removeIf(entry ->
                !aliveIds.contains(entry.getKey()) && (player.tickCount - entry.getValue().lastSeenTick) > 20);
    }

    private static void updateEdgeProgress(TrackedZombie tz, double edgeDist, int tickCount) {
        if (Double.isNaN(edgeDist) || Double.isInfinite(edgeDist)) {
            return;
        }
        if (Double.isNaN(tz.lastEdgeDist)) {
            tz.lastEdgeDist = edgeDist;
            tz.bestEdgeDist = edgeDist;
            tz.lastProgressTick = tickCount;
            return;
        }
        tz.edgeVel = tz.lastEdgeDist - edgeDist;
        if (Double.isNaN(tz.bestEdgeDist) || edgeDist < tz.bestEdgeDist - 0.12) {
            tz.bestEdgeDist = edgeDist;
            tz.lastProgressTick = tickCount;
        }
        if (tz.pendingHitTick >= 0 && (tickCount - tz.pendingHitTick) >= 4) {
            double progress = !Double.isNaN(tz.pendingHitEdgeDist)
                    ? (tz.pendingHitEdgeDist - edgeDist)
                    : tz.edgeVel;
            if (progress >= 0.18 || edgeDist <= COMMIT_EDGE_DIST) {
                tz.consecutiveBadHits = 0;
                tz.lastUsefulHitTick = tz.pendingHitTick;
                tz.lastProgressTick = tickCount;
            } else if ((tickCount - tz.pendingHitTick) >= 6) {
                tz.consecutiveBadHits++;
            }
            if (progress >= 0.18 || (tickCount - tz.pendingHitTick) >= 6) {
                tz.pendingHitTick = -1;
                tz.pendingHitEdgeDist = Double.NaN;
            }
        }
        tz.lastEdgeDist = edgeDist;
    }

    private static void beginTarget(LocalPlayer player, Candidate selected) {
        currentTargetId = selected.id();
        TrackedZombie tz = TRACKED.get(selected.id());
        if (tz != null && (tz.hardAbandoned || tz.comboStartedTick < 0)) {
            tz.comboStartedTick = player.tickCount;
            tz.comboStartEdgeDist = selected.edgeDistance();
            tz.hitCount = 0;
            tz.lastUsefulHitTick = -1;
            tz.consecutiveBadHits = 0;
            tz.pendingHitTick = -1;
            tz.pendingHitEdgeDist = Double.NaN;
            tz.hardAbandoned = false;
        }
    }

    private static void markCurrentTargetAbandoned(LocalPlayer player) {
        if (currentTargetId == null) {
            return;
        }
        TrackedZombie tz = TRACKED.get(currentTargetId);
        if (tz != null) {
            tz.abandonedUntilTick = player.tickCount + 18;
            tz.hardAbandoned = true;
        }
    }

    private record DecisionResult(Candidate selected, boolean finishNow, boolean abandonedCurrent) {
    }

    private static DecisionResult selectDecision(List<Candidate> all, long now, boolean inSprintReset) {
        List<Candidate> pool = new ArrayList<>();
        Candidate current = null;
        for (Candidate c : all) {
            if (!c.negative() && c.pointValue() > 0 && !c.abandoned()) {
                pool.add(c);
                if (c.isCurrent()) {
                    current = c;
                }
            }
        }
        if (pool.isEmpty()) {
            return new DecisionResult(null, false, false);
        }

        Candidate finish = pool.stream()
                .filter(DojoForce::isFinishNow)
                .min(Comparator
                        .comparingDouble(Candidate::edgeDistance)
                        .thenComparing(Comparator.comparingInt(Candidate::pointValue).reversed())
                        .thenComparingDouble(Candidate::distSqr))
                .orElse(null);
        if (finish != null) {
            return new DecisionResult(finish, true, false);
        }

        if (inSprintReset && current != null && !shouldAbandon(current)) {
            return new DecisionResult(current, false, false);
        }

        if (current != null) {
            if (shouldAbandon(current)) {
                int abandonedId = current.id();
                Candidate alt = nextBest(pool.stream().filter(c -> c.id() != abandonedId).toList(), now);
                return new DecisionResult(alt, false, true);
            }
            if (shouldCommit(current)) {
                return new DecisionResult(current, false, false);
            }
        }

        Candidate best = nextBest(pool, now);
        return new DecisionResult(best, false, false);
    }

    private static Candidate nextBest(List<Candidate> pool, long now) {
        return pool.stream()
                .max(Comparator
                        .comparingDouble((Candidate c) -> nextBestScore(c, now))
                        .thenComparingInt(Candidate::pointValue)
                        .thenComparing(Comparator.comparingDouble(Candidate::edgeDistance).reversed())
                        .thenComparing(Comparator.comparingDouble(Candidate::distSqr).reversed()))
                .orElse(null);
    }

    private static double nextBestScore(Candidate c, long now) {
        double edgeDist = normalizeEdgeDist(c.edgeDistance());
        double negDist = normalizeNegDist(c.nearestNegativeDist());
        long remainingMs = Math.max(0L, c.expiresAtMs() - now);
        double urgency = (remainingMs < 1200L) ? -1.5 : (remainingMs < 2600L ? 0.6 : 0.0);
        double negClearance = Mth.clamp(negDist - 1.65, -1.65, 3.0) * 0.45;
        double alignment = c.lane().usable() ? Mth.clamp(c.lane().alignment(), -1.0, 1.0) : -1.0;
        double edgeBonus = (edgeDist <= COMMIT_EDGE_DIST) ? 2.2 : 0.0;
        double velBonus = Mth.clamp(c.edgeVel(), -1.0, 1.0) * 1.5;
        double badPenalty = c.consecutiveBadHits() * 0.55;
        double estTicks = Math.max(1.0, estimatedTicksToScore(c, edgeDist));
        return (c.pointValue() / estTicks) + edgeBonus + negClearance + alignment + urgency + velBonus - badPenalty;
    }

    private static double estimatedTicksToScore(Candidate c, double edgeDist) {
        double dist = Math.sqrt(Math.max(0.0, c.distSqr()));
        double approach = dist / 0.18;
        double push = edgeDist / 0.30;
        double bonus = (c.attackReachable() && edgeDist <= FINISH_EDGE_DIST)
                ? 1.0
                : (c.hitCount() > 0 ? 2.0 : 4.0);
        return approach + push + bonus;
    }

    private static boolean isSwingEligible(Candidate c) {
        return !c.negative()
                && c.pointValue() > 0
                && c.negativeRisk() == NegativeRisk.NONE
                && c.lane().usable()
                && c.lane().alignment() >= LANE_READY_ALIGNMENT;
    }

    private static boolean isFinishNow(Candidate c) {
        return isSwingEligible(c)
                && normalizeEdgeDist(c.edgeDistance()) <= FINISH_EDGE_DIST
                && (c.attackReachable() || c.oneStepReachable());
    }

    private static boolean shouldReposition(Candidate c) {
        return c.negativeRisk() != NegativeRisk.NONE
                || !c.lane().usable()
                || c.lane().alignment() < LANE_READY_ALIGNMENT;
    }

    private static boolean hasLiveEdgeIntent(Candidate c) {
        if (c.negativeRisk() != NegativeRisk.NONE) {
            return false;
        }
        if (normalizeEdgeDist(c.edgeDistance()) <= COMMIT_EDGE_DIST) {
            return true;
        }
        return normalizeEdgeDist(c.bestEdgeDist()) <= COMMIT_EDGE_DIST
                && normalizeEdgeDist(c.edgeDistance()) <= 3.1
                && c.ticksSinceProgress() <= 16;
    }

    private static boolean shouldCommit(Candidate c) {
        if (c.abandoned() || c.negative() || c.pointValue() <= 0) {
            return false;
        }
        if (isFinishNow(c) || hasLiveEdgeIntent(c)) {
            return true;
        }
        if (c.ticksSinceProgress() > 20 && c.edgeVel() < 0.18) {
            return false;
        }
        if (c.hitCount() == 0 && c.ticksOnTarget() > 28) {
            return false;
        }
        return c.edgeVel() > 0.18
                || c.ticksSinceProgress() <= 16
                || (c.hitCount() > 0 && c.outwardProgress() >= 0.34);
    }

    private static boolean shouldAbandon(Candidate c) {
        if (c.abandoned() || c.pointValue() <= 0 || c.negative()) {
            return true;
        }
        if (hasLiveEdgeIntent(c)) {
            return false;
        }
        boolean noProgress = c.ticksSinceProgress() > 16;
        if (c.consecutiveBadHits() >= 4 && noProgress && c.outwardProgress() < 0.34) {
            return true;
        }
        if (c.hitCount() > 0 && c.ticksOnTarget() >= 24 && noProgress && c.outwardProgress() < 0.34) {
            return true;
        }
        if (c.hitCount() > 0 && c.ticksOnTarget() >= 12 && c.lane().alignment() < 0.0 && noProgress) {
            return true;
        }
        return c.hitCount() == 0 && c.ticksOnTarget() >= 34;
    }

    private static void positionForLane(ClientLevel level, LocalPlayer player, Candidate c) {
        Vec3 anchor = c.lane().anchor();
        if (anchor != null && horizontalDist(player.position(), anchor) > 0.82) {
            activeAimPoint = new Vec3(anchor.x, player.getEyeY(), anchor.z);
            moveTowardPoint(level, player, anchor, true);
        } else {
            activeAimPoint = chestPoint(c.zombie());
            stopMovement();
        }
    }

    private static void driveComboMovement(ClientLevel level, LocalPlayer player, Candidate c) {
        Zombie z = c.zombie();
        double dx = z.getX() - player.getX();
        double dz = z.getZ() - player.getZ();
        double dist = Math.hypot(dx, dz);
        if (dist < 1e-4 || c.lane().alignment() < LANE_READY_ALIGNMENT || c.edgeDistance() <= FINISH_EDGE_DIST) {
            stopMovement();
            return;
        }
        double dirX = dx / dist;
        double dirZ = dz / dist;
        float yawToTarget = (float) Math.toDegrees(Math.atan2(-dirX, dirZ));
        float yawErr = Math.abs(Mth.wrapDegrees(yawToTarget - player.getYRot()));

        boolean safeSprint = yawErr <= 34.0f
                && dist > 1.35
                && isMoveDirectionSafe(level, player, dirX, dirZ, true, 1.55, 0.10);
        if (safeSprint) {
            moveOverrideActive = true;
            moveOverride = new AutoDojo.MoveOverride(true, false, false, false, false, false, true);
        } else {
            stopMovement();
        }
    }

    private static boolean tryRecenter(ClientLevel level, LocalPlayer player, PlatformSnapshot platform) {
        if (platform == null) {
            return false;
        }
        EdgeInfo playerEdge = nearestEdgeInfo(level, player.position(), platform);
        double distToCenter = horizontalDist(player.position(), platform.center());
        if (playerEdge.distance() >= 1.55 || distToCenter <= 1.05) {
            return false;
        }
        brainState = BrainState.RECENTER;
        activeAimPoint = new Vec3(platform.center().x, player.getEyeY(), platform.center().z);
        moveTowardPoint(level, player, platform.center(), false);
        return true;
    }

    private static void moveTowardPoint(Level level, LocalPlayer player, Vec3 target, boolean allowSprint) {
        double dx = target.x - player.getX();
        double dz = target.z - player.getZ();
        double dist = Math.hypot(dx, dz);
        if (dist <= 0.82 || dist < 1e-4) {
            stopMovement();
            return;
        }
        double dirX = dx / dist;
        double dirZ = dz / dist;
        float targetYaw = (float) Math.toDegrees(Math.atan2(-dirX, dirZ));
        float yawErr = Math.abs(Mth.wrapDegrees(targetYaw - player.getYRot()));

        boolean canWalk = yawErr <= 72.0f && isMoveDirectionSafe(level, player, dirX, dirZ, false, 1.25, 0.16);
        boolean canSprint = allowSprint && dist > 2.1 && yawErr <= 38.0f
                && isMoveDirectionSafe(level, player, dirX, dirZ, true, 2.05, 0.12);

        if (canWalk || canSprint) {
            moveOverrideActive = true;
            moveOverride = new AutoDojo.MoveOverride(true, false, false, false, false, false, canSprint);
        } else {
            stopMovement();
        }
    }

    private static LaneInfo computePushLane(Level level, LocalPlayer player, Zombie zombie, EdgeInfo edge) {
        double edgeLen = Math.hypot(edge.dirX(), edge.dirZ());
        if (edgeLen < 1e-5) {
            return new LaneInfo(false, -1.0, null, Double.POSITIVE_INFINITY);
        }
        double ex = edge.dirX() / edgeLen;
        double ez = edge.dirZ() / edgeLen;

        double pToZdx = zombie.getX() - player.getX();
        double pToZdz = zombie.getZ() - player.getZ();
        double pToZLen = Math.hypot(pToZdx, pToZdz);
        double alignment = (pToZLen > 1e-5) ? ((pToZdx / pToZLen) * ex + (pToZdz / pToZLen) * ez) : -1.0;

        Vec3 anchor = chooseSafeAnchor(level, player, zombie, ex, ez);
        double anchorDist = (anchor != null) ? horizontalDist(player.position(), anchor) : Double.POSITIVE_INFINITY;
        boolean usable = anchor != null && edge.valid() && edge.distance() <= 8.25;
        return new LaneInfo(usable, alignment, anchor, anchorDist);
    }

    private static Vec3 chooseSafeAnchor(Level level, LocalPlayer player, Zombie zombie, double ex, double ez) {
        double perpX = -ez;
        double perpZ = ex;
        double[] backDists = {2.25, 2.65, 3.05};
        double[] lateralOffsets = {0.0, -0.78, 0.78, -1.18, 1.18};

        Vec3 best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (double back : backDists) {
            for (double lat : lateralOffsets) {
                double ax = zombie.getX() - ex * back + perpX * lat;
                double ay = player.getY();
                double az = zombie.getZ() - ez * back + perpZ * lat;
                if (isAnchorSafe(level, ax, ay, az)) {
                    Vec3 candidate = new Vec3(ax, ay, az);
                    double d = horizontalDist(player.position(), candidate);
                    if (d < bestDist) {
                        bestDist = d;
                        best = candidate;
                    }
                }
            }
        }
        return best;
    }

    private static PlatformSnapshot detectPlatform(Level level, LocalPlayer player) {
        Integer floorY = detectFloorY(level, player);
        if (floorY == null) {
            return null;
        }
        int px = Mth.floor(player.getX());
        int pz = Mth.floor(player.getZ());
        int count = 0;
        double sumX = 0.0;
        double sumZ = 0.0;

        for (int dx = -9; dx <= 9; dx++) {
            for (int dz = -9; dz <= 9; dz++) {
                int x = px + dx;
                int z = pz + dz;
                if (hasSolidFloor(level, x, floorY, z)) {
                    count++;
                    sumX += x + 0.5;
                    sumZ += z + 0.5;
                }
            }
        }
        if (count < 12) {
            return null;
        }
        return new PlatformSnapshot(new Vec3(sumX / count, player.getY(), sumZ / count));
    }

    private static EdgeInfo nearestEdgeInfo(Level level, Vec3 pos, PlatformSnapshot platform) {
        double bestDirX = 0.0;
        double bestDirZ = 1.0;
        double bestDist = Double.POSITIVE_INFINITY;

        for (int i = 0; i < 24; i++) {
            double angle = (2.0 * Math.PI * i) / 24.0;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            double d = distanceToOpenFloor(level, pos, cos, sin);
            if (d < bestDist) {
                bestDist = d;
                bestDirX = cos;
                bestDirZ = sin;
            }
        }
        if (!Double.isInfinite(bestDist)) {
            return new EdgeInfo(bestDirX, bestDirZ, bestDist, true);
        }
        if (platform != null) {
            double dx = pos.x - platform.center().x;
            double dz = pos.z - platform.center().z;
            double len = Math.hypot(dx, dz);
            if (len > 1e-4) {
                return new EdgeInfo(dx / len, dz / len, 8.25, false);
            }
        }
        return new EdgeInfo(0.0, 1.0, 8.25, false);
    }

    private static double distanceToOpenFloor(Level level, Vec3 origin, double dirX, double dirZ) {
        for (double dist = 0.45; dist <= 8.25; dist += 0.35) {
            double sx = origin.x + dirX * dist;
            double sz = origin.z + dirZ * dist;
            if (!hasWalkableFloor(level, sx, origin.y, sz)) {
                return dist;
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    private static boolean isMoveDirectionSafe(Level level, LocalPlayer player, double dirX, double dirZ,
                                               boolean sprinting, double lookAhead, double sideOffset) {
        double px = player.getX();
        double py = player.getY();
        double pz = player.getZ();
        double perpX = -dirZ;
        double perpZ = dirX;
        double[] samples = sprinting ? new double[]{0.45, 0.9, 1.25, lookAhead} : new double[]{0.35, 0.7, lookAhead};
        for (double d : samples) {
            double sx = px + dirX * d;
            double sz = pz + dirZ * d;
            if (!hasWalkableFloor(level, sx, py, sz)) {
                return false;
            }
            if (!hasWalkableFloor(level, sx + perpX * sideOffset, py, sz + perpZ * sideOffset)
                    || !hasWalkableFloor(level, sx - perpX * sideOffset, py, sz - perpZ * sideOffset)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAnchorSafe(Level level, double x, double y, double z) {
        if (!hasWalkableFloor(level, x, y, z)) {
            return false;
        }
        int bx = Mth.floor(x);
        int by = Mth.floor(y);
        int bz = Mth.floor(z);
        return isPassable(level, bx, by, bz) && isPassable(level, bx, by + 1, bz);
    }

    private static boolean hasWalkableFloor(Level level, double x, double y, double z) {
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        int baseBelow = Mth.floor(y) - 1;
        for (int dy = 0; dy >= -2; dy--) {
            if (hasSolidFloor(level, bx, baseBelow + dy, bz)) {
                return true;
            }
        }
        return false;
    }

    private static Integer detectFloorY(Level level, LocalPlayer player) {
        int bx = Mth.floor(player.getX());
        int bz = Mth.floor(player.getZ());
        int py = Mth.floor(player.getY());
        for (int y = py - 1; y >= py - 5; y--) {
            if (hasSolidFloor(level, bx, y, bz)) {
                return y;
            }
        }
        return null;
    }

    private static boolean hasSolidFloor(Level level, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        return !level.getBlockState(pos).getCollisionShape(level, pos, CollisionContext.empty()).isEmpty();
    }

    private static boolean isPassable(Level level, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        return level.getBlockState(pos).getCollisionShape(level, pos, CollisionContext.empty()).isEmpty();
    }

    private static boolean isPotentialForceTarget(LocalPlayer player, Zombie z) {
        if (z == null || !z.isAlive() || z.isRemoved() || z.getHealth() <= 0.0f) {
            return false;
        }
        if (player.distanceToSqr(z) > MAX_TARGET_RANGE * MAX_TARGET_RANGE) {
            return false;
        }
        double dy = z.getY() - player.getY();
        return dy >= -1.2 && Math.abs(dy) <= 2.4;
    }

    private static String resolveForceLabel(Zombie zombie, List<ArmorStand> namedStands) {
        String custom = zombie.getCustomName() != null
                ? EntityScanner.stripFormatting(zombie.getCustomName().getString()).trim()
                : "";
        double mx = zombie.getX();
        double mz = zombie.getZ();
        double minY = zombie.getY() - 1.2;
        double maxY = zombie.getY() + zombie.getBbHeight() + 2.3;

        String bestHolo = null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        for (ArmorStand stand : namedStands) {
            double sy = stand.getY();
            if (sy < minY || sy > maxY) {
                continue;
            }
            double dx = stand.getX() - mx;
            double dz = stand.getZ() - mz;
            double dSq = dx * dx + dz * dz;
            if (dSq >= 0.85) {
                continue;
            }
            String text = EntityScanner.stripFormatting(stand.getName().getString()).trim();
            if (text.isEmpty()) {
                continue;
            }
            // Prefer hologram text containing a signed point number (e.g. "+10 pts", "-20 pts")
            boolean hasPts = text.toLowerCase(Locale.ROOT).contains("pt") || POINT_PATTERN.matcher(text).find();
            double score = (hasPts ? 0.0 : 10.0) + dSq;
            if (score < bestDistSq) {
                bestDistSq = score;
                bestHolo = text;
            }
        }
        if (bestHolo != null && !bestHolo.isEmpty()) {
            return bestHolo;
        }
        if (!custom.isEmpty()) {
            return custom;
        }
        return EntityScanner.stripFormatting(zombie.getName().getString()).trim();
    }

    private static int forcePointValue(Zombie zombie, String label) {
        if (label != null && !label.isEmpty()) {
            String noCommas = label.replace(",", "");
            Matcher m = POINT_PATTERN.matcher(noCommas);
            if (m.find()) {
                try {
                    return Integer.parseInt(m.group());
                } catch (NumberFormatException ignored) {
                }
            }
        }
        Item head = zombie.getItemBySlot(EquipmentSlot.HEAD).getItem();
        if (head == Items.DIAMOND_HELMET) return 30;
        if (head == Items.GOLDEN_HELMET) return 20;
        if (head == Items.IRON_HELMET) return 10;
        return -30;
    }

    private static boolean isNegativeName(String name) {
        return name != null && name.contains("-");
    }

    private static Integer negativeUnderCrosshair(Minecraft client, Set<Integer> negIds) {
        if (client.hitResult instanceof EntityHitResult ehr && ehr.getEntity() instanceof Zombie z) {
            if (negIds.contains(z.getId())) {
                return z.getId();
            }
        }
        return null;
    }

    private static double nearestNegativeDistance(Zombie target, List<Zombie> negs) {
        double best = Double.POSITIVE_INFINITY;
        for (Zombie neg : negs) {
            if (neg.getId() != target.getId()) {
                double d = horizontalDist(target.position(), neg.position());
                if (d < best) {
                    best = d;
                }
            }
        }
        return best;
    }

    private static NegativeRisk negativeConeRisk(Vec3 eye, Vec3 targetCenter, List<Vec3> negCenters, double radius) {
        double dx = targetCenter.x - eye.x;
        double dy = targetCenter.y - eye.y;
        double dz = targetCenter.z - eye.z;
        double lenSq = dx * dx + dy * dy + dz * dz;
        if (lenSq < 1e-5 || negCenters.isEmpty()) {
            return NegativeRisk.NONE;
        }
        for (Vec3 neg : negCenters) {
            double nx = neg.x - eye.x;
            double ny = neg.y - eye.y;
            double nz = neg.z - eye.z;
            double t = Mth.clamp((nx * dx + ny * dy + nz * dz) / lenSq, 0.0, 1.0);
            double cx = eye.x + dx * t;
            double cy = eye.y + dy * t;
            double cz = eye.z + dz * t;
            double horizErr = Math.hypot(neg.x - cx, neg.z - cz);
            double vertErr = (neg.y - cy) * 0.55;
            if (Math.hypot(horizErr, vertErr) <= radius) {
                return NegativeRisk.SWEPT_CONE;
            }
        }
        return NegativeRisk.NONE;
    }

    private static boolean isNearAttackRange(LocalPlayer player, Zombie z) {
        Vec3 closest = EntityScanner.clampToBox(player.getEyePosition(), z.getBoundingBox());
        return player.getEyePosition().distanceTo(closest) <= 3.1 && player.distanceTo(z) <= ATTACK_RANGE;
    }

    private static boolean isOneStepReachable(Level level, LocalPlayer player, Zombie z) {
        if (isNearAttackRange(player, z)) {
            return true;
        }
        if (player.distanceTo(z) > 4.7) {
            return false;
        }
        double dx = z.getX() - player.getX();
        double dz = z.getZ() - player.getZ();
        double len = Math.hypot(dx, dz);
        if (len < 1e-4) {
            return false;
        }
        return isMoveDirectionSafe(level, player, dx / len, dz / len, false, 0.95, 0.12);
    }

    private static Vec3 chestPoint(Zombie z) {
        return new Vec3(z.getX(), z.getY() + z.getBbHeight() * 0.6, z.getZ());
    }

    private static double horizontalDist(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    private static double normalizeEdgeDist(double d) {
        return (Double.isNaN(d) || Double.isInfinite(d)) ? 8.25 : d;
    }

    private static double normalizeNegDist(double d) {
        return (Double.isNaN(d) || Double.isInfinite(d)) ? 8.0 : d;
    }
}
