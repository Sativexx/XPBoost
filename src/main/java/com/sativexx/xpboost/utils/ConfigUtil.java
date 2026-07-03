package com.sativexx.xpboost.utils;

import org.bukkit.configuration.ConfigurationSection;

import java.util.logging.Logger;

/**
 * Small set of "safe" config readers used throughout this plugin so a mistake in
 * config.yml - a letter where a number should be, a negative duration, a stray
 * typo in a boolean - falls back to a sane default and logs a clear warning,
 * instead of crashing, silently misbehaving, or disabling a whole feature.
 *
 * Bukkit's own ConfigurationSection#getDouble/getLong/getBoolean already fall
 * back to the default you pass in when a value isn't the right *type* at all
 * (e.g. "abc" where a number is expected) - but they don't know what counts as
 * a *valid* value for a given setting (a multiplier of -5, a duration of 0
 * seconds, an interval of 0 ticks), and they don't tell anyone a fallback even
 * happened. This class adds both: type-checking with a sanity bound, and a
 * warning naming exactly which setting was wrong and what default was used.
 */
public final class ConfigUtil {

    private ConfigUtil() {
    }

    /** Reads a double that must be strictly greater than 0; falls back (with a warning) otherwise. */
    public static double getPositiveDouble(ConfigurationSection section, String path, double fallback,
                                           Logger logger, String description) {
        if (!section.isSet(path)) {
            return fallback;
        }

        Object raw = section.get(path);
        if (!(raw instanceof Number)) {
            logger.warning("Config value '" + fullPath(section, path) + "' (" + description
                    + ") should be a number but was '" + raw + "'. Using default: " + fallback);
            return fallback;
        }

        double value = ((Number) raw).doubleValue();
        if (value <= 0) {
            logger.warning("Config value '" + fullPath(section, path) + "' (" + description
                    + ") must be greater than 0, but was " + value + ". Using default: " + fallback);
            return fallback;
        }

        return value;
    }

    /** Reads a double with no sanity bound beyond "is actually a number" (e.g. 0 legitimately means "off"). */
    public static double getDoubleOrDefault(ConfigurationSection section, String path, double fallback,
                                            Logger logger, String description) {
        if (!section.isSet(path)) {
            return fallback;
        }

        Object raw = section.get(path);
        if (!(raw instanceof Number)) {
            logger.warning("Config value '" + fullPath(section, path) + "' (" + description
                    + ") should be a number but was '" + raw + "'. Using default: " + fallback);
            return fallback;
        }

        return ((Number) raw).doubleValue();
    }

    /** Reads a whole number that must be >= minimum; falls back (with a warning) otherwise. */
    public static long getBoundedLong(ConfigurationSection section, String path, long fallback, long minimum,
                                      Logger logger, String description) {
        if (!section.isSet(path)) {
            return fallback;
        }

        Object raw = section.get(path);
        if (!(raw instanceof Number)) {
            logger.warning("Config value '" + fullPath(section, path) + "' (" + description
                    + ") should be a whole number but was '" + raw + "'. Using default: " + fallback);
            return fallback;
        }

        long value = ((Number) raw).longValue();
        if (value < minimum) {
            logger.warning("Config value '" + fullPath(section, path) + "' (" + description
                    + ") must be at least " + minimum + ", but was " + value + ". Using default: " + fallback);
            return fallback;
        }

        return value;
    }

    /** Reads a boolean; falls back (with a warning) if the value present isn't actually a boolean. */
    public static boolean getBoolean(ConfigurationSection section, String path, boolean fallback,
                                     Logger logger, String description) {
        if (!section.isSet(path)) {
            return fallback;
        }

        Object raw = section.get(path);
        if (!(raw instanceof Boolean)) {
            logger.warning("Config value '" + fullPath(section, path) + "' (" + description
                    + ") should be true/false but was '" + raw + "'. Using default: " + fallback);
            return fallback;
        }

        return (Boolean) raw;
    }

    private static String fullPath(ConfigurationSection section, String path) {
        String base = section.getCurrentPath();
        return (base == null || base.isEmpty()) ? path : base + "." + path;
    }
}