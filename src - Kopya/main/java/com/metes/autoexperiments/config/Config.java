package com.metes.autoexperiments.config;

import com.holdattack.HoldAttackClient;
import com.holdattack.HoldAttackConfig;

import java.nio.file.Path;

/**
 * Facade delegating SkyBlock solver & automation settings into unified HoldAttackConfig (config/holdattack.json).
 */
public class Config {
    public static final Config INSTANCE = new Config();

    private boolean fallbackAutoExperiments = true;
    private boolean fallbackAutoCloseExperiments = true;
    private long fallbackAutoExperimentsDelay = 100L;
    private boolean fallbackBazaarTrackerEnabled = true;
    private boolean fallbackAutoForgeEnabled = true;
    private boolean fallbackAutoSellEnabled = true;

    public boolean getAutoExperiments() {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        return cfg != null ? cfg.autoExperiments : fallbackAutoExperiments;
    }

    public boolean getAutoCloseExperiments() {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        return cfg != null ? cfg.autoCloseExperiments : fallbackAutoCloseExperiments;
    }

    public long getAutoExperimentsDelay() {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        return cfg != null ? cfg.autoExperimentsDelay : fallbackAutoExperimentsDelay;
    }

    public boolean getBazaarTrackerEnabled() {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        return cfg != null ? cfg.bazaarTrackerEnabled : fallbackBazaarTrackerEnabled;
    }

    public boolean getAutoForgeEnabled() {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        return cfg != null ? cfg.autoForgeEnabled : fallbackAutoForgeEnabled;
    }

    public boolean getAutoSellEnabled() {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        return cfg != null ? cfg.autoSellEnabled : fallbackAutoSellEnabled;
    }

    public void setAutoExperiments(boolean value) {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg != null) {
            cfg.autoExperiments = value;
            cfg.save();
        } else {
            fallbackAutoExperiments = value;
        }
    }

    public void setAutoCloseExperiments(boolean value) {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg != null) {
            cfg.autoCloseExperiments = value;
            cfg.save();
        } else {
            fallbackAutoCloseExperiments = value;
        }
    }

    public void setAutoExperimentsDelay(long value) {
        long clamped = Math.max(0L, Math.min(2000L, value));
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg != null) {
            cfg.autoExperimentsDelay = clamped;
            cfg.save();
        } else {
            fallbackAutoExperimentsDelay = clamped;
        }
    }

    public void setBazaarTrackerEnabled(boolean value) {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg != null) {
            cfg.bazaarTrackerEnabled = value;
            cfg.save();
        } else {
            fallbackBazaarTrackerEnabled = value;
        }
    }

    public void setAutoForgeEnabled(boolean value) {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg != null) {
            cfg.autoForgeEnabled = value;
            cfg.save();
        } else {
            fallbackAutoForgeEnabled = value;
        }
    }

    public void setAutoSellEnabled(boolean value) {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg != null) {
            cfg.autoSellEnabled = value;
            cfg.save();
        } else {
            fallbackAutoSellEnabled = value;
        }
    }

    public void toggleAutoExperiments() {
        setAutoExperiments(!getAutoExperiments());
    }

    public void init(Path configDir) {
        // Unified under HoldAttackConfig
    }

    public void load() {
        // Unified under HoldAttackConfig
    }

    public void save() {
        HoldAttackConfig cfg = HoldAttackClient.getConfig();
        if (cfg != null) {
            cfg.save();
        }
    }
}
