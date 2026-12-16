package com.holdattack;

import com.holdattack.dojo.AutoDojo;
import com.holdattack.dojo.DojoScreen;
import com.holdattack.storage.StorageOverviewScreen;
import com.metes.autoexperiments.config.Config;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

public class HoldAttackScreen extends Screen {
    private static final int PANEL_WIDTH = 276;
    private static final int PANEL_HEIGHT = 276;
    private static int currentTab = 0; // 0 = Clicker, 1 = Miner, 2 = Filters, 3 = Combat, 4 = SkyBlock

    private enum ListenTarget {
        NONE,
        MENU,
        MINER,
        COMBAT
    }

    private final HoldAttackConfig config;
    private final KeyMapping menuKey;
    private final KeyMapping minerToggleKey;
    private final KeyMapping combatToggleKey;
    private long openedAtMs;

    private int panelX;
    private int panelY;
    private ListenTarget listening = ListenTarget.NONE;
    private ValueSlider minCpsSlider;
    private ValueSlider maxCpsSlider;
    private Button menuBindBtn;
    private Button minerBindBtn;
    private Button combatBindBtn;

    public HoldAttackScreen(HoldAttackConfig config, KeyMapping menuKey,
                            KeyMapping minerToggleKey, KeyMapping combatToggleKey) {
        super(Component.literal("Mete SkyBlock"));
        this.config = config;
        this.menuKey = menuKey;
        this.minerToggleKey = minerToggleKey;
        this.combatToggleKey = combatToggleKey;
        this.openedAtMs = System.currentTimeMillis();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        listening = ListenTarget.NONE;
        panelX = (this.width - PANEL_WIDTH) / 2;
        panelY = (this.height - PANEL_HEIGHT) / 2;

        int widgetX = panelX + 14;
        int widgetWidth = PANEL_WIDTH - 28; // 248

        this.addRenderableWidget(Button.builder(Component.literal("§b✥ HUD"), btn -> {
            if (this.minecraft != null) {
                this.minecraft.gui.setScreen(new HudEditorScreen(this, config));
            }
        }).bounds(panelX + PANEL_WIDTH - 52, panelY + 3, 46, 18).build());

        int tabY = panelY + 29;
        int tabW = 46;
        int tabGap = 4;
        int tabStartX = widgetX + 1;

        this.addRenderableWidget(Button.builder(tabText("Click", currentTab == 0), btn -> {
            currentTab = 0;
            this.rebuildWidgets();
        }).bounds(tabStartX, tabY, tabW, 18).build());

        this.addRenderableWidget(Button.builder(tabText("Miner", currentTab == 1), btn -> {
            currentTab = 1;
            this.rebuildWidgets();
        }).bounds(tabStartX + (tabW + tabGap), tabY, tabW, 18).build());

        this.addRenderableWidget(Button.builder(tabText("Filter", currentTab == 2), btn -> {
            currentTab = 2;
            this.rebuildWidgets();
        }).bounds(tabStartX + (tabW + tabGap) * 2, tabY, tabW, 18).build());

        this.addRenderableWidget(Button.builder(tabText("Combat", currentTab == 3), btn -> {
            currentTab = 3;
            this.rebuildWidgets();
        }).bounds(tabStartX + (tabW + tabGap) * 3, tabY, tabW, 18).build());

        this.addRenderableWidget(Button.builder(tabText("SB", currentTab == 4), btn -> {
            currentTab = 4;
            this.rebuildWidgets();
        }).bounds(tabStartX + (tabW + tabGap) * 4, tabY, tabW, 18).build());

        int y = panelY + 54;
        int rowStep = 24;

        if (currentTab == 0) {
            buildClickerTab(widgetX, widgetWidth, y, rowStep);
        } else if (currentTab == 1) {
            buildMinerTab(widgetX, widgetWidth, y, rowStep);
        } else if (currentTab == 2) {
            buildFiltersTab(widgetX, widgetWidth, y, rowStep);
        } else if (currentTab == 3) {
            buildCombatTab(widgetX, widgetWidth, y, rowStep);
        } else {
            buildSkyBlockTab(widgetX, widgetWidth, y, rowStep);
        }

        int bindY = panelY + 226;
        int thirdW = (widgetWidth - 8) / 3; // 80

        menuBindBtn = this.addRenderableWidget(Button.builder(Component.empty(), btn -> {
            listening = (listening == ListenTarget.MENU) ? ListenTarget.NONE : ListenTarget.MENU;
            refreshBindButtons();
        }).bounds(widgetX, bindY, thirdW, 20).build());

        minerBindBtn = this.addRenderableWidget(Button.builder(Component.empty(), btn -> {
            listening = (listening == ListenTarget.MINER) ? ListenTarget.NONE : ListenTarget.MINER;
            refreshBindButtons();
        }).bounds(widgetX + thirdW + 4, bindY, thirdW, 20).build());

        combatBindBtn = this.addRenderableWidget(Button.builder(Component.empty(), btn -> {
            listening = (listening == ListenTarget.COMBAT) ? ListenTarget.NONE : ListenTarget.COMBAT;
            refreshBindButtons();
        }).bounds(widgetX + (thirdW + 4) * 2, bindY, widgetWidth - (thirdW + 4) * 2, 20).build());

        refreshBindButtons();
    }

