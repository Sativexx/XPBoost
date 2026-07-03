package com.sativexx.xpboost.models;

/** Represents one boost tier as defined in config.yml (e.g. "small" = 1.5x for 1 hour). */
public class BoostTier {

    private final String name;
    private final double multiplier;
    private final long durationSeconds;

    public BoostTier(String name, double multiplier, long durationSeconds) {
        this.name = name;
        this.multiplier = multiplier;
        this.durationSeconds = durationSeconds;
    }

    public String getName() {
        return name;
    }

    public double getMultiplier() {
        return multiplier;
    }

    public long getDurationSeconds() {
        return durationSeconds;
    }
}
