package com.holdattack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class EntityScanner {
    private static final Pattern FORMATTING_CODES = Pattern.compile("§[0-9a-fk-orA-FK-OR]");
    private static final Pattern SKYBLOCK_LEVEL = Pattern.compile("\\[Lv\\d+\\]\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern SKYBLOCK_HP_TAIL = Pattern.compile("\\s+[\\d.,]+[kKmMbB]?\\s*/\\s*[\\d.,]+[kKmMbB]?.*$");
    private static final Pattern SKYBLOCK_HP_DETECT = Pattern.compile("(\\[Lv\\d+\\]|[\\d.,]+[kKmMbB]?\\s*/\\s*[\\d.,]+[kKmMbB]?|❤)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SKYBLOCK_PET_HOLO = Pattern.compile("\\[Lv\\d+\\]\\s+[A-Za-z0-9_]{2,16}'s\\s+", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_SYMBOLS = Pattern.compile("[^\\p{Alnum}\\s'\\-]+$");

    private static final Set<String> IGNORED_HOLOGRAM_LINES = Set.of(
            "click",
            "right click",
            "left click",
            "click to talk",
            "click to open",
            "click to view",
            "click to trade",
            "armor stand"
    );

    public record ScannedMob(
            LivingEntity entity,
            String entityTypeId,
            String rawDisplayName,
            String cleanFilterKey,
            double distance,
            float health,
            float maxHealth,
            boolean hostile,
            boolean playerSkinMob
    ) {
    }

    private EntityScanner() {
    }

    /**
     * Scans nearby LivingEntity mobs around the player (used by both MobScannerScreen and AutoCombat).
     * Supports standard mobs AND Hypixel SkyBlock player-skin mobs (Dungeon Crypts, Shadow Assassins,
     * Lost Adventurers, NPCs) while skipping real players and invisible Watchdog bots.
     */
    public static List<ScannedMob> scanNearby(
            ClientLevel level,
            LocalPlayer player,
            double radius,
            boolean includeRealPlayers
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
                searchBox.inflate(1.2, 2.8, 1.2),
                stand -> stand.isAlive() && stand.hasCustomName()
        );

        List<LivingEntity> entities = level.getEntitiesOfClass(
                LivingEntity.class,
                searchBox,
                e -> isCandidateEntity(e, player, includeRealPlayers)
        );

        for (LivingEntity mob : entities) {
            Vec3 closest = clampToBox(eyePos, mob.getBoundingBox());
            double dist = eyePos.distanceTo(closest);
            if (dist > radius) {
                continue;
            }
            ScannedMob sm = describeMob(mob, dist, namedStands);
            if (isIgnoredPetOrFakeWither(mob, sm)) {
                continue;
            }
            results.add(sm);
        }

        results.sort(Comparator.comparingDouble(ScannedMob::distance));
        return results;
    }

    /**
     * Resolves clean SkyBlock hologram name + filter key for a single entity (e.g. Crosshair Mob button).
     */
    public static ScannedMob inspectSingle(ClientLevel level, LocalPlayer player, LivingEntity mob) {
        if (level == null || player == null || mob == null) {
            return null;
        }
        AABB box = mob.getBoundingBox().inflate(1.2, 2.8, 1.2);
        List<ArmorStand> namedStands = level.getEntitiesOfClass(
                ArmorStand.class,
                box,
                stand -> stand.isAlive() && stand.hasCustomName()
        );
        Vec3 eyePos = player.getEyePosition();
        double dist = eyePos.distanceTo(clampToBox(eyePos, mob.getBoundingBox()));
        return describeMob(mob, dist, namedStands);
    }

    private static ScannedMob describeMob(LivingEntity mob, double dist, List<ArmorStand> namedStands) {
        String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).toString();
        String baseName = stripFormatting(mob.getName().getString()).trim();
        String holoName = findHologramName(mob, namedStands);
        String displayName = (holoName != null && !holoName.isEmpty()) ? holoName : baseName;
        String filterKey = extractFilterKey(displayName, baseName, typeId);

        boolean playerSkinMob = mob instanceof Player;
        boolean hasHpHolo = holoName != null && SKYBLOCK_HP_DETECT.matcher(holoName).find();
        boolean isPlayerPet = holoName != null && SKYBLOCK_PET_HOLO.matcher(holoName).find();
        boolean isFakeOrPetWither = (mob instanceof WitherBoss) && !hasHpHolo && baseName.equalsIgnoreCase("wither");
        // Standard vanilla hostiles OR SkyBlock player-skin combat mobs that have a [Lv]/HP hologram
        boolean hostile = !isPlayerPet && !isFakeOrPetWither && ((mob instanceof Enemy) || (playerSkinMob && hasHpHolo));

        return new ScannedMob(
                mob,
                typeId,
                displayName,
                filterKey,
                dist,
                mob.getHealth(),
                mob.getMaxHealth(),
                hostile,
                playerSkinMob
        );
    }

    private static boolean isIgnoredPetOrFakeWither(LivingEntity mob, ScannedMob sm) {
        if (sm != null && SKYBLOCK_PET_HOLO.matcher(sm.rawDisplayName()).find()) {
            return true;
        }
        if (mob instanceof WitherBoss) {
            boolean hasHpHolo = sm != null && SKYBLOCK_HP_DETECT.matcher(sm.rawDisplayName()).find();
            if (!hasHpHolo && (sm == null || sm.rawDisplayName().equalsIgnoreCase("wither"))) {
                return true;
            }
        }
        return false;
    }

    public static boolean isCandidateEntity(LivingEntity e, LocalPlayer player, boolean includeRealPlayers) {
        if (e == null || e == player || !e.isAlive() || e.isSpectator()) {
            return false;
        }
        if (e instanceof ArmorStand) {
            return false;
        }
        if (e.getHealth() <= 0.0f) {
            return false;
        }
        if (e instanceof WitherBoss wither) {
            // Ignore invisible bossbar withers and shrunken Wither Pets / Witherborn mini-withers
            if (wither.isInvisible() || wither.getInvulnerableTicks() > 0 || wither.getScale() < 0.6f) {
                return false;
            }
        }
        if (e instanceof Player) {
            // Never target invisible player entities (protects against invisible anti-cheat bots)
            if (e.isInvisible()) {
                return false;
            }
            if (!includeRealPlayers && !isFakePlayerEntity(e)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Distinguishes Hypixel Dungeon player-skin mobs & NPCs from real online-mode players.
     * Real Mojang players have UUID version 4 and appear in the server's tab-list PlayerInfo map.
     */
    public static boolean isFakePlayerEntity(LivingEntity entity) {
        UUID uuid = entity.getUUID();
        if (uuid.version() != 4) {
            return true;
        }
        var conn = Minecraft.getInstance().getConnection();
        return conn != null && conn.getPlayerInfo(uuid) == null;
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
        // Allow stands up to 1.5 blocks below feet (short SkyBlock mobs like Wolves/Spiders/Slimes)
        double minY = mob.getY() - 1.5;
        double maxY = mob.getY() + mob.getBbHeight() + 2.1;

        String bestText = null;
        double bestScore = Double.POSITIVE_INFINITY;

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

            String text = stripFormatting(stand.getName().getString()).trim();
            if (text.isEmpty()) {
                continue;
            }
            String lower = text.toLowerCase(Locale.ROOT);
            if (IGNORED_HOLOGRAM_LINES.contains(lower)) {
                continue;
            }

            // Strongly prefer holograms containing SkyBlock [Lv]/HP tags over secondary lines
            boolean isMobTag = SKYBLOCK_HP_DETECT.matcher(text).find();
            double score = (isMobTag ? 0.0 : 10.0) + dSq;
            if (score < bestScore) {
                bestScore = score;
                bestText = text;
            }
        }
        return bestText;
    }

    public static Vec3 clampToBox(Vec3 point, AABB box) {
        double x = Math.max(box.minX, Math.min(point.x, box.maxX));
        double y = Math.max(box.minY, Math.min(point.y, box.maxY));
        double z = Math.max(box.minZ, Math.min(point.z, box.maxZ));
        return new Vec3(x, y, z);
    }
}