    private void refreshBindButtons() {
        if (menuBindBtn != null) {
            menuBindBtn.setMessage(Component.literal(
                    listening == ListenTarget.MENU
                            ? "§e> Key... <"
                            : "Menu: §b" + shortKey(menuKey)
            ));
        }
        if (minerBindBtn != null) {
            minerBindBtn.setMessage(Component.literal(
                    listening == ListenTarget.MINER
                            ? "§e> Key... <"
                            : "Miner: §b" + shortKey(minerToggleKey)
            ));
        }
        if (combatBindBtn != null) {
            combatBindBtn.setMessage(Component.literal(
                    listening == ListenTarget.COMBAT
                            ? "§e> Key... <"
                            : "Fight: §d" + shortKey(combatToggleKey)
            ));
        }
    }

    private static String shortKey(KeyMapping key) {
        String s = key.getTranslatedKeyMessage().getString();
        return s.length() > 7 ? s.substring(0, 7) : s;
    }

    private void buildClickerTab(int x, int w, int y, int step) {
        this.addRenderableWidget(Button.builder(toggleText("AutoClicker", config.enabled), btn -> {
            config.enabled = !config.enabled;
            btn.setMessage(toggleText("AutoClicker", config.enabled));
            config.save();
        }).bounds(x, y, w, 20).build());
        y += step;

        minCpsSlider = new ValueSlider(x, y, w, 20, 1.0, 20.0, 0.5, config.minCps,
                val -> "Min CPS: " + String.format(Locale.ROOT, "%.1f", val),
                val -> {
                    config.minCps = val;
                    if (config.minCps > config.maxCps) {
                        config.maxCps = config.minCps;
                        if (maxCpsSlider != null) {
                            maxCpsSlider.syncValue(config.maxCps);
                        }
                    }
                });
        this.addRenderableWidget(minCpsSlider);
        y += step;

        maxCpsSlider = new ValueSlider(x, y, w, 20, 1.0, 20.0, 0.5, config.maxCps,
                val -> "Max CPS: " + String.format(Locale.ROOT, "%.1f", val),
                val -> {
                    config.maxCps = val;
                    if (config.maxCps < config.minCps) {
                        config.minCps = config.maxCps;
                        if (minCpsSlider != null) {
                            minCpsSlider.syncValue(config.minCps);
                        }
                    }
                });
        this.addRenderableWidget(maxCpsSlider);
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Break Blocks", config.breakBlocks), btn -> {
            config.breakBlocks = !config.breakBlocks;
            btn.setMessage(toggleText("Break Blocks", config.breakBlocks));
            config.save();
        }).bounds(x, y, w, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Weapon Only", config.weaponOnly), btn -> {
            config.weaponOnly = !config.weaponOnly;
            btn.setMessage(toggleText("Weapon Only", config.weaponOnly));
            config.save();
        }).bounds(x, y, w, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Wait Cooldown", config.respectAttackCooldown), btn -> {
            config.respectAttackCooldown = !config.respectAttackCooldown;
            btn.setMessage(toggleText("Wait Cooldown", config.respectAttackCooldown));
            config.save();
        }).bounds(x, y, w, 20).build());
    }

    private void buildMinerTab(int x, int w, int y, int step) {
        int halfW = (w - 4) / 2;
        this.addRenderableWidget(Button.builder(toggleText("Miner", config.minerEnabled), btn -> {
            config.minerEnabled = !config.minerEnabled;
            if (!config.minerEnabled && this.minecraft != null) {
                AutoMiner.softStop(this.minecraft);
            }
            btn.setMessage(toggleText("Miner", config.minerEnabled));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("Chat/AltTab", config.minerWorkInChat), btn -> {
            config.minerWorkInChat = !config.minerWorkInChat;
            btn.setMessage(toggleText("Chat/AltTab", config.minerWorkInChat));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("FreeLook", config.minerFreeLook), btn -> {
            config.minerFreeLook = !config.minerFreeLook;
            if (!config.minerFreeLook && this.minecraft != null) {
                AutoMiner.resetState(this.minecraft);
            }
            btn.setMessage(toggleText("FreeLook", config.minerFreeLook));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("MoveFix", config.minerMovementFix), btn -> {
            config.minerMovementFix = !config.minerMovementFix;
            btn.setMessage(toggleText("MoveFix", config.minerMovementFix));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Ti Prio", config.prioritizeTitanium), btn -> {
            config.prioritizeTitanium = !config.prioritizeTitanium;
            btn.setMessage(toggleText("Ti Prio", config.prioritizeTitanium));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("§eFailsafe (" + (config.failsafeEnabled ? "§aON§e" : "§cOFF§e") + ") ->"),
                btn -> {
                    if (this.minecraft != null) {
                        this.minecraft.gui.setScreen(new FailsafeScreen(this, config));
                    }
                }
        ).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        this.addRenderableWidget(new ValueSlider(x, y, halfW, 20, 2.0, 5.0, 0.1, config.minerRange,
                val -> "Reach: " + String.format(Locale.ROOT, "%.1f", val),
                val -> config.minerRange = val));

        this.addRenderableWidget(Button.builder(toggleText("Thru Blocks", config.minerThroughBlocks), btn -> {
            config.minerThroughBlocks = !config.minerThroughBlocks;
            btn.setMessage(toggleText("Thru Blocks", config.minerThroughBlocks));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        this.addRenderableWidget(new ValueSlider(x, y, w, 20, 40.0, 720.0, 20.0, config.minerAimSpeed,
                val -> val >= 700.0 ? "Aim Speed: Instant" : String.format(Locale.ROOT, "Aim Speed: %.0f deg/s", val),
                val -> config.minerAimSpeed = val));
        y += step;

        this.addRenderableWidget(new ValueSlider(x, y, w, 20, 30.0, 360.0, 15.0, config.minerFov,
                val -> String.format(Locale.ROOT, "FOV Cone: %.0f deg", val),
                val -> config.minerFov = (int) Math.round(val)));
        y += step;

        this.addRenderableWidget(new ValueSlider(x, y, w, 20, 0.0, 15.0, 1.0, config.recentCutoff,
                val -> String.format(Locale.ROOT, "Pingless Cutoff: %.0f", val),
                val -> config.recentCutoff = (int) Math.round(val)));
    }

    private void buildFiltersTab(int x, int w, int y, int step) {
        this.addRenderableWidget(Button.builder(toggleText("Mithril (Wool/Prism/Clay)", config.filterMithril), btn -> {
            config.filterMithril = !config.filterMithril;
            btn.setMessage(toggleText("Mithril (Wool/Prism/Clay)", config.filterMithril));
            config.save();
        }).bounds(x, y, w, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Titanium (Polished Diorite)", config.filterTitanium), btn -> {
            config.filterTitanium = !config.filterTitanium;
            btn.setMessage(toggleText("Titanium (Polished Diorite)", config.filterTitanium));
            config.save();
        }).bounds(x, y, w, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Gemstones (Stained Glass)", config.filterGemstones), btn -> {
            config.filterGemstones = !config.filterGemstones;
            btn.setMessage(toggleText("Gemstones (Stained Glass)", config.filterGemstones));
            config.save();
        }).bounds(x, y, w, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Gold Blocks", config.filterGold), btn -> {
            config.filterGold = !config.filterGold;
            btn.setMessage(toggleText("Gold Blocks", config.filterGold));
            config.save();
        }).bounds(x, y, w, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Vanilla Ores", config.filterOres), btn -> {
            config.filterOres = !config.filterOres;
            btn.setMessage(toggleText("Vanilla Ores", config.filterOres));
            config.save();
        }).bounds(x, y, w, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Stone / Hardstone", config.filterStone), btn -> {
            config.filterStone = !config.filterStone;
            btn.setMessage(toggleText("Stone / Hardstone", config.filterStone));
            config.save();
        }).bounds(x, y, w, 20).build());
        y += step;

        int leftW = 104;
        this.addRenderableWidget(Button.builder(toggleText("Custom", config.filterCustom), btn -> {
            config.filterCustom = !config.filterCustom;
            btn.setMessage(toggleText("Custom", config.filterCustom));
            config.save();
        }).bounds(x, y, leftW, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("§eEdit Blocks (" + config.customBlocks.size() + ") ->"),
                btn -> {
                    if (this.minecraft != null) {
                        this.minecraft.gui.setScreen(new CustomBlockPickerScreen(this, config));
                    }
                }
        ).bounds(x + leftW + 4, y, w - leftW - 4, 20).build());
    }

    private void buildCombatTab(int x, int w, int y, int step) {
        int halfW = (w - 4) / 2;

        // Row 1: Enable + Activation Mode (Toggle vs Hold LMB)
        this.addRenderableWidget(Button.builder(toggleText("Combat", config.combatEnabled), btn -> {
            config.combatEnabled = !config.combatEnabled;
            if (!config.combatEnabled && this.minecraft != null) {
                AutoCombat.softStop(this.minecraft);
            }
            btn.setMessage(toggleText("Combat", config.combatEnabled));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(combatActModeText(), btn -> {
            config.combatHoldToActivate = !config.combatHoldToActivate;
            btn.setMessage(combatActModeText());
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        // Row 2: FreeLook + Movement Fix
        this.addRenderableWidget(Button.builder(toggleText("FreeLook", config.combatFreeLook), btn -> {
            config.combatFreeLook = !config.combatFreeLook;
            if (!config.combatFreeLook && this.minecraft != null) {
                AutoCombat.resetState(this.minecraft);
            }
            btn.setMessage(toggleText("FreeLook", config.combatFreeLook));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("MoveFix", config.combatMovementFix), btn -> {
            config.combatMovementFix = !config.combatMovementFix;
            btn.setMessage(toggleText("MoveFix", config.combatMovementFix));
            config.save();
        }).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        // Row 3: Target Filter Mode + Line of Sight
        this.addRenderableWidget(Button.builder(combatTargetModeText(), btn -> {
            config.combatTargetMode = (config.combatTargetMode + 1) % 3;
            btn.setMessage(combatTargetModeText());
            config.save();
        }).bounds(x, y, halfW + 24, 20).build());

        this.addRenderableWidget(Button.builder(toggleText("LOS", config.combatRequireLos), btn -> {
            config.combatRequireLos = !config.combatRequireLos;
            btn.setMessage(toggleText("LOS", config.combatRequireLos));
            config.save();
        }).bounds(x + halfW + 28, y, w - halfW - 28, 20).build());
        y += step;

        // Row 4: Reach
        this.addRenderableWidget(new ValueSlider(x, y, w, 20, 2.5, 4.5, 0.1, config.combatRange,
                val -> "Reach: " + String.format(Locale.ROOT, "%.1f blocks", val),
                val -> config.combatRange = val));
        y += step;

        // Row 5: Aim Speed + Head Return Speed (after unlocking from target)
        this.addRenderableWidget(new ValueSlider(x, y, halfW, 20, 60.0, 720.0, 20.0, config.combatAimSpeed,
                val -> val >= 700.0 ? "Aim: Instant" : String.format(Locale.ROOT, "Aim: %.0f°/s", val),
                val -> config.combatAimSpeed = val));

        this.addRenderableWidget(new ValueSlider(x + halfW + 4, y, w - halfW - 4, 20, 60.0, 1000.0, 20.0, config.combatReturnSpeed,
                val -> val >= 980.0 ? "Return: Instant" : String.format(Locale.ROOT, "Return: %.0f°/s", val),
                val -> config.combatReturnSpeed = val));
        y += step;

        // Row 6: FOV Cone
        this.addRenderableWidget(new ValueSlider(x, y, w, 20, 30.0, 360.0, 15.0, config.combatFov,
                val -> String.format(Locale.ROOT, "FOV Cone: %.0f deg", val),
                val -> config.combatFov = (int) Math.round(val)));
        y += step;

        // Row 7: CPS Slider + Mob Scanner GUI button
        this.addRenderableWidget(new ValueSlider(x, y, halfW - 8, 20, 2.0, 16.0, 0.5, config.combatCps,
                val -> String.format(Locale.ROOT, "CPS: %.1f", val),
                val -> config.combatCps = val));

        this.addRenderableWidget(Button.builder(
                Component.literal("§eMob Scanner (" + config.customMobs.size() + ") ->"),
                btn -> {
                    if (this.minecraft != null) {
                        this.minecraft.gui.setScreen(new MobScannerScreen(this, config));
                    }
                }
        ).bounds(x + halfW - 4, y, w - halfW + 4, 20).build());
    }

    private void buildSkyBlockTab(int x, int w, int y, int step) {
        int halfW = (w - 4) / 2;
        this.addRenderableWidget(Button.builder(
                toggleText("Experiments", Config.INSTANCE.getAutoExperiments()),
                btn -> {
                    Config.INSTANCE.toggleAutoExperiments();
                    btn.setMessage(toggleText("Experiments", Config.INSTANCE.getAutoExperiments()));
                }
        ).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(
                toggleText("Close Exp", Config.INSTANCE.getAutoCloseExperiments()),
                btn -> {
                    Config.INSTANCE.setAutoCloseExperiments(!Config.INSTANCE.getAutoCloseExperiments());
                    btn.setMessage(toggleText("Close Exp", Config.INSTANCE.getAutoCloseExperiments()));
                }
        ).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        this.addRenderableWidget(new ValueSlider(
                x, y, w, 20, 0.0, 2000.0, 10.0, Config.INSTANCE.getAutoExperimentsDelay(),
                v -> "Exp Delay: " + Math.round(v) + " ms",
                v -> Config.INSTANCE.setAutoExperimentsDelay(Math.round(v))
        ));
        y += step;

        this.addRenderableWidget(Button.builder(
                toggleText("Bazaar Tracker", Config.INSTANCE.getBazaarTrackerEnabled()),
                btn -> {
                    Config.INSTANCE.setBazaarTrackerEnabled(!Config.INSTANCE.getBazaarTrackerEnabled());
                    btn.setMessage(toggleText("Bazaar Tracker", Config.INSTANCE.getBazaarTrackerEnabled()));
                }
        ).bounds(x, y, w, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(
                toggleText("Auto Forge", Config.INSTANCE.getAutoForgeEnabled()),
                btn -> {
                    Config.INSTANCE.setAutoForgeEnabled(!Config.INSTANCE.getAutoForgeEnabled());
                    btn.setMessage(toggleText("Auto Forge", Config.INSTANCE.getAutoForgeEnabled()));
                }
        ).bounds(x, y, w, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(
                toggleText("Auto Sell", Config.INSTANCE.getAutoSellEnabled()),
                btn -> {
                    Config.INSTANCE.setAutoSellEnabled(!Config.INSTANCE.getAutoSellEnabled());
                    btn.setMessage(toggleText("Auto Sell", Config.INSTANCE.getAutoSellEnabled()));
                }
        ).bounds(x, y, w, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Auto Dojo", config.dojoEnabled), btn -> {
            config.dojoEnabled = !config.dojoEnabled;
            if (!config.dojoEnabled && this.minecraft != null) {
                AutoDojo.resetAll(this.minecraft);
            }
            btn.setMessage(toggleText("Auto Dojo", config.dojoEnabled));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("§eDojo Settings ->"),
                btn -> {
                    if (this.minecraft != null) {
                        this.minecraft.gui.setScreen(new DojoScreen(this, config));
                    }
                }
        ).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
        y += step;

        this.addRenderableWidget(Button.builder(toggleText("Storage UI", config.storageOverlayEnabled), btn -> {
            config.storageOverlayEnabled = !config.storageOverlayEnabled;
            btn.setMessage(toggleText("Storage UI", config.storageOverlayEnabled));
            config.save();
        }).bounds(x, y, halfW, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("§eView Storage ->"),
                btn -> {
                    if (this.minecraft != null) {
                        this.minecraft.gui.setScreen(new StorageOverviewScreen(this, false));
                    }
                }
        ).bounds(x + halfW + 4, y, w - halfW - 4, 20).build());
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, this.width, this.height, 0x66000000);
        graphics.fill(panelX, panelY, panelX + PANEL_WIDTH, panelY + PANEL_HEIGHT, 0xEB14161D);
        graphics.fill(panelX, panelY, panelX + PANEL_WIDTH, panelY + 24, 0xFF1F2330);
        graphics.fill(panelX, panelY + 24, panelX + PANEL_WIDTH, panelY + 25, 0xFF5865F2);
        graphics.outline(panelX, panelY, PANEL_WIDTH, PANEL_HEIGHT, 0xFF32384D);

        graphics.centeredText(this.font, "METE SKYBLOCK", panelX + PANEL_WIDTH / 2 - 14, panelY + 8, 0xFFFFFFFF);

        String footer = (listening != ListenTarget.NONE)
                ? "Press any key to bind  •  ESC to cancel"
                : shortKey(menuKey) + ": Menu  •  "
                  + shortKey(minerToggleKey) + ": Miner  •  "
                  + shortKey(combatToggleKey) + ": Combat";
        graphics.centeredText(
                this.font,
                footer,
                panelX + PANEL_WIDTH / 2,
                panelY + PANEL_HEIGHT - 14,
                0xFF9AA0B4
        );
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (listening == ListenTarget.MENU) {
            if (event.key() == InputConstants.KEY_ESCAPE) {
                listening = ListenTarget.NONE;
                refreshBindButtons();
                return true;
            }
            InputConstants.Key chosen = InputConstants.getKey(event);
            if (!chosen.equals(InputConstants.UNKNOWN)) {
                menuKey.setKey(chosen);
                KeyMapping.resetMapping();
                if (this.minecraft != null) {
                    this.minecraft.options.save();
                }
                this.openedAtMs = System.currentTimeMillis();
            }
            listening = ListenTarget.NONE;
            refreshBindButtons();
            return true;
        }

        if (listening == ListenTarget.MINER || listening == ListenTarget.COMBAT) {
            if (event.key() == InputConstants.KEY_ESCAPE) {
                listening = ListenTarget.NONE;
                refreshBindButtons();
                return true;
            }
            KeyMapping target = (listening == ListenTarget.MINER) ? minerToggleKey : combatToggleKey;
            if (event.key() == InputConstants.KEY_DELETE || event.key() == InputConstants.KEY_BACKSPACE) {
                target.setKey(InputConstants.UNKNOWN);
            } else {
                target.setKey(InputConstants.getKey(event));
            }
            KeyMapping.resetMapping();
            if (this.minecraft != null) {
                this.minecraft.options.save();
            }
            listening = ListenTarget.NONE;
            refreshBindButtons();
            return true;
        }

        if (System.currentTimeMillis() - openedAtMs > 150L && KeyMappingHelper.isActiveAndMatches(menuKey, event)) {
            this.onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        config.save();
        super.onClose();
    }

    private static Component tabText(String name, boolean active) {
        return Component.literal(active ? "§b[" + name + "]" : "§7" + name);
    }

    private static Component toggleText(String label, boolean state) {
        return Component.literal(label + ": " + (state ? "§aON" : "§cOFF"));
    }

    private Component combatActModeText() {
        return Component.literal("Act: " + (config.combatHoldToActivate ? "§eHold LMB" : "§bToggle"));
    }

    private Component combatTargetModeText() {
        String mode = switch (config.combatTargetMode) {
            case 0 -> "§cHostile+Cust";
            case 1 -> "§eCustom Only";
            default -> "§fAll Mobs";
        };
        return Component.literal("Target: " + mode);
    }

    private class ValueSlider extends AbstractSliderButton {
        private final double min;
        private final double max;
        private final double step;
        private final DoubleFunction<String> formatter;
        private final DoubleConsumer onChange;

        ValueSlider(int x, int y, int width, int height, double min, double max, double step,
                    double initialValue, DoubleFunction<String> formatter, DoubleConsumer onChange) {
            super(x, y, width, height, Component.empty(), toNormalized(initialValue, min, max));
            this.min = min;
            this.max = max;
            this.step = step;
            this.formatter = formatter;
            this.onChange = onChange;
            this.updateMessage();
        }

        private static double toNormalized(double value, double min, double max) {
            double clamped = Math.max(min, Math.min(max, value));
            return (clamped - min) / (max - min);
        }

        private double toSteppedValue() {
            double raw = min + this.value * (max - min);
            double stepped = Math.round(raw / step) * step;
            return Math.max(min, Math.min(max, stepped));
        }

        void syncValue(double value) {
            this.value = toNormalized(value, min, max);
            this.updateMessage();
        }

        @Override
        protected void updateMessage() {
            this.setMessage(Component.literal(formatter.apply(toSteppedValue())));
        }

        @Override
        protected void applyValue() {
            onChange.accept(toSteppedValue());
        }

        @Override
        public void onRelease(MouseButtonEvent event) {
            super.onRelease(event);
            config.save();
        }
    }
}
