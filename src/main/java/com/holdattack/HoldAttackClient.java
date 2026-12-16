package com.holdattack;

import com.holdattack.dojo.AutoDojo;
import com.holdattack.dojo.DojoDiscipline;
import com.holdattack.mixin.MinecraftAccessor;
import com.holdattack.storage.StorageManager;
import com.metes.autoexperiments.config.Config;
import com.metes.autoexperiments.config.KeybindHandler;
import com.metes.autoexperiments.features.autoexperiments.AutoChromanotron;
import com.metes.autoexperiments.features.autoexperiments.AutoSequencer;
import com.metes.autoexperiments.features.bazaar.BazaarAutomation;
import com.metes.autoexperiments.features.forge.AutoForge;
import com.metes.autoexperiments.features.shop.AutoSell;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.HitResult;

import java.util.concurrent.ThreadLocalRandom;

public class HoldAttackClient implements ClientModInitializer {
    private static HoldAttackConfig config;
    private static KeyMapping menuKey;
    private static KeyMapping minerToggleKey;
    private static KeyMapping combatToggleKey;
    private static long nextClickTimeMs = 0L;
    private static boolean wasAttackDown = false;
    private static boolean wasTargetingBlock = false;

    public static HoldAttackConfig getConfig() {
        return config;
    }

    @Override
    public void onInitializeClient() {
        config = HoldAttackConfig.load();
        Config.INSTANCE.init(FabricLoader.getInstance().getConfigDir());
        KeybindHandler.INSTANCE.registerKeybinds();
        DojoDiscipline.init();
        StatusHud.register();

        menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.holdattack.menu",
                InputConstants.KEY_LSHIFT,
                KeyMapping.Category.GAMEPLAY
        ));

        minerToggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.holdattack.miner_toggle",
                InputConstants.KEY_V,
                KeyMapping.Category.GAMEPLAY
        ));

        combatToggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.holdattack.combat_toggle",
                InputConstants.KEY_R,
                KeyMapping.Category.GAMEPLAY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (menuKey.consumeClick()) {
                if (client.gui.screen() == null && client.gui.overlay() == null) {
                    client.gui.setScreen(new HoldAttackScreen(config, menuKey, minerToggleKey, combatToggleKey));
                }
            }

            while (minerToggleKey.consumeClick()) {
                config.minerEnabled = !config.minerEnabled;
                config.save();
                if (!config.minerEnabled) {
                    AutoMiner.softStop(client);
                } else if (MinerFailsafe.isActive()) {
                    MinerFailsafe.dismissByUser(client);
                }
                StatusHud.pushToast(
                        "§fAuto-Miner: " + (config.minerEnabled ? "§aON" : "§cOFF"),
                        config.minerEnabled ? 0xFF55FF55 : 0xFFFF5555,
                        2200L
                );
            }

            while (combatToggleKey.consumeClick()) {
                config.combatEnabled = !config.combatEnabled;
                config.save();
                if (!config.combatEnabled) {
                    AutoCombat.softStop(client);
                }
                StatusHud.pushToast(
                        "§fAuto-Combat: " + (config.combatEnabled ? "§aON" : "§cOFF"),
                        config.combatEnabled ? 0xFF55FF55 : 0xFFFF5555,
                        2200L
                );
            }

            MinerFailsafe.onTick(client, config);
            AutoMiner.onTick(client, config);
            AutoDojo.onTick(client, config);
            AutoCombat.onTick(client, config);
            StorageManager.onTick(client, config);
            KeybindHandler.INSTANCE.onTick(client);
            AutoSequencer.INSTANCE.onTick(client);
            AutoChromanotron.INSTANCE.onTick(client);
            BazaarAutomation.INSTANCE.onTick(client);
            AutoForge.INSTANCE.onTick(client);
            AutoSell.INSTANCE.onTick(client);
        });
    }

    public static void onFrame(Minecraft client) {
        MinerFailsafe.onFrame(client, config);
        AutoMiner.onFrame(client, config);
        AutoDojo.onFrame(client, config);
        AutoCombat.onFrame(client, config);
        AutoSequencer.INSTANCE.onFrame(client);
        AutoChromanotron.INSTANCE.onFrame(client);

        if (MinerFailsafe.isActive() || AutoDojo.isActive() || AutoMiner.isActivelyMining() || AutoCombat.isActivelyControlling()) {
            resetClickerState();
            return;
        }

        if (config == null || !config.enabled) {
            resetClickerState();
            return;
        }
        if (client.player == null || client.level == null || client.gameMode == null) {
            resetClickerState();
            return;
        }
        if (client.gui.screen() != null || client.gui.overlay() != null) {
            resetClickerState();
            return;
        }
        if (!client.options.keyAttack.isDown() || client.player.isUsingItem()) {
            resetClickerState();
            return;
        }

        if (config.weaponOnly) {
            ItemStack held = client.player.getMainHandItem();
            if (held.isEmpty() || (!held.typeHolder().is(ItemTags.SWORDS) && !held.typeHolder().is(ItemTags.AXES))) {
                resetClickerState();
                return;
            }
        }

        ((MinecraftAccessor) client).invokePick(1.0f);
        long now = System.currentTimeMillis();
        boolean targetingBlock = client.hitResult != null && client.hitResult.getType() == HitResult.Type.BLOCK;

        if (!wasAttackDown) {
            wasAttackDown = true;
            wasTargetingBlock = targetingBlock;
            nextClickTimeMs = now + computeNextDelayMs();
            return;
        }

        if (config.breakBlocks && targetingBlock) {
            ((MinecraftAccessor) client).setMissTime(0);
            if (!wasTargetingBlock && !client.gameMode.isDestroying()) {
                ((MinecraftAccessor) client).invokeStartAttack();
            }
            wasTargetingBlock = true;
            nextClickTimeMs = 0L;
            return;
        }

        if (wasTargetingBlock) {
            wasTargetingBlock = false;
            if (client.gameMode.isDestroying()) {
                client.gameMode.stopDestroyBlock();
            }
            nextClickTimeMs = 0L;
        }

        if (config.respectAttackCooldown && client.player.getAttackStrengthScale(0.0f) < 1.0f) {
            return;
        }

        if (nextClickTimeMs == 0L || now >= nextClickTimeMs) {
            ((MinecraftAccessor) client).setMissTime(0);
            ((MinecraftAccessor) client).invokeStartAttack();
            nextClickTimeMs = now + computeNextDelayMs();
        }
    }

    private static void resetClickerState() {
        nextClickTimeMs = 0L;
        wasAttackDown = false;
        wasTargetingBlock = false;
    }

    private static long computeNextDelayMs() {
        config.sanitize();
        double min = config.minCps;
        double max = config.maxCps;
        double cps = (min >= max) ? min : ThreadLocalRandom.current().nextDouble(min, max);
        long delay = Math.round(1000.0 / cps) - ThreadLocalRandom.current().nextInt(4);
        return Math.max(35L, delay);
    }
}
