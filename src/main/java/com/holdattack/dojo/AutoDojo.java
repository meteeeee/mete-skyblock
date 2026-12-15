package com.holdattack.dojo;

import com.holdattack.EntityScanner;
import com.holdattack.HoldAttackConfig;
import com.holdattack.mixin.MultiPlayerGameModeAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

import java.util.Collection;
import java.util.Locale;

public final class AutoDojo {
    public enum Trial {
        NONE("None"),
        FORCE("Force"),
        CONTROL("Control"),
        MASTERY("Mastery"),
        DISCIPLINE("Discipline"),
        SWIFTNESS("Swiftness"),
        STAMINA("Stamina"),
        TENACITY("Tenacity");

        private final String displayName;

        Trial(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }

    public record MoveOverride(
            boolean forward,
            boolean backward,
            boolean left,
            boolean right,
            boolean jump,
            boolean sneak,
            boolean sprint
    ) {
        public static final MoveOverride NONE = new MoveOverride(false, false, false, false, false, false, false);
    }

    private static Trial detectedTrial = Trial.NONE;
    private static Trial activeTrial = Trial.NONE;
    private static Trial chatDetectedTrial = Trial.NONE;
    private static long chatDetectTimestampMs = 0L;
    private static long lastFrameNs = 0L;

    private static boolean lastRawSneak = false;
    private static boolean sneakTapPending = false;

    // Shared sub-GCD remainder accumulators for smooth turns
    private static double yawRemainder = 0.0;
    private static double pitchRemainder = 0.0;

    private AutoDojo() {
    }

    public static Trial getDetectedTrial() {
        return detectedTrial;
    }

    public static Trial getActiveTrial() {
        return activeTrial;
    }

    public static boolean isActive() {
        return activeTrial != Trial.NONE;
    }

    public static boolean isFreeLookActive() {
        return DojoDiscipline.isFreeLookActive();
    }

    public static float getFreeLookYaw() {
        return DojoDiscipline.getFreeLookYaw();
    }

    public static float getFreeLookPitch() {
        return DojoDiscipline.getFreeLookPitch();
    }

    public static boolean shouldFixMovement() {
        return DojoDiscipline.shouldFixMovement();
    }

    public static void turnFreeLook(double dx, double dy) {
        DojoDiscipline.turnFreeLook(dx, dy);
    }

    public static void observeRawSneak(boolean rawShiftDown) {
        if (rawShiftDown && !lastRawSneak) {
            sneakTapPending = true;
        }
        lastRawSneak = rawShiftDown;
    }

    public static boolean consumeSneakTap() {
        if (sneakTapPending) {
            sneakTapPending = false;
            return true;
        }
        return false;
    }

    public static void clearSneakTap() {
        sneakTapPending = false;
    }

    public static boolean hasMovementOverride() {
        if (activeTrial == Trial.FORCE) {
            return DojoForce.hasMoveOverride();
        }
        if (activeTrial == Trial.SWIFTNESS) {
            return DojoSwiftness.hasMoveOverride();
        }
        return false;
    }

    public static MoveOverride getMoveOverride() {
        if (activeTrial == Trial.FORCE) {
            return DojoForce.getMoveOverride();
        }
        if (activeTrial == Trial.SWIFTNESS) {
            return DojoSwiftness.getMoveOverride();
        }
        return MoveOverride.NONE;
    }

    public static String getHudStatus(HoldAttackConfig cfg) {
        if (cfg == null || !cfg.dojoEnabled || !cfg.dojoHud || activeTrial == Trial.NONE) {
            return null;
        }
        String prefix = (cfg.dojoForceTrial > 0)
                ? "§6Dojo [TEST:" + activeTrial.displayName() + "]"
                : "§6Auto-Dojo";
        return prefix + " §7• " + getShortDetail(cfg);
    }

    public static String getShortDetail(HoldAttackConfig cfg) {
        if (activeTrial == Trial.NONE) {
            if (detectedTrial != Trial.NONE) {
                return "§e" + detectedTrial.displayName() + " §7(Off)";
            }
            return "§7Ready";
        }
        String detail = switch (activeTrial) {
            case FORCE -> DojoForce.getHudStatus();
            case CONTROL -> DojoControl.getHudStatus();
            case MASTERY -> DojoMastery.getHudStatus();
            case DISCIPLINE -> DojoDiscipline.getHudStatus();
            case SWIFTNESS -> DojoSwiftness.getHudStatus();
            case STAMINA, TENACITY -> "§7Manual trial";
            case NONE -> "";
        };
        return "§e" + activeTrial.displayName() + " §7• " + detail;
    }

