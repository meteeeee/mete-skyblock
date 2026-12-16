package com.holdattack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

public final class MinerFailsafe {
    private enum Stage {
        IDLE,
        REACTION_PAUSE,
        GLANCE_1,
        HOLD_1,
        GLANCE_2,
        HOLD_2,
        GLANCE_RETURN,
        CHAT_PAUSE,
        WAIT_IDLE
    }

    private static final long MANUAL_CANCEL_GRACE_MS = 550L;
    private static final long USE_ITEM_TP_GRACE_MS = 950L;
    private static final long WORLD_SWITCH_COOLDOWN_MS = 4000L;
    private static final long ALARM_REPEAT_INTERVAL_MS = 3500L;
    private static final int MAX_REPEAT_ALARMS = 6;

    private static Stage stage = Stage.IDLE;
    private static boolean testMode = false;
    private static String triggerReason = "";
    private static long triggeredAtMs = 0L;
    private static long stageStartMs = 0L;
    private static long stageDurationMs = 0L;

    // Smooth look-around interpolation state
    private static float segStartYaw = 0.0f;
    private static float segStartPitch = 0.0f;
    private static float segTargetYaw = 0.0f;
    private static float segTargetPitch = 0.0f;
    private static float originYaw = 0.0f;
    private static float originPitch = 0.0f;
    private static int firstTurnSign = 1;
    private static double yawRemainder = 0.0;
    private static double pitchRemainder = 0.0;

    // Alarm chime scheduling (works both for Test Alarm button and real failsafe triggers)
    private static long secondChimeAtMs = 0L;
    private static float secondChimeVolume = 0.35f;
    private static long nextRepeatAlarmMs = 0L;
    private static int repeatAlarmCount = 0;

    // False-positive suppression
    private static long ignoreTriggersUntilMs = 0L;
    private static long lastManualUseMs = 0L;
    private static ClientLevel lastLevel = null;

    private MinerFailsafe() {
    }

    public static boolean isActive() {
        return stage != Stage.IDLE;
    }

    public static boolean isLookingAround() {
        return stage == Stage.GLANCE_1 || stage == Stage.GLANCE_2 || stage == Stage.GLANCE_RETURN;
    }

    public static String getHudStatus() {
        if (stage == Stage.IDLE) {
            return null;
        }
        String tag = testMode ? "§dFailsafe Test" : "§cFAILSAFE";
        return tag + " §7• " + stageLabel() + " §8(Move mouse/WASD to stop)";
    }

