package com.holdattack;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class HoldAttackConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("holdattack.json");

    // AutoClicker settings
    public boolean enabled = true;
    public double minCps = 10.0;
    public double maxCps = 14.0;
    public boolean breakBlocks = true;
    public boolean weaponOnly = false;
    public boolean respectAttackCooldown = false;

    // Auto-Miner settings
    public boolean minerEnabled = false;
    public boolean minerFreeLook = true;
    public boolean minerMovementFix = true;
    public boolean minerThroughBlocks = true;
    public boolean minerWorkInChat = true;
    public boolean prioritizeTitanium = true;
    public boolean minerHud = true;
    public double minerRange = 4.5;
    public double minerAimSpeed = 220.0;
    public int minerFov = 180;
    public int recentCutoff = 5;

    // Miner Failsafe settings
    public boolean failsafeEnabled = true;
    public boolean failsafeAlarm = true;
    public double failsafeVolume = 0.35;
    public boolean failsafeLookAround = true;
    public boolean failsafeAutoChat = true;
    public String failsafeChatMessage = "huh";
    public boolean failsafeDetectTeleport = true;
    public boolean failsafeDetectRotation = true;
    public double failsafeTpDistance = 4.0;

    // Block filters
    public boolean filterMithril = true;
    public boolean filterTitanium = true;
    public boolean filterGemstones = false;
    public boolean filterGold = false;
    public boolean filterOres = false;
    public boolean filterStone = false;
    public boolean filterCustom = true;
    public List<String> customBlocks = new ArrayList<>();

    // Auto-Combat (FreeLook Mob Targeting) settings
    public boolean combatEnabled = false;
    public boolean combatFreeLook = true;
    public boolean combatMovementFix = true;
    public boolean combatHoldToActivate = false;
    public boolean combatRequireLos = true;
    public boolean combatWeaponOnly = false;
    public boolean combatRespectCooldown = false;
    public boolean combatHud = true;
    public int combatTargetMode = 0; // 0 = Hostiles + Custom, 1 = Custom Only, 2 = All Living Mobs
    public double combatRange = 3.5;
    public double combatAimSpeed = 240.0;
    public double combatReturnSpeed = 420.0;
    public int combatFov = 120;
    public double combatCps = 9.0;
    public List<String> customMobs = new ArrayList<>();

    // Auto-Dojo settings
    public boolean dojoEnabled = false;
    public boolean dojoForce = true;
    public boolean dojoForceAutoMove = true;
    public boolean dojoControl = true;
    public boolean dojoMastery = true;
    public boolean dojoDiscipline = true;
    public boolean dojoSwiftness = false; // Beta, OFF by default
    public boolean dojoDisciplineAutoHit = true;
    public boolean dojoDisciplineFreeLook = true;
    public boolean dojoHud = true;
    public double dojoAimSpeed = 360.0;
    public double dojoDisciplineCps = 9.0;
    public int dojoMasteryPingMs = 140;
    public double dojoControlLeadTicks = 4.5;
    public int dojoForceTrial = 0; // 0 = Auto (Scoreboard+Chat), 1..5 = Force Test

    // SkyBlock Solvers & Automation settings (unified from autoexperiments.json)
    public boolean autoExperiments = true;
    public boolean autoCloseExperiments = true;
    public long autoExperimentsDelay = 100L;
    public boolean bazaarTrackerEnabled = true;
    public boolean autoForgeEnabled = true;
    public boolean autoSellEnabled = true;

    // Status HUD overlay settings
    public boolean hudEnabled = true;
    public boolean hudShowAllModules = true;
    public double hudXFrac = 0.012;
    public double hudYFrac = 0.28;

    // Storage Overview (/bp, /ec, /storage) settings
    public boolean storageOverlayEnabled = true;
    public int storageOverlayColumns = 3;
    public boolean storageRetainScroll = true;

    private transient Set<Block> customBlockCache = new HashSet<>();

    public static HoldAttackConfig load() {
        HoldAttackConfig config = new HoldAttackConfig();
        String rawJson = null;
        if (Files.exists(CONFIG_PATH)) {
            try {
                rawJson = Files.readString(CONFIG_PATH);
                HoldAttackConfig loaded = GSON.fromJson(rawJson, HoldAttackConfig.class);
                if (loaded != null) {
                    config = loaded;
                }
            } catch (Exception ignored) {
            }
        }
        if (rawJson == null || !rawJson.contains("\"autoExperiments\"")) {
            migrateLegacyAutoExperiments(config);
        }
        config.sanitize();
        config.save();
        return config;
    }

    private static void migrateLegacyAutoExperiments(HoldAttackConfig config) {
        Path legacyPath = FabricLoader.getInstance().getConfigDir().resolve("autoexperiments.json");
        if (!Files.exists(legacyPath)) {
            return;
        }
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(legacyPath)).getAsJsonObject();
            if (obj.has("autoExperiments")) config.autoExperiments = obj.get("autoExperiments").getAsBoolean();
            if (obj.has("autoCloseExperiments")) config.autoCloseExperiments = obj.get("autoCloseExperiments").getAsBoolean();
            if (obj.has("autoExperimentsDelay")) config.autoExperimentsDelay = obj.get("autoExperimentsDelay").getAsLong();
            if (obj.has("bazaarTrackerEnabled")) config.bazaarTrackerEnabled = obj.get("bazaarTrackerEnabled").getAsBoolean();
            if (obj.has("autoForgeEnabled")) config.autoForgeEnabled = obj.get("autoForgeEnabled").getAsBoolean();
            if (obj.has("autoSellEnabled")) config.autoSellEnabled = obj.get("autoSellEnabled").getAsBoolean();
        } catch (Exception ignored) {
        }
    }

    public void sanitize() {
        minCps = clampAndStep(minCps, 1.0, 20.0, 2.0);
        maxCps = clampAndStep(maxCps, 1.0, 20.0, 2.0);
        if (minCps > maxCps) {
            maxCps = minCps;
        }

        minerRange = clampAndStep(minerRange, 2.0, 5.0, 10.0);
        minerAimSpeed = clampStepSize(minerAimSpeed, 40.0, 720.0, 20.0);
        if (minerFov < 30) minerFov = 30;
        if (minerFov > 360) minerFov = 360;
        if (recentCutoff < 0) recentCutoff = 0;
        if (recentCutoff > 15) recentCutoff = 15;

        failsafeVolume = clampAndStep(failsafeVolume, 0.0, 1.0, 20.0);
        failsafeTpDistance = clampAndStep(failsafeTpDistance, 2.5, 10.0, 2.0);
        if (failsafeChatMessage == null || failsafeChatMessage.isBlank()) {
            failsafeChatMessage = "huh";
        } else {
            failsafeChatMessage = failsafeChatMessage.trim();
            if (failsafeChatMessage.length() > 32) {
                failsafeChatMessage = failsafeChatMessage.substring(0, 32);
            }
        }

        combatRange = clampAndStep(combatRange, 2.5, 4.5, 10.0);
        combatAimSpeed = clampStepSize(combatAimSpeed, 60.0, 720.0, 20.0);
        combatReturnSpeed = clampStepSize(combatReturnSpeed, 60.0, 1000.0, 20.0);
        if (combatFov < 30) combatFov = 30;
        if (combatFov > 360) combatFov = 360;
        combatCps = clampAndStep(combatCps, 2.0, 16.0, 2.0);
        if (combatTargetMode < 0 || combatTargetMode > 2) combatTargetMode = 0;

        dojoAimSpeed = clampStepSize(dojoAimSpeed, 120.0, 720.0, 20.0);
        dojoDisciplineCps = clampAndStep(dojoDisciplineCps, 4.0, 14.0, 2.0);
        if (dojoMasteryPingMs < 0) dojoMasteryPingMs = 0;
        if (dojoMasteryPingMs > 350) dojoMasteryPingMs = 350;
        dojoControlLeadTicks = clampAndStep(dojoControlLeadTicks, 0.0, 10.0, 4.0);
        if (dojoForceTrial < 0 || dojoForceTrial > 5) dojoForceTrial = 0;

        autoExperimentsDelay = Math.max(0L, Math.min(2000L, autoExperimentsDelay));

        hudXFrac = Math.max(0.0, Math.min(1.0, Double.isNaN(hudXFrac) ? 0.012 : hudXFrac));
        hudYFrac = Math.max(0.0, Math.min(1.0, Double.isNaN(hudYFrac) ? 0.28 : hudYFrac));

        if (storageOverlayColumns < 2 || storageOverlayColumns > 4) {
            storageOverlayColumns = 3;
        }

        if (customBlocks == null) {
            customBlocks = new ArrayList<>();
        }
        Set<String> dedupedBlocks = new LinkedHashSet<>();
        for (String raw : customBlocks) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            Identifier id = Identifier.tryParse(raw.trim());
            if (id != null) {
                dedupedBlocks.add(id.toString());
            }
        }
        customBlocks = new ArrayList<>(dedupedBlocks);
        rebuildCustomBlockCache();

        if (customMobs == null) {
            customMobs = new ArrayList<>();
        }
        Set<String> dedupedMobs = new LinkedHashSet<>();
        for (String raw : customMobs) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            dedupedMobs.add(raw.trim().toLowerCase(Locale.ROOT));
        }
        customMobs = new ArrayList<>(dedupedMobs);
    }

    public void rebuildCustomBlockCache() {
        if (customBlockCache == null) {
            customBlockCache = new HashSet<>();
        }
        customBlockCache.clear();
        if (customBlocks == null) {
            return;
        }
        for (String raw : customBlocks) {
            Identifier id = Identifier.tryParse(raw);
            if (id != null) {
                BuiltInRegistries.BLOCK.getOptional(id).ifPresent(b -> {
                    if (!b.defaultBlockState().isAir() && b != Blocks.BEDROCK) {
                        customBlockCache.add(b);
                    }
                });
            }
        }
    }

    public boolean hasCustomBlock(Block b) {
        if (customBlockCache == null) {
            rebuildCustomBlockCache();
        }
        return customBlockCache.contains(b);
    }

    public boolean isCustomBlockId(String id) {
        return customBlocks != null && customBlocks.contains(id);
    }

    public boolean toggleCustomBlock(String id, Block block) {
        if (customBlocks == null) {
            customBlocks = new ArrayList<>();
        }
        if (customBlockCache == null) {
            rebuildCustomBlockCache();
        }
        if (customBlocks.contains(id)) {
            customBlocks.remove(id);
            customBlockCache.remove(block);
            save();
            return false;
        }
        customBlocks.add(id);
        if (!block.defaultBlockState().isAir() && block != Blocks.BEDROCK) {
            customBlockCache.add(block);
        }
        save();
        return true;
    }

    public void clearCustomBlocks() {
        if (customBlocks == null) {
            customBlocks = new ArrayList<>();
        } else {
            customBlocks.clear();
        }
        if (customBlockCache != null) {
            customBlockCache.clear();
        }
        save();
    }

    public boolean isCustomMob(String key) {
        if (customMobs == null || key == null) {
            return false;
        }
        return customMobs.contains(key.trim().toLowerCase(Locale.ROOT));
    }

    public boolean toggleCustomMob(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        if (customMobs == null) {
            customMobs = new ArrayList<>();
        }
        String norm = key.trim().toLowerCase(Locale.ROOT);
        if (customMobs.contains(norm)) {
            customMobs.remove(norm);
            save();
            return false;
        }
        customMobs.add(norm);
        save();
        return true;
    }

    public void clearCustomMobs() {
        if (customMobs == null) {
            customMobs = new ArrayList<>();
        } else {
            customMobs.clear();
        }
        save();
    }

    private static double clampAndStep(double value, double min, double max, double invStep) {
        if (Double.isNaN(value) || value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return Math.round(value * invStep) / invStep;
    }

    private static double clampStepSize(double value, double min, double max, double step) {
        if (Double.isNaN(value) || value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return Math.round(value / step) * step;
    }

    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(this));
        } catch (IOException ignored) {
        }
    }
}