    public static void onChatMessage(String rawText) {
        if (rawText == null || rawText.isEmpty()) {
            return;
        }
        String clean = EntityScanner.stripFormatting(rawText).trim();
        String lower = clean.toLowerCase(Locale.ROOT);
        if (lower.contains("test of ") && lower.contains("objectives")) {
            Trial parsed = matchTrialName(lower);
            if (parsed != Trial.NONE) {
                chatDetectedTrial = parsed;
                chatDetectTimestampMs = System.currentTimeMillis();
            }
        } else if (lower.contains("your rank:")) {
            chatDetectedTrial = Trial.NONE;
            chatDetectTimestampMs = 0L;
        }
    }

    public static void onBlockUpdate(BlockPos pos, BlockState state) {
        if (pos == null || state == null) {
            return;
        }
        if (activeTrial == Trial.MASTERY) {
            DojoMastery.onBlockUpdate(pos, state);
        } else if (activeTrial == Trial.SWIFTNESS) {
            DojoSwiftness.onBlockUpdate(pos, state);
        }
    }

    public static void onWorldChange(Minecraft client) {
        chatDetectedTrial = Trial.NONE;
        chatDetectTimestampMs = 0L;
        detectedTrial = Trial.NONE;
        resetAll(client);
    }

    public static void resetAll(Minecraft client) {
        if (activeTrial != Trial.NONE || DojoForce.hasMoveOverride()
                || DojoDiscipline.isFreeLookActive()
                || DojoMastery.isDrawingBow() || DojoSwiftness.hasMoveOverride()) {
            DojoForce.reset();
            DojoControl.reset();
            DojoMastery.reset(client);
            DojoDiscipline.reset(client);
            DojoSwiftness.reset();
        }
        activeTrial = Trial.NONE;
        sneakTapPending = false;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        if (cfg == null || client == null || client.player == null || client.level == null) {
            detectedTrial = Trial.NONE;
            resetAll(client);
            return;
        }

        // Always update detected trial so the GUI status line reflects reality even before toggling Auto Dojo ON
        detectedTrial = detectActiveTrial(client.level);

        if (!cfg.dojoEnabled || client.gameMode == null) {
            resetAll(client);
            return;
        }

        // Pause cleanly if a screen or overlay is open
        if (client.gui.screen() != null || client.gui.overlay() != null) {
            resetAll(client);
            return;
        }

        Trial resolved = resolveRequestedTrial(cfg, detectedTrial);
        if (resolved != activeTrial) {
            switchTrial(client, activeTrial, resolved);
            activeTrial = resolved;
            clearSneakTap();
        }

        switch (activeTrial) {
            case FORCE -> DojoForce.onTick(client, cfg);
            case CONTROL -> DojoControl.onTick(client, cfg);
            case MASTERY -> DojoMastery.onTick(client, cfg);
            case DISCIPLINE -> DojoDiscipline.onTick(client, cfg);
            case SWIFTNESS -> DojoSwiftness.onTick(client, cfg);
            case STAMINA, TENACITY, NONE -> {
                // Still let Discipline finish smooth head return if it was just unlocked
                DojoDiscipline.onIdleTick(client);
            }
        }
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg) {
        long nowNs = System.nanoTime();
        float dt = (lastFrameNs == 0L) ? 0.016f : Math.min(0.1f, (nowNs - lastFrameNs) / 1_000_000_000.0f);
        lastFrameNs = nowNs;

        if (cfg == null || !cfg.dojoEnabled
                || client == null || client.player == null || client.level == null || client.gameMode == null
                || client.gui.screen() != null || client.gui.overlay() != null) {
            return;
        }

        switch (activeTrial) {
            case FORCE -> DojoForce.onFrame(client, cfg, dt);
            case CONTROL -> DojoControl.onFrame(client, cfg, dt);
            case MASTERY -> DojoMastery.onFrame(client, cfg, dt);
            case DISCIPLINE -> DojoDiscipline.onFrame(client, cfg, dt);
            case SWIFTNESS -> DojoSwiftness.onFrame(client, cfg, dt);
            case STAMINA, TENACITY, NONE -> DojoDiscipline.onIdleFrame(client, cfg, dt);
        }
    }