    /**
     * Plays a crisp 2-tone bell chime at the user's configured failsafeVolume.
     * Safe to call from the FailsafeScreen "Test Alarm" button.
     */
    public static void playTestAlarm(Minecraft client, HoldAttackConfig cfg) {
        if (client == null || cfg == null) {
            return;
        }
        float vol = (float) Mth.clamp(cfg.failsafeVolume, 0.0, 1.0);
        if (vol <= 0.001f) {
            return;
        }
        client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.BELL_BLOCK, 1.25f, vol));
        secondChimeVolume = vol;
        secondChimeAtMs = System.currentTimeMillis() + 210L;
    }

    /**
     * Starts a live simulation of the full failsafe sequence so the user can see how natural it looks.
     * Does NOT send real public chat — prints a local preview instead.
     */
    public static void startTestSequence(Minecraft client, HoldAttackConfig cfg) {
        if (client == null || client.player == null || cfg == null) {
            return;
        }
        client.gui.setScreen(null);
        beginSequence(client, cfg, "Test Simulation", true);
    }

    public static void onServerMovePlayer(Minecraft client, double distanceMoved, double rotDeltaDeg) {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (!canTrigger(client, cfg)) {
            return;
        }
        if (cfg.failsafeDetectTeleport && distanceMoved >= cfg.failsafeTpDistance) {
            String reason = String.format(Locale.ROOT, "Teleported %.1f blocks", distanceMoved);
            beginSequence(client, cfg, reason, false);
        } else if (cfg.failsafeDetectRotation && rotDeltaDeg >= 25.0) {
            String reason = String.format(Locale.ROOT, "Forced head turn (%.0f°)", rotDeltaDeg);
            beginSequence(client, cfg, reason, false);
        }
    }

    public static void onServerRotatePlayer(Minecraft client, double rotDeltaDeg) {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (!canTrigger(client, cfg)) {
            return;
        }
        if (cfg.failsafeDetectRotation && rotDeltaDeg >= 25.0) {
            String reason = String.format(Locale.ROOT, "Forced head rotation (%.0f°)", rotDeltaDeg);
            beginSequence(client, cfg, reason, false);
        }
    }

    public static void onSystemChat(Minecraft client, String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return;
        }
        String lower = rawText.toLowerCase(Locale.ROOT);
        if (lower.contains("evacuating to hub")
                || lower.contains("sending to server")
                || lower.contains("you were spawned in limbo")
                || lower.contains("this server will restart")
                || lower.contains("this server will reboot")
                || lower.contains("warping...")
                || lower.contains("sending you to")) {
            onWorldOrLobbyChange(client, "Lobby transfer / evacuate");
        }
    }

    public static void onWorldOrLobbyChange(Minecraft client, String reason) {
        ignoreTriggersUntilMs = System.currentTimeMillis() + WORLD_SWITCH_COOLDOWN_MS;
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg != null && cfg.minerEnabled) {
            cfg.minerEnabled = false;
            cfg.save();
            AutoMiner.emergencyStop(client);
            if (client != null && client.player != null) {
                StatusHud.pushToast("§eAuto-Miner paused §7(" + reason + ")", 0xFFFFAA00, 3500L);
                client.player.sendSystemMessage(Component.literal("§8[§bMete§8] §eAuto-Miner paused §7(" + reason + ")"));
            }
        }
        if (stage != Stage.IDLE) {
            clearSequence();
        }
    }

    /**
     * Called from MouseHandlerMixin when the player moves their mouse while a failsafe is running.
     * Returns true if the mouse movement was consumed (tiny vibration during active look-around),
     * or false if the user deliberately moved the mouse and took back manual control.
     */
    public static boolean handleManualMouseMove(Minecraft client, double dx, double dy) {
        if (stage == Stage.IDLE) {
            return false;
        }
        long now = System.currentTimeMillis();
        // Brief grace window right after clicking "Test Sequence" so cursor re-grab doesn't insta-cancel
        if (now - triggeredAtMs < MANUAL_CANCEL_GRACE_MS) {
            return true;
        }
        if (Math.hypot(dx, dy) >= 8.0) {
            dismissByUser(client);
            return false;
        }
        return isLookingAround();
    }

    public static void dismissByUser(Minecraft client) {
        if (stage == Stage.IDLE) {
            return;
        }
        boolean wasTest = testMode;
        clearSequence();
        if (client != null && client.player != null) {
            String msg = wasTest
                    ? "§aFailsafe test cancelled §7• Manual control restored"
                    : "§aFailsafe dismissed §7• Auto-Miner remains §cOFF";
            StatusHud.pushToast(msg, 0xFF55FF55, 3000L);
            client.player.sendSystemMessage(Component.literal("§8[§bMete§8] " + msg));
        }
    }

    private static boolean canTrigger(Minecraft client, HoldAttackConfig cfg) {
        if (client == null || client.player == null || client.level == null || cfg == null) {
            return false;
        }
        if (!cfg.failsafeEnabled || !cfg.minerEnabled) {
            return false;
        }
        if (stage != Stage.IDLE) {
            return false;
        }
        if (client.player.tickCount < 40) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now < ignoreTriggersUntilMs) {
            return false;
        }
        if (now - lastManualUseMs < USE_ITEM_TP_GRACE_MS) {
            return false;
        }
        return true;
    }

    private static void beginSequence(Minecraft client, HoldAttackConfig cfg, String reason, boolean isTest) {
        LocalPlayer player = client.player;
        if (player == null) {
            return;
        }

        // Immediately stop & lock Auto-Miner OFF without overwriting the server's yaw/pitch
        if (cfg.minerEnabled) {
            cfg.minerEnabled = false;
            cfg.save();
        }
        AutoMiner.emergencyStop(client);
        AutoCombat.softStop(client);

        long now = System.currentTimeMillis();
        testMode = isTest;
        triggerReason = reason;
        triggeredAtMs = now;
        originYaw = player.getYRot();
        originPitch = player.getXRot();
        firstTurnSign = ThreadLocalRandom.current().nextBoolean() ? 1 : -1;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
        repeatAlarmCount = 0;

        if (cfg.failsafeAlarm) {
            playTestAlarm(client, cfg);
            nextRepeatAlarmMs = now + ALARM_REPEAT_INTERVAL_MS;
        } else {
            nextRepeatAlarmMs = 0L;
        }

        String prefix = isTest ? "§d[Failsafe Test] " : "§c[Failsafe] ";
        player.sendSystemMessage(Component.literal(
                prefix + "§f" + reason + " §7— Auto-Miner locked §cOFF§7. Move mouse/WASD to cancel."
        ));

        // Stage 1: Human reaction pause (750–1250 ms)
        enterStage(Stage.REACTION_PAUSE, now, randLong(750L, 1250L));
    }

    public static void onTick(Minecraft client, HoldAttackConfig cfg) {
        long now = System.currentTimeMillis();

        // Finish scheduled second chime even while inside the GUI (for Test Alarm button)
        if (secondChimeAtMs > 0L && now >= secondChimeAtMs) {
            secondChimeAtMs = 0L;
            if (client != null && secondChimeVolume > 0.001f) {
                client.getSoundManager().play(SimpleSoundInstance.forUI(
                        SoundEvents.BELL_BLOCK, 1.55f, secondChimeVolume
                ));
            }
        }

        if (client == null || client.player == null || client.level == null) {
            lastLevel = null;
            clearSequence();
            return;
        }

        // Detect level instance swaps (dimension/lobby transfer)
        if (lastLevel != null && client.level != lastLevel) {
            onWorldOrLobbyChange(client, "World changed");
        }
        lastLevel = client.level;

        // Track manual right-clicks so own AOTE/AOTV teleports never trip failsafe
        if (client.gui.screen() == null && client.options.keyUse.isDown()) {
            lastManualUseMs = now;
        }

        if (stage == Stage.IDLE) {
            return;
        }

        // Cancel immediately if player presses any movement key (after grace window)
        if (now - triggeredAtMs >= MANUAL_CANCEL_GRACE_MS && client.gui.screen() == null) {
            if (client.options.keyUp.isDown()
                    || client.options.keyDown.isDown()
                    || client.options.keyLeft.isDown()
                    || client.options.keyRight.isDown()
                    || client.options.keyJump.isDown()) {
                dismissByUser(client);
                return;
            }
        }

        // Repeat alarm chime gently while waiting for user to come back
        if (cfg != null && cfg.failsafeAlarm && nextRepeatAlarmMs > 0L && now >= nextRepeatAlarmMs) {
            if (repeatAlarmCount < MAX_REPEAT_ALARMS) {
                repeatAlarmCount++;
                playTestAlarm(client, cfg);
                nextRepeatAlarmMs = now + ALARM_REPEAT_INTERVAL_MS;
            } else {
                nextRepeatAlarmMs = 0L;
            }
        }
    }

    public static void onFrame(Minecraft client, HoldAttackConfig cfg) {
        if (stage == Stage.IDLE || client == null || client.player == null || client.level == null) {
            return;
        }

        LocalPlayer player = client.player;
        long now = System.currentTimeMillis();
        long elapsed = now - stageStartMs;

        switch (stage) {
            case REACTION_PAUSE -> {
                if (elapsed >= stageDurationMs) {
                    if (cfg != null && cfg.failsafeLookAround) {
                        // Glance 1: turn 48°–82° to first side with slight natural pitch drift
                        float yawOffset = firstTurnSign * randFloat(48.0f, 82.0f);
                        float pitchOffset = randFloat(-7.0f, 9.0f);
                        startGlance(player, Stage.GLANCE_1, now, randLong(420L, 640L),
                                originYaw + yawOffset, Mth.clamp(originPitch + pitchOffset, -65.0f, 65.0f));
                    } else if (cfg != null && cfg.failsafeAutoChat) {
                        enterStage(Stage.CHAT_PAUSE, now, randLong(350L, 650L));
                    } else {
                        enterStage(Stage.WAIT_IDLE, now, 0L);
                    }
                }
            }
            case GLANCE_1 -> {
                if (stepGlance(client, player, elapsed, stageDurationMs)) {
                    enterStage(Stage.HOLD_1, now, randLong(280L, 520L));
                }
            }
            case HOLD_1 -> {
                if (elapsed >= stageDurationMs) {
                    // Glance 2: turn across to opposite side (55°–95° past origin)
                    float yawOffset = -firstTurnSign * randFloat(55.0f, 95.0f);
                    float pitchOffset = randFloat(-6.0f, 8.0f);
                    startGlance(player, Stage.GLANCE_2, now, randLong(560L, 820L),
                            originYaw + yawOffset, Mth.clamp(originPitch + pitchOffset, -65.0f, 65.0f));
                }
            }
            case GLANCE_2 -> {
                if (stepGlance(client, player, elapsed, stageDurationMs)) {
                    enterStage(Stage.HOLD_2, now, randLong(300L, 520L));
                }
            }
            case HOLD_2 -> {
                if (elapsed >= stageDurationMs) {
                    // Glance 3: return roughly forward (slightly off-center so it doesn't look robotic)
                    float yawOffset = randFloat(-12.0f, 12.0f);
                    float pitchOffset = randFloat(-5.0f, 5.0f);
                    startGlance(player, Stage.GLANCE_RETURN, now, randLong(420L, 640L),
                            originYaw + yawOffset, Mth.clamp(originPitch + pitchOffset, -65.0f, 65.0f));
                }
            }
            case GLANCE_RETURN -> {
                if (stepGlance(client, player, elapsed, stageDurationMs)) {
                    if (cfg != null && cfg.failsafeAutoChat) {
                        enterStage(Stage.CHAT_PAUSE, now, randLong(450L, 800L));
                    } else {
                        enterStage(Stage.WAIT_IDLE, now, 0L);
                    }
                }
            }
            case CHAT_PAUSE -> {
                if (elapsed >= stageDurationMs) {
                    sendFailsafeChat(client, cfg);
                    enterStage(Stage.WAIT_IDLE, now, 0L);
                }
            }
            case WAIT_IDLE, IDLE -> {
                // Stay completely still and wait for the player to return
            }
        }
    }

    private static void sendFailsafeChat(Minecraft client, HoldAttackConfig cfg) {
        if (client == null || client.player == null || cfg == null) {
            return;
        }
        String msg = (cfg.failsafeChatMessage == null || cfg.failsafeChatMessage.isBlank())
                ? "huh"
                : cfg.failsafeChatMessage.trim();
        // Prevent accidentally running slash commands from this field
        if (msg.startsWith("/")) {
            msg = "huh";
        }
        if (testMode) {
            client.player.sendSystemMessage(Component.literal(
                    "§d[Failsafe Test] §7Would send chat: §f\"" + msg + "\" §7— now idling."
            ));
        } else if (client.getConnection() != null) {
            client.getConnection().sendChat(msg);
        }
    }

    private static void enterStage(Stage next, long now, long durationMs) {
        stage = next;
        stageStartMs = now;
        stageDurationMs = durationMs;
    }

    private static void startGlance(LocalPlayer player, Stage next, long now, long durationMs,
                                    float targetYaw, float targetPitch) {
        segStartYaw = player.getYRot();
        segStartPitch = player.getXRot();
        segTargetYaw = segStartYaw + Mth.wrapDegrees(targetYaw - segStartYaw);
        segTargetPitch = targetPitch;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
        enterStage(next, now, durationMs);
    }

    /**
     * Smoothstep ease-in-out curve + vanilla mouse-sensitivity GCD quantization.
     * Looks like a natural wrist flick with gentle acceleration and deceleration.
     */
    private static boolean stepGlance(Minecraft client, LocalPlayer player, long elapsedMs, long durationMs) {
        double t = (durationMs <= 0L) ? 1.0 : Mth.clamp((double) elapsedMs / (double) durationMs, 0.0, 1.0);
        // Quintic smootherstep: zero velocity & zero acceleration at both ends
        double eased = t * t * t * (t * (t * 6.0 - 15.0) + 10.0);

        float desiredYaw = (float) (segStartYaw + (segTargetYaw - segStartYaw) * eased);
        float desiredPitch = (float) (segStartPitch + (segTargetPitch - segStartPitch) * eased);

        double dYaw = Mth.wrapDegrees(desiredYaw - player.getYRot());
        double dPitch = desiredPitch - player.getXRot();

        double sens = client.options.sensitivity().get();
        double f = sens * 0.6 + 0.2;
        double gcd = f * f * f * 1.2;

        if (gcd > 1e-6) {
            double totalYaw = dYaw + yawRemainder;
            double totalPitch = dPitch + pitchRemainder;

            double qYaw = Math.round(totalYaw / gcd) * gcd;
            double qPitch = Math.round(totalPitch / gcd) * gcd;

            yawRemainder = totalYaw - qYaw;
            pitchRemainder = totalPitch - qPitch;

            dYaw = qYaw;
            dPitch = qPitch;
        }

        player.setYRot(player.getYRot() + (float) dYaw);
        player.setXRot(Mth.clamp(player.getXRot() + (float) dPitch, -90.0f, 90.0f));
        return t >= 1.0;
    }

    private static void clearSequence() {
        stage = Stage.IDLE;
        testMode = false;
        triggerReason = "";
        nextRepeatAlarmMs = 0L;
        repeatAlarmCount = 0;
        yawRemainder = 0.0;
        pitchRemainder = 0.0;
    }

    private static String stageLabel() {
        return switch (stage) {
            case REACTION_PAUSE -> "§ePausing...";
            case GLANCE_1, HOLD_1, GLANCE_2, HOLD_2, GLANCE_RETURN -> "§bLooking around...";
            case CHAT_PAUSE -> "§eTyping...";
            case WAIT_IDLE -> "§cIdle & Waiting (" + triggerReason + ")";
            case IDLE -> "";
        };
    }

    private static long randLong(long min, long max) {
        return ThreadLocalRandom.current().nextLong(min, max + 1L);
    }

    private static float randFloat(float min, float max) {
        return (float) ThreadLocalRandom.current().nextDouble(min, max);
    }
}
