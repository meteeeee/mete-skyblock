package com.holdattack;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class EntityScanner {
    private static final Pattern FORMATTING_CODES = Pattern.compile("§[0-9a-fk-orA-FK-OR]");
    private static final Pattern SKYBLOCK_LEVEL = Pattern.compile("\\[Lv\\d+\\]\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern SKYBLOCK_HP_TAIL = Pattern.compile("\\s+[\\d.,]+[kKmMbB]?\\s*/\\s*[\\d.,]+[kKmMbB]?.*$");
    private static final Pattern TRAILING_SYMBOLS = Pattern.compile("[^\\p{Alnum}\\s'\\-]+$");

    public record ScannedMob(
            LivingEntity entity,
            String entityTypeId,
            String rawDisplayName,
            String cleanFilterKey,
            double distance,
            float health,
            float maxHealth,
            boolean hostile
    ) {
    }

    private EntityScanner() {
    }

    /**
     * Scans nearby LivingEntity mobs around the player (used by both MobScannerScreen and AutoCombat).
     * Resolves Hypixel SkyBlock floating ArmorStand nametags when present.
     */
    public static List<ScannedMob> scanNearby(
            ClientLevel level,
            LocalPlayer player,
            double radius,
            boolean includePlayers
    ) {
        List<ScannedMob> results = new ArrayList<>();
        if (level == null || player == null) {
            return results;
        }

        AABB searchBox = player.getBoundingBox().inflate(radius);
        Vec3 eyePos = player.getEyePosition();

        // Collect named armor stands once so hologram matching is fast
        List<ArmorStand> namedStands = level.getEntitiesOfClass(
                ArmorStand.class,
                searchBox.inflate(1.0, 2.5, 1.0),
                stand -> stand.isAlive() && stand.hasCustomName()
        );

        List<LivingEntity> entities = level.getEntitiesOfClass(
                LivingEntity.class,
                searchBox,
                e -> isCandidateEntity(e, player, includePlayers)
        );

        for (LivingEntity mob : entities) {
            Vec3 closest = clampToBox(eyePos, mob.getBoundingBox());
            double dist = eyePos.distanceTo(closest);
            if (dist > radius) {
                continue;
            }

            String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString();
            String baseName = stripFormatting(mob.getName().getString()).trim();
            String holoName = findHologramName(mob, namedStands);
            String displayName = (holoName != null && !holoName.isEmpty()) ? holoName : baseName;
            String filterKey = extractFilterKey(displayName, baseName, typeId);

            results.add(new ScannedMob(
                    mob,
                    typeId,
                    displayName,
                    filterKey,
                    dist,
                    mob.getHealth(),
                    mob.getMaxHealth(),
                    mob instanceof Enemy
            ));
        }

        results.sort(Comparator.comparingDouble(ScannedMob::distance));
        return results;
    }

    public static boolean isCandidateEntity(LivingEntity e, LocalPlayer player, boolean includePlayers) {
        if (e == null || e == player || !e.isAlive() || e.isSpectator()) {
            return false;
        }
        if (e instanceof ArmorStand) {
            return false;
        }
        if (!includePlayers && e instanceof Player) {
            return false;
        }
        if (e.getHealth() <= 0.0f) {
            return false;
        }
        return true;
    }

    public static boolean matchesCombatFilter(ScannedMob mob, HoldAttackConfig cfg) {
        if (mob == null || cfg == null) {
            return false;
        }
        return switch (cfg.combatTargetMode) {
            case 0 -> mob.hostile() || matchesCustomMob(mob, cfg); // Hostiles + Custom
            case 1 -> matchesCustomMob(mob, cfg);                  // Custom Only
            default -> true;                                       // All Living Mobs
        };
    }

    public static boolean matchesCustomMob(ScannedMob mob, HoldAttackConfig cfg) {
        if (cfg.customMobs == null || cfg.customMobs.isEmpty()) {
            return false;
        }
        String typeLower = mob.entityTypeId().toLowerCase(Locale.ROOT);
        String nameLower = mob.rawDisplayName().toLowerCase(Locale.ROOT);
        String keyLower = mob.cleanFilterKey().toLowerCase(Locale.ROOT);

        for (String rawFilter : cfg.customMobs) {
            if (rawFilter == null || rawFilter.isBlank()) {
                continue;
            }
            String f = rawFilter.trim().toLowerCase(Locale.ROOT);
            if (typeLower.equals(f) || typeLower.endsWith(":" + f)) {
                return true;
            }
            if (keyLower.contains(f) || nameLower.contains(f)) {
                return true;
            }
        }
        return false;
    }

    public static String extractFilterKey(String displayName, String baseName, String typeId) {
        String cleaned = stripFormatting(displayName == null ? "" : displayName);
        cleaned = SKYBLOCK_LEVEL.matcher(cleaned).replaceAll("");
        cleaned = SKYBLOCK_HP_TAIL.matcher(cleaned).replaceAll("");
        cleaned = TRAILING_SYMBOLS.matcher(cleaned).replaceAll("").trim();

        if (cleaned.length() >= 2) {
            return cleaned.toLowerCase(Locale.ROOT);
        }
        String fallback = stripFormatting(baseName == null ? "" : baseName).trim();
        if (!fallback.isEmpty()) {
            return fallback.toLowerCase(Locale.ROOT);
        }
        return typeId.toLowerCase(Locale.ROOT);
    }

    public static String stripFormatting(String s) {
        if (s == null) {
            return "";
        }
        return FORMATTING_CODES.matcher(s).replaceAll("");
    }

    private static String findHologramName(LivingEntity mob, List<ArmorStand> namedStands) {
        if (namedStands.isEmpty()) {
            return null;
        }
        double mx = mob.getX();
        double mz = mob.getZ();
        double minY = mob.getY();
        double maxY = mob.getY() + mob.getBbHeight() + 1.85;

        ArmorStand best = null;
        double bestDistSq = 0.75; // ~0.86 blocks horizontally

        for (ArmorStand stand : namedStands) {
            double sy = stand.getY();
            if (sy < minY || sy > maxY) {
                continue;
            }
            double dx = stand.getX() - mx;
            double dz = stand.getZ() - mz;
            double dSq = dx * dx + dz * dz;
            if (dSq < bestDistSq) {
                String text = stripFormatting(stand.getName().getString()).trim();
                if (!text.isEmpty() && !text.equalsIgnoreCase("Armor Stand")) {
                    bestDistSq = dSq;
                    best = stand;
                }
            }
        }
        return best != null ? stripFormatting(best.getName().getString()).trim() : null;
    }

    public static Vec3 clampToBox(Vec3 point, AABB box) {
        double x = Math.max(box.minX, Math.min(point.x, box.maxX));
        double y = Math.max(box.minY, Math.min(point.y, box.maxY));
        double z = Math.max(box.minZ, Math.min(point.z, box.maxZ));
        return new Vec3(x, y, z);
    }
}