    private static Trial resolveRequestedTrial(HoldAttackConfig cfg, Trial detected) {
        if (cfg.dojoForceTrial > 0) {
            return switch (cfg.dojoForceTrial) {
                case 1 -> cfg.dojoForce ? Trial.FORCE : Trial.NONE;
                case 2 -> cfg.dojoControl ? Trial.CONTROL : Trial.NONE;
                case 3 -> cfg.dojoMastery ? Trial.MASTERY : Trial.NONE;
                case 4 -> cfg.dojoDiscipline ? Trial.DISCIPLINE : Trial.NONE;
                case 5 -> cfg.dojoSwiftness ? Trial.SWIFTNESS : Trial.NONE;
                default -> Trial.NONE;
            };
        }
        return switch (detected) {
            case FORCE -> cfg.dojoForce ? Trial.FORCE : Trial.NONE;
            case CONTROL -> cfg.dojoControl ? Trial.CONTROL : Trial.NONE;
            case MASTERY -> cfg.dojoMastery ? Trial.MASTERY : Trial.NONE;
            case DISCIPLINE -> cfg.dojoDiscipline ? Trial.DISCIPLINE : Trial.NONE;
            case SWIFTNESS -> cfg.dojoSwiftness ? Trial.SWIFTNESS : Trial.NONE;
            case STAMINA, TENACITY -> detected;
            case NONE -> Trial.NONE;
        };
    }

    private static void switchTrial(Minecraft client, Trial prev, Trial next) {
        if (prev == Trial.FORCE) DojoForce.reset();
        if (prev == Trial.CONTROL) DojoControl.reset();
        if (prev == Trial.MASTERY) DojoMastery.reset(client);
        if (prev == Trial.DISCIPLINE) DojoDiscipline.softStop(client);
        if (prev == Trial.SWIFTNESS) DojoSwiftness.reset();
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
    }

    private static Trial detectActiveTrial(ClientLevel level) {
        ScoreboardScan scan = scanScoreboard(level);
        if (scan.trial != Trial.NONE) {
            chatDetectedTrial = scan.trial;
            chatDetectTimestampMs = System.currentTimeMillis();
            return scan.trial;
        }
        if (chatDetectedTrial != Trial.NONE) {
            long ageMs = System.currentTimeMillis() - chatDetectTimestampMs;
            if (scan.hasDojoContext || ageMs <= 8000L) {
                return chatDetectedTrial;
            }
            chatDetectedTrial = Trial.NONE;
            chatDetectTimestampMs = 0L;
        }
        return Trial.NONE;
    }

    /**
     * Reads Hypixel SkyBlock's sidebar scoreboard to identify active Dojo trials.
     * Supports both 26.3 PlayerScoreEntry.display() components and PlayerTeam-formatted entries.
     */
    public static Trial detectTrialFromScoreboard(ClientLevel level) {
        return scanScoreboard(level).trial;
    }

    private record ScoreboardScan(Trial trial, boolean hasDojoContext) {
    }

    private static ScoreboardScan scanScoreboard(ClientLevel level) {
        if (level == null) {
            return new ScoreboardScan(Trial.NONE, false);
        }
        Scoreboard scoreboard = level.getScoreboard();
        Objective sidebar = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (sidebar == null) {
            return new ScoreboardScan(Trial.NONE, false);
        }

        Collection<PlayerScoreEntry> scores = scoreboard.listPlayerScores(sidebar);
        if (scores == null || scores.isEmpty()) {
            return new ScoreboardScan(Trial.NONE, false);
        }

        boolean hasChallengeLine = false;
        boolean hasDojoContext = false;
        Trial candidate = Trial.NONE;

        for (PlayerScoreEntry entry : scores) {
            if (entry.isHidden()) {
                continue;
            }
            PlayerTeam team = scoreboard.getPlayersTeam(entry.owner());
            Component formatted = entry.display() != null
                    ? entry.display()
                    : PlayerTeam.formatNameForTeam(team, entry.ownerName());
            String line = EntityScanner.stripFormatting(formatted.getString()).trim().toLowerCase(Locale.ROOT);
            if (line.isEmpty()) {
                continue;
            }

            if (line.contains("dojo arena") || line.contains("dojo")
                    || line.contains("time:") || line.contains("time bank:") || line.contains("points:")) {
                hasDojoContext = true;
            }
            if (line.contains("challenge:")) {
                hasChallengeLine = true;
                Trial matched = matchTrialName(line);
                if (matched != Trial.NONE) {
                    candidate = matched;
                }
            } else if (candidate == Trial.NONE) {
                Trial matched = matchExactOrSuffixTrial(line);
                if (matched != Trial.NONE) {
                    candidate = matched;
                }
            }
        }

        if (hasChallengeLine || (hasDojoContext && candidate != Trial.NONE)) {
            return new ScoreboardScan(candidate, true);
        }
        return new ScoreboardScan(Trial.NONE, hasDojoContext);
    }

