package com.sativexx.xpboost.models;

/** Tracks an in-progress boost for a player: its multiplier and when it expires. */
public class ActiveBoost {

    private final double multiplier;
    private final long expiresAtMillis;
    private final String tierName;

    public ActiveBoost(double multiplier, long expiresAtMillis, String tierName) {
        this.multiplier = multiplier;
        this.expiresAtMillis = expiresAtMillis;
        this.tierName = tierName;
    }

    public double getMultiplier() {
        return multiplier;
    }

    public long getExpiresAtMillis() {
        return expiresAtMillis;
    }

    public String getTierName() {
        return tierName;
    }

    public boolean isExpired() {
        return System.currentTimeMillis() >= expiresAtMillis;
    }

    public long getRemainingSeconds() {
        return Math.max(0, (expiresAtMillis - System.currentTimeMillis()) / 1000);
    }
}
