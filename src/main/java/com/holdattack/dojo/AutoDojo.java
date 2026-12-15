package com.holdattack.dojo;

import com.holdattack.EntityScanner;
import com.holdattack.HoldAttackConfig;
import com.holdattack.mixin.MultiPlayerGameModeAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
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
        CONTROL("Control"),
        MASTERY("Mastery"),
        DISCIPLINE("Discipline"),
        SWIFTNESS("Swiftness");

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
            boolean sprint
    ) {
        public static final MoveOverride NONE = new MoveOverride(false, false, false, false, false, false);
    }

    private static Trial detectedTrial = Trial.NONE;
    private static Trial activeTrial = Trial.NONE;
    private static long lastFrameNs = 0L;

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

    public static boolean hasMovementOverride() {
        return activeTrial == Trial.SWIFTNESS && DojoSwiftness.hasMoveOverride();
    }

    public static MoveOverride getMoveOverride() {
        return DojoSwiftness.getMoveOverride();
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
            return "§7Ready";
        }
        String detail = switch (activeTrial) {
            case CONTROL -> DojoControl.getHudStatus();
            case MASTERY -> DojoMastery.getHudStatus();
            case DISCIPLINE -> DojoDiscipline.getHudStatus();
            case SWIFTNESS -> DojoSwiftness.getHudStatus();
            case NONE -> "";
        };
        return "§e" + activeTrial.displayName() + " §7• " + detail;
    }

    public static void resetAll(Minecraft client) {
        if (activeTrial != Trial.NONE || DojoDiscipline.isFreeLookActive()
                || DojoMastery.isDrawingBow() || DojoSwiftness.hasMoveOverride()) {
            DojoControl.reset();
            DojoMastery.reset(client);
            DojoDiscipline.reset(client);
            DojoSwiftness.reset();
        }
        activeTrial = Trial.NONE;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        if (cfg == null || !cfg.dojoEnabled
                || client == null || client.player == null || client.level == null || client.gameMode == null) {
            detectedTrial = Trial.NONE;
            resetAll(client);
            return;
        }

        // Always update detected trial (lightweight sidebar read)
        detectedTrial = detectTrialFromScoreboard(client.level);

        // Pause cleanly if a screen or overlay is open
        if (client.gui.screen() != null || client.gui.overlay() != null) {
            resetAll(client);
            return;
        }

        Trial resolved = resolveRequestedTrial(cfg, detectedTrial);
        if (resolved != activeTrial) {
            switchTrial(client, activeTrial, resolved);
            activeTrial = resolved;
        }

        switch (activeTrial) {
            case CONTROL -> DojoControl.onTick(client, cfg);
            case MASTERY -> DojoMastery.onTick(client, cfg);
            case DISCIPLINE -> DojoDiscipline.onTick(client, cfg);
            case SWIFTNESS -> DojoSwiftness.onTick(client, cfg);
            case NONE -> {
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
            case CONTROL -> DojoControl.onFrame(client, cfg, dt);
            case MASTERY -> DojoMastery.onFrame(client, cfg, dt);
            case DISCIPLINE -> DojoDiscipline.onFrame(client, cfg, dt);
            case SWIFTNESS -> DojoSwiftness.onFrame(client, cfg, dt);
            case NONE -> DojoDiscipline.onIdleFrame(client, cfg, dt);
        }
    }

    private static Trial resolveRequestedTrial(HoldAttackConfig cfg, Trial scoreboardTrial) {
        if (cfg.dojoForceTrial > 0) {
            return switch (cfg.dojoForceTrial) {
                case 1 -> cfg.dojoControl ? Trial.CONTROL : Trial.NONE;
                case 2 -> cfg.dojoMastery ? Trial.MASTERY : Trial.NONE;
                case 3 -> cfg.dojoDiscipline ? Trial.DISCIPLINE : Trial.NONE;
                case 4 -> cfg.dojoSwiftness ? Trial.SWIFTNESS : Trial.NONE;
                default -> Trial.NONE;
            };
        }
        return switch (scoreboardTrial) {
            case CONTROL -> cfg.dojoControl ? Trial.CONTROL : Trial.NONE;
            case MASTERY -> cfg.dojoMastery ? Trial.MASTERY : Trial.NONE;
            case DISCIPLINE -> cfg.dojoDiscipline ? Trial.DISCIPLINE : Trial.NONE;
            case SWIFTNESS -> cfg.dojoSwiftness ? Trial.SWIFTNESS : Trial.NONE;
            case NONE -> Trial.NONE;
        };
    }

    private static void switchTrial(Minecraft client, Trial prev, Trial next) {
        if (prev == Trial.CONTROL) DojoControl.reset();
        if (prev == Trial.MASTERY) DojoMastery.reset(client);
        if (prev == Trial.DISCIPLINE) DojoDiscipline.softStop(client);
        if (prev == Trial.SWIFTNESS) DojoSwiftness.reset();
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
    }

    /**
     * Reads Hypixel SkyBlock's sidebar scoreboard to identify active Dojo trials.
     * Matches "Challenge: Control / Mastery / Discipline / Swiftness" and verifies Dojo context.
     */
    public static Trial detectTrialFromScoreboard(ClientLevel level) {
        if (level == null) {
            return Trial.NONE;
        }
        Scoreboard scoreboard = level.getScoreboard();
        Objective sidebar = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (sidebar == null) {
            return Trial.NONE;
        }

        Collection<PlayerScoreEntry> scores = scoreboard.listPlayerScores(sidebar);
        if (scores == null || scores.isEmpty()) {
            return Trial.NONE;
        }

        boolean hasChallengeLine = false;
        boolean hasDojoContext = false;
        Trial candidate = Trial.NONE;

        for (PlayerScoreEntry entry : scores) {
            if (entry.isHidden()) {
                continue;
            }
            PlayerTeam team = scoreboard.getPlayersTeam(entry.owner());
            Component formatted = PlayerTeam.formatNameForTeam(team, entry.ownerName());
            String line = EntityScanner.stripFormatting(formatted.getString()).trim().toLowerCase(Locale.ROOT);
            if (line.isEmpty()) {
                continue;
            }

            if (line.contains("dojo") || line.contains("time:") || line.contains("points:")) {
                hasDojoContext = true;
            }
            if (line.contains("challenge:")) {
                hasChallengeLine = true;
                if (line.contains("control")) candidate = Trial.CONTROL;
                else if (line.contains("mastery")) candidate = Trial.MASTERY;
                else if (line.contains("discipline")) candidate = Trial.DISCIPLINE;
                else if (line.contains("swiftness")) candidate = Trial.SWIFTNESS;
            } else if (candidate == Trial.NONE) {
                // Fallback if "Challenge:" and trial name are split across lines
                if (line.equals("control") || line.endsWith(" control")) candidate = Trial.CONTROL;
                else if (line.equals("mastery") || line.endsWith(" mastery")) candidate = Trial.MASTERY;
                else if (line.equals("discipline") || line.endsWith(" discipline")) candidate = Trial.DISCIPLINE;
                else if (line.equals("swiftness") || line.endsWith(" swiftness")) candidate = Trial.SWIFTNESS;
            }
        }

        if (hasChallengeLine || (hasDojoContext && candidate != Trial.NONE)) {
            return candidate;
        }
        return Trial.NONE;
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
