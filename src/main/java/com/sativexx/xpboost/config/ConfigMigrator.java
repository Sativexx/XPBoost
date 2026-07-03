package com.sativexx.xpboost.config;

import com.sativexx.xpboost.XPBoostPlugin;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.logging.Level;

/**
 * Detects an outdated config.yml on startup and migrates it automatically:
 * the user's existing values are preserved, a versioned backup is always
 * kept, and the live file is only ever replaced once the merge has fully
 * succeeded (built in a temp file first) so a mid-migration failure can't
 * leave config.yml half-written.
 */
public class ConfigMigrator {

    /** Bump this whenever config.yml's structure changes and needs migrating. */
    public static final int CURRENT_CONFIG_VERSION = 1;

    /** Sections that are free-form / user-defined - copied wholesale rather than key-by-key. */
    private static final List<String> PASSTHROUGH_SECTIONS = List.of("boosts");

    private ConfigMigrator() {
    }

    public static void migrateIfNeeded(XPBoostPlugin plugin) {
        File configFile = new File(plugin.getDataFolder(), "config.yml");
        if (!configFile.exists()) return; // saveDefaultConfig() already handled first-run

        YamlConfiguration existing = YamlConfiguration.loadConfiguration(configFile);
        int existingVersion = existing.getInt("config-version", 0);

        if (existingVersion >= CURRENT_CONFIG_VERSION) return; // up to date, nothing to do

        plugin.getLogger().warning("Your config.yml is out of date (v" + existingVersion
                + " -> v" + CURRENT_CONFIG_VERSION + "). Migrating automatically - "
                + "your existing settings will be preserved, and a backup will be kept.");

        File backup = new File(plugin.getDataFolder(), "config-old-v" + existingVersion + ".yml");
        File tempFile = new File(plugin.getDataFolder(), "config.yml.tmp");

        try {
            // 1. Back up the untouched original - never destroyed, always recoverable.
            Files.copy(configFile.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);

            // 2. Load the fresh template shipped in the jar into a TEMP file, not the live one -
            //    if anything below fails, config.yml on disk is never touched.
            InputStream defaultStream = plugin.getResource("config.yml");
            if (defaultStream == null) {
                plugin.getLogger().severe("Could not find bundled config.yml template - skipping migration.");
                return;
            }
            Files.copy(defaultStream, tempFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

            YamlConfiguration fresh = YamlConfiguration.loadConfiguration(tempFile);

            // 3. Passthrough sections: user's entire section wins, whatever keys it has.
            for (String section : PASSTHROUGH_SECTIONS) {
                if (existing.isConfigurationSection(section)) {
                    fresh.set(section, existing.getConfigurationSection(section));
                }
            }

            // 4. Everything else: for every key the user had, if that key still exists in the
            //    new template, keep the user's value. Keys the template no longer has are
            //    dropped from the live file (but remain in the backup) and logged.
            for (String key : existing.getKeys(true)) {
                if (key.equals("config-version")) continue;
                if (PASSTHROUGH_SECTIONS.stream().anyMatch(s -> key.equals(s) || key.startsWith(s + "."))) continue;
                if (existing.isConfigurationSection(key)) continue;

                if (fresh.contains(key)) {
                    fresh.set(key, existing.get(key));
                } else {
                    plugin.getLogger().info("Config setting '" + key + "' no longer exists and was dropped "
                            + "(still present in " + backup.getName() + " if you need it).");
                }
            }

            fresh.set("config-version", CURRENT_CONFIG_VERSION);
            fresh.save(tempFile);

            // 5. Only now, once the merge fully succeeded, replace the live file.
            Files.move(tempFile.toPath(), configFile.toPath(), StandardCopyOption.REPLACE_EXISTING);

            plugin.getLogger().info("Config migration complete. Old file backed up as " + backup.getName() + ".");
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "Config migration failed - your original config.yml was left "
                    + "untouched. Fix the issue and restart, or delete config.yml to regenerate defaults.", ex);
        } finally {
            // Clean up the temp file if it's still lying around (e.g. an exception before the move).
            if (tempFile.exists()) {
                tempFile.delete();
            }
        }
    }
}