    private static Trial matchTrialName(String lower) {
        if (lower.contains("force")) return Trial.FORCE;
        if (lower.contains("control")) return Trial.CONTROL;
        if (lower.contains("mastery")) return Trial.MASTERY;
        if (lower.contains("discipline")) return Trial.DISCIPLINE;
        if (lower.contains("swiftness")) return Trial.SWIFTNESS;
        if (lower.contains("stamina")) return Trial.STAMINA;
        if (lower.contains("tenacity")) return Trial.TENACITY;
        return Trial.NONE;
    }

    private static Trial matchExactOrSuffixTrial(String lower) {
        for (Trial t : new Trial[]{Trial.FORCE, Trial.CONTROL, Trial.MASTERY, Trial.DISCIPLINE, Trial.SWIFTNESS, Trial.STAMINA, Trial.TENACITY}) {
            String key = t.displayName().toLowerCase(Locale.ROOT);
            if (lower.equals(key) || lower.endsWith(" " + key)) {
                return t;
            }
        }
        return Trial.NONE;
    }

    public static int getLivePingMs(Minecraft client, int fallbackMs) {
        if (client == null || client.player == null) {
            return fallbackMs;
        }
        ClientPacketListener conn = client.getConnection();
        if (conn == null) {
            return fallbackMs;
        }
        PlayerInfo info = conn.getPlayerInfo(client.player.getUUID());
        if (info == null) {
            return fallbackMs;
        }
        int latency = info.getLatency();
        return (latency > 0 && latency < 1500) ? latency : fallbackMs;
    }

    public static int findHotbarSlot(LocalPlayer player, Item item) {
        if (player == null || item == null) {
            return -1;
        }
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty() && stack.getItem() == item) {
                return i;
            }
        }
        return -1;
    }

    public static void selectHotbarSlot(Minecraft client, LocalPlayer player, int slot) {
        if (slot < 0 || slot > 8 || player == null) {
            return;
        }
        if (player.getInventory().getSelectedSlot() != slot) {
            player.getInventory().setSelectedSlot(slot);
            if (client != null && client.gameMode != null) {
                ((MultiPlayerGameModeAccessor) client.gameMode).invokeEnsureHasSentCarriedItem();
            }
        }
    }

    public static void smoothAimWithGcd(
            Minecraft client,
            LocalPlayer player,
            float targetYaw,
            float targetPitch,
            double speedDegPerSec,
            float dt,
            boolean allowInstant
    ) {
        float dYaw = Mth.wrapDegrees(targetYaw - player.getYRot());
        float dPitch = Mth.clamp(targetPitch, -90.0f, 90.0f) - player.getXRot();
        double distDeg = Math.hypot(dYaw, dPitch);
        if (distDeg < 1e-4) {
            yawRemainder = 0.0;
            pitchRemainder = 0.0;
            return;
        }

        double stepYaw;
        double stepPitch;
        double maxStep = speedDegPerSec * dt;

        if (distDeg <= maxStep || (allowInstant && speedDegPerSec >= 700.0)) {
            stepYaw = dYaw;
            stepPitch = dPitch;
        } else {
            double scale = maxStep / distDeg;
            stepYaw = dYaw * scale;
            stepPitch = dPitch * scale;
        }

        double sens = client.options.sensitivity().get();
        double f = sens * 0.6 + 0.2;
        double gcd = f * f * f * 1.2;

        if (gcd > 1e-6) {
            double totalYaw = stepYaw + yawRemainder;
            double totalPitch = stepPitch + pitchRemainder;

            double qYaw = Math.round(totalYaw / gcd) * gcd;
            double qPitch = Math.round(totalPitch / gcd) * gcd;

            yawRemainder = totalYaw - qYaw;
            pitchRemainder = totalPitch - qPitch;

            stepYaw = qYaw;
            stepPitch = qPitch;
        }

        player.setYRot(player.getYRot() + (float) stepYaw);
        player.setXRot(Mth.clamp(player.getXRot() + (float) stepPitch, -90.0f, 90.0f));
    }
}
