package com.holdattack.dojo;

import com.holdattack.AutoCombat;
import com.holdattack.AutoMiner;
import com.holdattack.EntityScanner;
import com.holdattack.HoldAttackClient;
import com.holdattack.HoldAttackConfig;
import com.holdattack.mixin.MinecraftAccessor;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Standalone automatic solver for the Crimson Isle Dojo "Discipline" challenge.
 * Works completely independently of Auto-Combat:
 *  - Detects each Zombie's material tier (Wood/Leather, Iron, Gold, Diamond) via armor + hologram.
 *  - Automatically swaps hotbar slot to the exact matching sword.
 *  - In Full Auto mode, smoothly aims (with optional FreeLook + MoveFix) and attacks matching zombies.
 *  - In Swap Only mode, swaps swords automatically while you aim & click manually.
 */
public final class DojoDiscipline {
    private enum Tier {
        WOOD("Wood", Items.WOODEN_SWORD),
        IRON("Iron", Items.IRON_SWORD),
        GOLD("Gold", Items.GOLDEN_SWORD),
        DIAMOND("Diamond", Items.DIAMOND_SWORD);

        final String label;
        final Item swordItem;

        Tier(String label, Item swordItem) {
            this.label = label;
            this.swordItem = swordItem;
        }
    }

    private static final double LOCK_RANGE = 3.8;
    private static final double SWAP_ONLY_RANGE = 5.0;
    private static final double RETURN_ALIGN_EPSILON_DEG = 0.6;

    private static Zombie currentTarget = null;
    private static Tier currentTier = null;
    private static Vec3 currentAimPoint = null;
    private static long nextAttackMs = 0L;
    private static int lastSwapTick = Integer.MIN_VALUE;
    private static boolean callbackRegistered = false;

    private static boolean freeLookActive = false;
    private static boolean returningToCamera = false;
    private static float freeLookYaw = 0.0f;
    private static float freeLookPitch = 0.0f;

    private DojoDiscipline() {
    }

