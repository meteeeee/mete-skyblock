package com.metes.autoexperiments.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.nio.file.Path;

/**
 * Stores and persists AutoExperiments configuration in config/autoexperiments.json.
 */
public class Config {
    public static final Config INSTANCE = new Config();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static File configFile;

    private boolean autoExperiments = true;
    private boolean autoCloseExperiments = true;
    private long autoExperimentsDelay = 100L;
    private boolean bazaarTrackerEnabled = true;
    private boolean autoForgeEnabled = true;
    private boolean autoSellEnabled = true;

    public boolean getAutoExperiments() {
        return autoExperiments;
    }

    public boolean getAutoCloseExperiments() {
        return autoCloseExperiments;
    }

    public long getAutoExperimentsDelay() {
        return autoExperimentsDelay;
    }

    public boolean getBazaarTrackerEnabled() {
        return bazaarTrackerEnabled;
    }

    public boolean getAutoForgeEnabled() {
        return autoForgeEnabled;
    }

    public boolean getAutoSellEnabled() {
        return autoSellEnabled;
    }

    public void setAutoExperiments(boolean value) {
        autoExperiments = value;
        save();
    }

    public void setAutoCloseExperiments(boolean value) {
        autoCloseExperiments = value;
        save();
    }

    public void setAutoExperimentsDelay(long value) {
        autoExperimentsDelay = Math.max(0L, Math.min(2000L, value));
        save();
    }

    public void setBazaarTrackerEnabled(boolean value) {
        bazaarTrackerEnabled = value;
        save();
    }

    public void setAutoForgeEnabled(boolean value) {
        autoForgeEnabled = value;
        save();
    }

    public void setAutoSellEnabled(boolean value) {
        autoSellEnabled = value;
        save();
    }

    public void toggleAutoExperiments() {
        autoExperiments = !autoExperiments;
        save();
    }

    public void init(Path configDir) {
        configFile = new File(configDir.toFile(), "autoexperiments.json");
        load();
    }

    public void load() {
        if (configFile == null || !configFile.exists()) {
            return;
        }
        try (FileReader reader = new FileReader(configFile)) {
            ConfigData data = GSON.fromJson(reader, ConfigData.class);
            if (data != null) {
                autoExperiments = data.autoExperiments;
                autoCloseExperiments = data.autoCloseExperiments;
                autoExperimentsDelay = Math.max(0L, Math.min(2000L, data.autoExperimentsDelay));
                bazaarTrackerEnabled = data.bazaarTrackerEnabled;
                autoForgeEnabled = data.autoForgeEnabled;
                autoSellEnabled = data.autoSellEnabled;
            }
        } catch (Exception e) {
            System.out.println("AutoExperiments: Failed to load config: " + e.getMessage());
        }
    }

    public void save() {
        if (configFile == null) {
            return;
        }
        try {
            File parent = configFile.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            try (FileWriter writer = new FileWriter(configFile)) {
                ConfigData data = new ConfigData();
                data.autoExperiments = autoExperiments;
                data.autoCloseExperiments = autoCloseExperiments;
                data.autoExperimentsDelay = autoExperimentsDelay;
                data.bazaarTrackerEnabled = bazaarTrackerEnabled;
                data.autoForgeEnabled = autoForgeEnabled;
                data.autoSellEnabled = autoSellEnabled;
                GSON.toJson(data, writer);
            }
        } catch (Exception e) {
            System.out.println("AutoExperiments: Failed to save config: " + e.getMessage());
        }
    }

    private static class ConfigData {
        boolean autoExperiments = true;
        boolean autoCloseExperiments = true;
        long autoExperimentsDelay = 100L;
        boolean bazaarTrackerEnabled = true;
        boolean autoForgeEnabled = true;
        boolean autoSellEnabled = true;
    }
}