    public static void init() {
        if (callbackRegistered) {
            return;
        }
        callbackRegistered = true;
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            HoldAttackConfig cfg = HoldAttackClient.getConfig();
            if (cfg == null || !cfg.dojoEnabled || !cfg.dojoDiscipline || cfg.dojoDisciplineAutoHit) {
                return InteractionResult.PASS;
            }
            if (AutoDojo.getActiveTrial() != AutoDojo.Trial.DISCIPLINE || !(entity instanceof Zombie z)) {
                return InteractionResult.PASS;
            }
            Minecraft client = Minecraft.getInstance();
            if (client.level == null || client.player == null || player != client.player) {
                return InteractionResult.PASS;
            }
            Tier tier = detectZombieTier(client, client.player, z);
            if (tier == null) {
                return InteractionResult.PASS;
            }
            if (player.getMainHandItem().getItem() == tier.swordItem) {
                return InteractionResult.PASS;
            }
            int slot = AutoDojo.findHotbarSlot(client.player, tier.swordItem);
            if (slot >= 0) {
                AutoDojo.selectHotbarSlot(client, client.player, slot);
                lastSwapTick = client.player.tickCount;
                return InteractionResult.FAIL; // Block wrong-sword hit and swap first!
            }
            return InteractionResult.PASS;
        });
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
        return freeLookActive;
    }

    public static void turnFreeLook(double dx, double dy) {
        freeLookYaw += (float) (dx * 0.15);
        freeLookPitch = Mth.clamp(freeLookPitch + (float) (dy * 0.15), -90.0f, 90.0f);
    }

    public static String getHudStatus() {
        if (currentTarget == null || currentTier == null) {
            return "§7Scanning zombies...";
        }
        return "§a" + currentTier.label + " Zombie";
    }

    private static void engageFreeLook(Minecraft client, HoldAttackConfig cfg) {
        if (cfg == null || !cfg.dojoDisciplineFreeLook || !cfg.dojoDisciplineAutoHit
                || AutoMiner.isFreeLookActive() || AutoCombat.isFreeLookActive()
                || client == null || client.player == null) {
            return;
        }
        if (!freeLookActive) {
            freeLookYaw = client.player.getYRot();
            freeLookPitch = client.player.getXRot();
            freeLookActive = true;
        }
        returningToCamera = false;
    }

    private static void beginSmoothReturn() {
        currentTarget = null;
        currentTier = null;
        currentAimPoint = null;
        nextAttackMs = 0L;
        if (freeLookActive) {
            returningToCamera = true;
        }
    }

    public static void softStop(Minecraft client) {
        if (client == null || client.player == null || client.level == null
                || client.gui.screen() != null || client.gui.overlay() != null) {
            reset(client);
            return;
        }
        beginSmoothReturn();
    }

    public static void reset(Minecraft client) {
        if (freeLookActive) {
            freeLookActive = false;
            if (client != null && client.player != null) {
                client.player.setYRot(freeLookYaw);
                client.player.setXRot(freeLookPitch);
            }
        }
        returningToCamera = false;
        currentTarget = null;
        currentTier = null;
        currentAimPoint = null;
        nextAttackMs = 0L;
        lastSwapTick = Integer.MIN_VALUE;
    }

    public static void onIdleTick(Minecraft client) {
        if (currentTarget != null) {
            beginSmoothReturn();
        }
        if (client == null || client.player == null || client.gui.screen() != null) {
            reset(client);
        }
    }

    public static void onIdleFrame(Minecraft client, HoldAttackConfig cfg, float dt) {
        if (freeLookActive && returningToCamera && client != null && client.player != null) {
            double returnSpeed = (cfg != null) ? Math.max(cfg.combatReturnSpeed, 360.0) : 420.0;
            stepSmoothReturn(client, client.player, returnSpeed, dt);
        }
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            reset(client);
            return;
        }

        if (!cfg.dojoDisciplineFreeLook && freeLookActive) {
            reset(client);
        }

        // Mode A: Swap Only (swaps sword for crosshair zombie or closest zombie in front)
        if (!cfg.dojoDisciplineAutoHit) {
            if (freeLookActive) {
                reset(client);
            }
            Zombie focus = null;
            if (client.hitResult instanceof EntityHitResult ehr && ehr.getEntity() instanceof Zombie z && z.isAlive()) {
                focus = z;
            } else {
                focus = findBestZombie(client, player, SWAP_ONLY_RANGE, true);
            }
            if (focus != null) {
                Tier tier = detectZombieTier(client, player, focus);
                if (tier != null) {
                    currentTarget = focus;
                    currentTier = tier;
                    int slot = AutoDojo.findHotbarSlot(player, tier.swordItem);
                    if (slot >= 0) {
                        AutoDojo.selectHotbarSlot(client, player, slot);
                    }
                    return;
                }
            }
            currentTarget = null;
            currentTier = null;
            return;
        }

        // Mode B: Full Auto (Auto-Swap + Smooth Aim + Auto-Hit)
        Zombie best = findBestZombie(client, player, LOCK_RANGE, false);
        if (best != null) {
            Tier tier = detectZombieTier(client, player, best);
            if (tier != null) {
                int slot = AutoDojo.findHotbarSlot(player, tier.swordItem);
                if (slot >= 0) {
                    currentTarget = best;
                    currentTier = tier;
                    currentAimPoint = computeAimPoint(player.getEyePosition(), best.getBoundingBox());
                    if (player.getInventory().getSelectedSlot() != slot) {
                        AutoDojo.selectHotbarSlot(client, player, slot);
                        lastSwapTick = player.tickCount;
                    }
                    engageFreeLook(client, cfg);
                    return;
                }
            }
        }

        beginSmoothReturn();
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg, float dt) {
        LocalPlayer player = client.player;
        if (player == null || !cfg.dojoDisciplineAutoHit) {
            return;
        }

        if (currentTarget != null) {
            if (!currentTarget.isAlive() || currentTarget.isRemoved()) {
                beginSmoothReturn();
            } else {
                Vec3 eye = player.getEyePosition();
                Vec3 liveAim = computeAimPoint(eye, currentTarget.getBoundingBox());
                if (eye.distanceTo(liveAim) > LOCK_RANGE + 0.3) {
                    beginSmoothReturn();
                } else {
                    currentAimPoint = liveAim;
                    engageFreeLook(client, cfg);
                }
            }
        }

        if (currentTarget != null && currentTier != null && currentAimPoint != null) {
            // Re-verify matching sword slot BEFORE aiming/attacking so we never hit with wrong sword
            int slot = AutoDojo.findHotbarSlot(player, currentTier.swordItem);
            if (slot < 0) {
                beginSmoothReturn();
                return;
            }
            if (player.getInventory().getSelectedSlot() != slot) {
                AutoDojo.selectHotbarSlot(client, player, slot);
                lastSwapTick = player.tickCount;
            }

            Vec3 eye = player.getEyePosition();
            double dx = currentAimPoint.x - eye.x;
            double dy = currentAimPoint.y - eye.y;
            double dz = currentAimPoint.z - eye.z;
            double horiz = Math.sqrt(dx * dx + dz * dz);

            float desiredYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float desiredPitch = (float) Math.toDegrees(-Math.atan2(dy, horiz));

            AutoDojo.smoothAimWithGcd(client, player, desiredYaw, desiredPitch, cfg.dojoAimSpeed, dt, true);

            if (freeLookActive) {
                player.yBob = player.yBobO = player.getYRot();
                player.xBob = player.xBobO = player.getXRot();
            }

            ((MinecraftAccessor) client).invokePick(1.0f);
            ((MinecraftAccessor) client).setMissTime(0);

            // Wait 1 full tick after a hotbar slot swap so Hypixel processes the sword switch before the hit
            if (player.tickCount <= lastSwapTick) {
                return;
            }

            // Only attack when raycast hits OUR exact target AND held item is confirmed matching sword
            if (client.hitResult instanceof EntityHitResult ehr
                    && client.hitResult.getType() == HitResult.Type.ENTITY) {
                Entity hit = ehr.getEntity();
                if (hit == currentTarget && player.getMainHandItem().getItem() == currentTier.swordItem) {
                    tryAttack(client, cfg);
                }
            }
            return;
        }

        if (freeLookActive && returningToCamera) {
            double returnSpeed = Math.max(cfg.combatReturnSpeed, 360.0);
            stepSmoothReturn(client, player, returnSpeed, dt);
        }
    }

    private static void stepSmoothReturn(Minecraft client, LocalPlayer player, double returnSpeed, float dt) {
        if (returnSpeed >= 980.0) {
            player.setYRot(freeLookYaw);
            player.setXRot(freeLookPitch);
            freeLookActive = false;
            returningToCamera = false;
            return;
        }
        float dYaw = Mth.wrapDegrees(freeLookYaw - player.getYRot());
        float dPitch = Mth.clamp(freeLookPitch, -90.0f, 90.0f) - player.getXRot();
        double distDeg = Math.hypot(dYaw, dPitch);
        if (distDeg <= RETURN_ALIGN_EPSILON_DEG || distDeg <= returnSpeed * dt) {
            player.setYRot(freeLookYaw);
            player.setXRot(freeLookPitch);
            freeLookActive = false;
            returningToCamera = false;
            return;
        }
        AutoDojo.smoothAimWithGcd(client, player, freeLookYaw, freeLookPitch, returnSpeed, dt, false);
        if (freeLookActive) {
            player.yBob = player.yBobO = player.getYRot();
            player.xBob = player.xBobO = player.getXRot();
        }
    }

    private static void tryAttack(Minecraft client, HoldAttackConfig cfg) {
        long now = System.currentTimeMillis();
        if (now < nextAttackMs) {
            return;
        }
        ((MinecraftAccessor) client).setMissTime(0);
        ((MinecraftAccessor) client).invokeStartAttack();

        double cps = Math.max(2.0, cfg.dojoDisciplineCps);
        double jitter = ThreadLocalRandom.current().nextDouble(0.88, 1.12);
        long delayMs = Math.max(55L, Math.round(1000.0 / (cps * jitter)));
        nextAttackMs = now + delayMs;
    }

    private static Zombie findBestZombie(Minecraft client, LocalPlayer player, double range, boolean frontConeOnly) {
        AABB box = player.getBoundingBox().inflate(range);
        Vec3 eye = player.getEyePosition();
        List<Zombie> zombies = client.level.getEntitiesOfClass(
                Zombie.class,
                box,
                z -> z.isAlive() && !z.isRemoved() && z.getHealth() > 0.0f
        );

        Zombie best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        float refYaw = freeLookActive ? freeLookYaw : player.getYRot();

        for (Zombie z : zombies) {
            Vec3 aim = computeAimPoint(eye, z.getBoundingBox());
            double dist = eye.distanceTo(aim);
            if (dist > range) {
                continue;
            }
            if (!player.hasLineOfSight(z)) {
                continue;
            }
            Tier tier = detectZombieTier(client, player, z);
            if (tier == null) {
                continue;
            }
            if (AutoDojo.findHotbarSlot(player, tier.swordItem) < 0) {
                continue;
            }

            double dx = aim.x - eye.x;
            double dz = aim.z - eye.z;
            float yawTo = (float) Math.toDegrees(Math.atan2(-dx, dz));
            double angle = Math.abs(Mth.wrapDegrees(yawTo - refYaw));
            if (frontConeOnly && angle > 55.0) {
                continue;
            }

            double hysteresis = (z == currentTarget) ? -1.0 : 0.0;
            double score = hysteresis + dist + angle * 0.015;
            if (score < bestScore) {
                bestScore = score;
                best = z;
            }
        }
        return best;
    }

    private static Tier detectZombieTier(Minecraft client, LocalPlayer player, Zombie zombie) {
        // 1. Check armor & held weapon first (instant, zero latency)
        EquipmentSlot[] slots = {
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                EquipmentSlot.FEET, EquipmentSlot.MAINHAND
        };
        for (EquipmentSlot slot : slots) {
            ItemStack stack = zombie.getItemBySlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            Tier t = tierFromItem(stack.getItem());
            if (t != null) {
                return t;
            }
        }

        // 2. Fallback: inspect SkyBlock floating ArmorStand hologram name
        EntityScanner.ScannedMob inspected = EntityScanner.inspectSingle(client.level, player, zombie);
        if (inspected != null) {
            String name = (inspected.rawDisplayName() + " " + inspected.cleanFilterKey()).toLowerCase(Locale.ROOT);
            if (name.contains("diamond")) return Tier.DIAMOND;
            if (name.contains("gold")) return Tier.GOLD;
            if (name.contains("iron")) return Tier.IRON;
            if (name.contains("wood") || name.contains("leather")) return Tier.WOOD;
        }
        return null;
    }

    private static Tier tierFromItem(Item item) {
        if (item == Items.DIAMOND_HELMET || item == Items.DIAMOND_CHESTPLATE
                || item == Items.DIAMOND_LEGGINGS || item == Items.DIAMOND_BOOTS
                || item == Items.DIAMOND_SWORD) {
            return Tier.DIAMOND;
        }
        if (item == Items.GOLDEN_HELMET || item == Items.GOLDEN_CHESTPLATE
                || item == Items.GOLDEN_LEGGINGS || item == Items.GOLDEN_BOOTS
                || item == Items.GOLDEN_SWORD) {
            return Tier.GOLD;
        }
        if (item == Items.IRON_HELMET || item == Items.IRON_CHESTPLATE
                || item == Items.IRON_LEGGINGS || item == Items.IRON_BOOTS
                || item == Items.IRON_SWORD) {
            return Tier.IRON;
        }
        if (item == Items.LEATHER_HELMET || item == Items.LEATHER_CHESTPLATE
                || item == Items.LEATHER_LEGGINGS || item == Items.LEATHER_BOOTS
                || item == Items.WOODEN_SWORD) {
            return Tier.WOOD;
        }
        return null;
    }

    private static Vec3 computeAimPoint(Vec3 eyePos, AABB box) {
        double insetX = Math.min(0.14, (box.maxX - box.minX) * 0.25);
        double insetZ = Math.min(0.14, (box.maxZ - box.minZ) * 0.25);
        double insetY = Math.min(0.20, (box.maxY - box.minY) * 0.20);

        double x = Mth.clamp(eyePos.x, box.minX + insetX, box.maxX - insetX);
        double y = Mth.clamp(eyePos.y, box.minY + insetY, box.maxY - insetY);
        double z = Mth.clamp(eyePos.z, box.minZ + insetZ, box.maxZ - insetZ);
        return new Vec3(x, y, z);
    }
}
