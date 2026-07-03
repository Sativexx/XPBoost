package com.sativexx.xpboost.managers;

import com.sativexx.xpboost.XPBoostPlugin;
import com.sativexx.xpboost.models.ActiveBoost;
import com.sativexx.xpboost.models.BoostTier;
import com.sativexx.xpboost.utils.ConfigUtil;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public class BoostManager {

    private final XPBoostPlugin plugin;
    private final File storageFile;

    /** Hard-coded absolute ceiling on max-multiplier itself - not configurable, on purpose. */
    private static final double ABSOLUTE_MAX_MULTIPLIER = 10.0;

    /** Tier names that can't be used, since they'd be unreachable behind a built-in subcommand
     *  (e.g. a tier named "set" would mean "/xpboost set" always hits handleSet() instead). */
    private static final Set<String> RESERVED_SUBCOMMANDS =
            Set.of("list", "tiers", "clear", "info", "status", "set", "reload");

    /** tier name (lowercase) -> tier definition, loaded from config.yml */
    private final Map<String, BoostTier> tiers = new LinkedHashMap<>();

    /** player UUID -> currently active boost, if any. This is the in-memory mirror of boosts.yml. */
    private final Map<UUID, ActiveBoost> activeBoosts = new ConcurrentHashMap<>();

    /**
     * player UUID -> a boost that was active when the player logged off, frozen as
     * "how much time was left" instead of an absolute expiry. While a player is offline
     * they can't earn XP anyway, so the clock stops here and only starts again once
     * resumeBoost() converts it back into an absolute expiry on rejoin.
     */
    private final Map<UUID, PausedBoost> pausedBoosts = new ConcurrentHashMap<>();

    /** player UUID -> scheduled task that will expire/notify when the boost runs out */
    private final Map<UUID, BukkitTask> expiryTasks = new ConcurrentHashMap<>();

    /** player UUID -> scheduled task that fires the "time's almost up" warning */
    private final Map<UUID, BukkitTask> warningTasks = new ConcurrentHashMap<>();

    /**
     * player UUID -> the last time (System.currentTimeMillis()) that player *used the
     * activation command*. This is deliberately separate from activeBoosts/expiresAt:
     * it exists purely to rate-limit command usage (accidental double-taps, macros,
     * or lag-induced spam), not to track the boost itself. Not persisted to disk on
     * purpose - a cooldown resetting on restart is fine, unlike an active boost.
     */
    private final Map<UUID, Long> lastCommandUse = new ConcurrentHashMap<>();

    /** Loaded from config.yml "cooldown-seconds". 0 (or negative) disables the cooldown entirely. */
    private long cooldownSeconds = 0;

    /** Loaded from config.yml "max-multiplier", itself hard-capped at ABSOLUTE_MAX_MULTIPLIER. */
    private double maxMultiplier = 10.0;

    // --- "time's almost up" warning settings, loaded from config.yml "warning.*" ---
    private boolean warningEnabled = true;
    private long warningSecondsBeforeExpiry = 60;
    private boolean warningChatEnabled = true;
    private boolean warningTitleEnabled = true;
    private long warningTitleFadeInTicks = 10;
    private long warningTitleStayTicks = 40;
    private long warningTitleFadeOutTicks = 10;

    // --- cache purge settings, loaded from config.yml "cache-purge.*" ---
    private boolean cachePurgeEnabled = true;
    private long cachePurgeIntervalHours = 24;
    private long pausedBoostMaxAgeDays = 30;

    public BoostManager(XPBoostPlugin plugin) {
        this.plugin = plugin;
        this.storageFile = new File(plugin.getDataFolder(), "boosts.yml");
    }

    // ---------------------------------------------------------------------
    //  Tier config (config.yml)
    // ---------------------------------------------------------------------

    /**
     * Re-reads the "boosts" section of config.yml, plus max-multiplier/cooldown/warning
     * settings. Existing active boosts are left untouched, except for a re-cap of their
     * multiplier if max-multiplier has since been lowered below what they're currently using.
     */
    public void loadTiersFromConfig() {
        tiers.clear();

        this.maxMultiplier = ConfigUtil.getPositiveDouble(plugin.getConfig(), "max-multiplier", 10.0,
                plugin.getLogger(), "max-multiplier");
        if (this.maxMultiplier > ABSOLUTE_MAX_MULTIPLIER) {
            plugin.getLogger().warning("Config value 'max-multiplier' (" + this.maxMultiplier
                    + "x) exceeds the plugin's hard-coded absolute ceiling of " + ABSOLUTE_MAX_MULTIPLIER
                    + "x and has been capped to " + ABSOLUTE_MAX_MULTIPLIER + "x.");
            this.maxMultiplier = ABSOLUTE_MAX_MULTIPLIER;
        }

        ConfigurationSection section = plugin.getConfig().getConfigurationSection("boosts");

        if (section != null) {
            for (String key : section.getKeys(false)) {
                String tierName = key.toLowerCase();

                if (RESERVED_SUBCOMMANDS.contains(tierName)) {
                    plugin.getLogger().warning("Tier name '" + tierName + "' conflicts with a built-in "
                            + "subcommand and would never be reachable via /xpboost " + tierName
                            + " - skipping this tier. Rename it in config.yml.");
                    continue;
                }

                double multiplier = ConfigUtil.getPositiveDouble(section, key + ".multiplier", 1.0,
                        plugin.getLogger(), "multiplier for tier '" + tierName + "'");
                multiplier = clampMultiplier(multiplier, "multiplier for tier '" + tierName + "'");
                long duration = ConfigUtil.getBoundedLong(section, key + ".duration-seconds", 300, 1,
                        plugin.getLogger(), "duration-seconds for tier '" + tierName + "'");
                tiers.put(tierName, new BoostTier(tierName, multiplier, duration));
            }
        }

        if (tiers.isEmpty()) {
            plugin.getLogger().warning("No usable tiers found under 'boosts' in config.yml "
                    + "(section missing, empty, or every entry was invalid/reserved). "
                    + "Falling back to built-in default tiers: small (1.5x/1h), medium (2.0x/30m), large (5.0x/5m).");
            tiers.put("small", new BoostTier("small", 1.5, 3600));
            tiers.put("medium", new BoostTier("medium", 2.0, 1800));
            tiers.put("large", new BoostTier("large", 5.0, 300));
        }

        this.cooldownSeconds = ConfigUtil.getBoundedLong(plugin.getConfig(), "cooldown-seconds", 0, 0,
                plugin.getLogger(), "cooldown-seconds");

        loadWarningConfig();
        loadCachePurgeConfig();
        reclampActiveAndPausedBoosts();
    }

    /** Re-reads the "warning.*" settings that control the near-expiry chat/title alert. */
    private void loadWarningConfig() {
        this.warningEnabled = ConfigUtil.getBoolean(plugin.getConfig(), "warning.enabled", true,
                plugin.getLogger(), "warning.enabled");
        this.warningSecondsBeforeExpiry = ConfigUtil.getBoundedLong(plugin.getConfig(),
                "warning.seconds-before-expiry", 60, 1, plugin.getLogger(), "warning.seconds-before-expiry");
        this.warningChatEnabled = ConfigUtil.getBoolean(plugin.getConfig(), "warning.chat-enabled", true,
                plugin.getLogger(), "warning.chat-enabled");
        this.warningTitleEnabled = ConfigUtil.getBoolean(plugin.getConfig(), "warning.title-enabled", true,
                plugin.getLogger(), "warning.title-enabled");
        this.warningTitleFadeInTicks = ConfigUtil.getBoundedLong(plugin.getConfig(), "warning.title-fade-in", 10, 0,
                plugin.getLogger(), "warning.title-fade-in");
        this.warningTitleStayTicks = ConfigUtil.getBoundedLong(plugin.getConfig(), "warning.title-stay", 40, 0,
                plugin.getLogger(), "warning.title-stay");
        this.warningTitleFadeOutTicks = ConfigUtil.getBoundedLong(plugin.getConfig(), "warning.title-fade-out", 10, 0,
                plugin.getLogger(), "warning.title-fade-out");
    }

    /** Re-reads the "cache-purge.*" settings that control the periodic boosts.yml cleanup. */
    private void loadCachePurgeConfig() {
        this.cachePurgeEnabled = ConfigUtil.getBoolean(plugin.getConfig(), "cache-purge.enabled", true,
                plugin.getLogger(), "cache-purge.enabled");
        this.cachePurgeIntervalHours = ConfigUtil.getBoundedLong(plugin.getConfig(), "cache-purge.interval-hours", 24, 1,
                plugin.getLogger(), "cache-purge.interval-hours");
        this.pausedBoostMaxAgeDays = ConfigUtil.getBoundedLong(plugin.getConfig(), "cache-purge.max-paused-age-days", 30, 0,
                plugin.getLogger(), "cache-purge.max-paused-age-days");
    }

    public boolean isCachePurgeEnabled() {
        return cachePurgeEnabled;
    }

    public long getCachePurgeIntervalHours() {
        return cachePurgeIntervalHours;
    }

    public Map<String, BoostTier> getTiers() {
        return tiers;
    }

    public BoostTier getTier(String name) {
        return tiers.get(name.toLowerCase());
    }

    public double getMaxMultiplier() {
        return maxMultiplier;
    }

    /**
     * Caps a multiplier at max-multiplier, logging a warning if it had to. This is the choke
     * point every *newly applied* multiplier passes through - whether it came from a tier in
     * config.yml or was handed directly to applyBoost()/forceApplyBoost().
     */
    private double clampMultiplier(double multiplier, String description) {
        if (multiplier > maxMultiplier) {
            plugin.getLogger().warning("Config value '" + description + "' (" + multiplier
                    + "x) exceeds max-multiplier (" + maxMultiplier + "x) and has been capped to "
                    + maxMultiplier + "x. Increase 'max-multiplier' in config.yml if this is intentional.");
            return maxMultiplier;
        }
        return multiplier;
    }

    /**
     * Re-applies the current max-multiplier cap to every boost already tracked in memory -
     * active or paused - lowering any that now exceed it. Runs every time tiers are (re)loaded,
     * so lowering max-multiplier and running /xpboost reload retroactively brings existing
     * boosts in line. activeBoosts already holds entries for offline players too (loaded from
     * boosts.yml at startup regardless of online status), and saveToDisk() mirrors both maps
     * straight to boosts.yml - so this covers live, paused, AND on-disk state in one pass.
     */
    private void reclampActiveAndPausedBoosts() {
        boolean changed = false;

        for (Map.Entry<UUID, ActiveBoost> entry : activeBoosts.entrySet()) {
            ActiveBoost boost = entry.getValue();
            if (boost.getMultiplier() > maxMultiplier) {
                plugin.getLogger().warning("Active boost for " + entry.getKey() + " (" + boost.getMultiplier()
                        + "x) exceeded the new max-multiplier (" + maxMultiplier + "x) and has been capped.");
                activeBoosts.put(entry.getKey(),
                        new ActiveBoost(maxMultiplier, boost.getExpiresAtMillis(), boost.getTierName()));
                changed = true;
            }
        }

        for (Map.Entry<UUID, PausedBoost> entry : pausedBoosts.entrySet()) {
            PausedBoost paused = entry.getValue();
            if (paused.multiplier > maxMultiplier) {
                plugin.getLogger().warning("Paused boost for " + entry.getKey() + " (" + paused.multiplier
                        + "x) exceeded the new max-multiplier (" + maxMultiplier + "x) and has been capped.");
                pausedBoosts.put(entry.getKey(), new PausedBoost(maxMultiplier, paused.remainingMillis, paused.tierName));
                changed = true;
            }
        }

        if (changed) {
            saveToDisk();
        }
    }

    // ---------------------------------------------------------------------
    //  Active boost lifecycle
    // ---------------------------------------------------------------------

    public void applyBoost(Player player, BoostTier tier) {
        UUID uuid = player.getUniqueId();
        double multiplier = clampMultiplier(tier.getMultiplier(),
                "multiplier passed to applyBoost() for " + player.getName());
        long expiresAt = System.currentTimeMillis() + (tier.getDurationSeconds() * 1000L);
        putBoost(uuid, new ActiveBoost(multiplier, expiresAt, tier.getName()));
    }

    public void applyBoost(Player player, double multiplier, long durationSeconds) {
        UUID uuid = player.getUniqueId();
        multiplier = clampMultiplier(multiplier, "multiplier passed to applyBoost() for " + player.getName());
        long expiresAt = System.currentTimeMillis() + (durationSeconds * 1000L);
        putBoost(uuid, new ActiveBoost(multiplier, expiresAt, null));
    }

    /**
     * Admin override: force-sets a boost on a target with an explicit duration, ignoring
     * the tier's own configured duration, the sender's cooldown, and any boost (active or
     * paused) the target already has. Used by "/xpboost set" - unlike applyBoost(), this is
     * never subject to cooldown checks and explicitly discards a paused entry rather than
     * leaving it to possibly resurface later via resumeBoost(). This also does NOT go through
     * the stacking policy below - it's an intentional bypass, not the normal activation path.
     */
    public void forceApplyBoost(Player player, double multiplier, long durationSeconds, String tierName) {
        UUID uuid = player.getUniqueId();
        multiplier = clampMultiplier(multiplier, "multiplier passed to forceApplyBoost() for " + player.getName());
        pausedBoosts.remove(uuid);
        long expiresAt = System.currentTimeMillis() + (durationSeconds * 1000L);
        putBoost(uuid, new ActiveBoost(multiplier, expiresAt, tierName));
    }

    // ---------------------------------------------------------------------
    //  Stacking policy (normal "/xpboost <tier>" activation only)
    // ---------------------------------------------------------------------

    /** Outcome of applyTierRespectingStack(), so the caller knows exactly what happened. */
    public static final class BoostApplyResult {
        public enum Type { APPLIED, STACKED, BLOCKED }

        private final Type type;
        private final double blockingMultiplier;

        private BoostApplyResult(Type type, double blockingMultiplier) {
            this.type = type;
            this.blockingMultiplier = blockingMultiplier;
        }

        static BoostApplyResult applied() {
            return new BoostApplyResult(Type.APPLIED, 0);
        }

        static BoostApplyResult stacked() {
            return new BoostApplyResult(Type.STACKED, 0);
        }

        static BoostApplyResult blocked(double existingMultiplier) {
            return new BoostApplyResult(Type.BLOCKED, existingMultiplier);
        }

        public Type getType() {
            return type;
        }

        /** Only meaningful when getType() == BLOCKED: the multiplier of the boost already active. */
        public double getBlockingMultiplier() {
            return blockingMultiplier;
        }
    }

    /**
     * Applies a tier via the normal "/xpboost <tier>" activation path, checking what the target
     * already has active first:
     *  - Nothing active: applies normally (APPLIED).
     *  - Active boost with the SAME multiplier (compared by value via sameMultiplier(), not by
     *    tier name): adds this tier's duration on top of the remaining time instead of
     *    overwriting it (STACKED).
     *  - Active boost with a DIFFERENT multiplier: refused entirely (BLOCKED) - the caller
     *    should tell the player to wait for their current boost to expire.
     */
    public BoostApplyResult applyTierRespectingStack(Player player, BoostTier tier) {
        ActiveBoost current = getActiveBoost(player);

        if (current == null) {
            applyBoost(player, tier);
            return BoostApplyResult.applied();
        }

        if (sameMultiplier(current.getMultiplier(), tier.getMultiplier())) {
            long newExpiresAt = current.getExpiresAtMillis() + (tier.getDurationSeconds() * 1000L);
            putBoost(player.getUniqueId(), new ActiveBoost(current.getMultiplier(), newExpiresAt, tier.getName()));
            return BoostApplyResult.stacked();
        }

        return BoostApplyResult.blocked(current.getMultiplier());
    }

    /** Compares two multipliers by value (small epsilon for floating-point safety), not by tier
     *  identity - so stacking is judged purely on "is this the same strength boost". */
    private static boolean sameMultiplier(double a, double b) {
        return Math.abs(a - b) < 0.0001;
    }

    public void clearBoost(Player player) {
        UUID uuid = player.getUniqueId();
        activeBoosts.remove(uuid);
        cancelTask(uuid);
        saveToDisk();
    }

    /** Shared by applyBoost()/forceApplyBoost()/applyTierRespectingStack() and loadFromDisk(). */
    private void putBoost(UUID uuid, ActiveBoost boost) {
        cancelTask(uuid);
        activeBoosts.put(uuid, boost);
        scheduleExpiry(uuid, boost);
        saveToDisk();
    }

    private void scheduleExpiry(UUID uuid, ActiveBoost boost) {
        scheduleExpiryTask(uuid, boost);
        scheduleWarningTask(uuid, boost);
    }

    private void scheduleExpiryTask(UUID uuid, ActiveBoost boost) {
        long remainingTicks = Math.max(0, (boost.getExpiresAtMillis() - System.currentTimeMillis()) / 50L);

        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            ActiveBoost current = activeBoosts.get(uuid);
            if (current != null && current.isExpired()) {
                activeBoosts.remove(uuid);
                saveToDisk();
                Player p = plugin.getServer().getPlayer(uuid);
                if (p != null && p.isOnline()) {
                    plugin.sendMessage(p, "boost-expired");
                }
            }
            expiryTasks.remove(uuid);
        }, remainingTicks);

        expiryTasks.put(uuid, task);
    }

    /**
     * Schedules the "time's almost up" warning (chat message and/or title) that fires
     * warning.seconds-before-expiry before a boost runs out. Skipped entirely if the boost
     * doesn't have that much time left at the moment it's (re)scheduled - e.g. a short custom
     * duration from "/xpboost set", or resuming after a pause with little time left - so the
     * warning never fires "late" or right on top of the expiry itself.
     */
    private void scheduleWarningTask(UUID uuid, ActiveBoost boost) {
        if (!warningEnabled) {
            return;
        }

        long msUntilWarning = (boost.getExpiresAtMillis() - System.currentTimeMillis())
                - (warningSecondsBeforeExpiry * 1000L);
        if (msUntilWarning <= 0) {
            return;
        }

        long warningTicks = msUntilWarning / 50L;
        long expiresAtSnapshot = boost.getExpiresAtMillis();

        BukkitTask task = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            warningTasks.remove(uuid);

            // Only warn if this exact boost instance is still the one active - identified by its
            // expiry timestamp. If it was cleared, replaced, or paused since this was scheduled,
            // this fire is stale and should do nothing. (Reclamping only changes the multiplier,
            // not the expiry, so a reclamp doesn't invalidate an already-scheduled warning.)
            ActiveBoost current = activeBoosts.get(uuid);
            if (current == null || current.isExpired() || current.getExpiresAtMillis() != expiresAtSnapshot) {
                return;
            }

            Player p = plugin.getServer().getPlayer(uuid);
            if (p == null || !p.isOnline()) {
                return;
            }

            Map<String, String> placeholders = Map.of(
                    "multiplier", String.valueOf(current.getMultiplier()),
                    "time", formatDuration(current.getRemainingSeconds())
            );

            if (warningChatEnabled) {
                plugin.sendMessage(p, "boost-warning-chat", placeholders);
            }
            if (warningTitleEnabled) {
                plugin.sendWarningTitle(p, placeholders, warningTitleFadeInTicks, warningTitleStayTicks, warningTitleFadeOutTicks);
            }
        }, warningTicks);

        warningTasks.put(uuid, task);
    }

    private void cancelTask(UUID uuid) {
        BukkitTask expiry = expiryTasks.remove(uuid);
        if (expiry != null) {
            expiry.cancel();
        }
        BukkitTask warning = warningTasks.remove(uuid);
        if (warning != null) {
            warning.cancel();
        }
    }

    public void cancelAllTasks() {
        for (BukkitTask task : expiryTasks.values()) {
            task.cancel();
        }
        expiryTasks.clear();
        for (BukkitTask task : warningTasks.values()) {
            task.cancel();
        }
        warningTasks.clear();
    }

    /** Returns the player's current XP multiplier, or 1.0 if no boost is active. */
    public double getMultiplier(Player player) {
        ActiveBoost boost = getActiveBoost(player);
        return boost == null ? 1.0 : boost.getMultiplier();
    }

    /** Returns the active boost for a player, cleaning it up first if it has expired. */
    public ActiveBoost getActiveBoost(Player player) {
        UUID uuid = player.getUniqueId();
        ActiveBoost boost = activeBoosts.get(uuid);
        if (boost == null) return null;
        if (boost.isExpired()) {
            activeBoosts.remove(uuid);
            cancelTask(uuid);
            saveToDisk();
            return null;
        }
        return boost;
    }

    // ---------------------------------------------------------------------
    //  Offline time pause
    // ---------------------------------------------------------------------

    /** Call when a player logs off. Freezes their active boost's remaining time, if any. */
    public void pauseBoost(Player player) {
        UUID uuid = player.getUniqueId();
        ActiveBoost boost = activeBoosts.remove(uuid);
        cancelTask(uuid);

        if (boost == null) {
            return;
        }
        if (boost.isExpired()) {
            saveToDisk();
            return;
        }

        long remainingMillis = boost.getExpiresAtMillis() - System.currentTimeMillis();
        pausedBoosts.put(uuid, new PausedBoost(boost.getMultiplier(), remainingMillis, boost.getTierName()));
        saveToDisk();
    }

    /** Call when a player logs in. Resumes a paused boost, if any, from where it left off. */
    public void resumeBoost(Player player) {
        UUID uuid = player.getUniqueId();
        PausedBoost paused = pausedBoosts.remove(uuid);
        if (paused == null) {
            return;
        }

        long expiresAt = System.currentTimeMillis() + paused.remainingMillis;
        putBoost(uuid, new ActiveBoost(paused.multiplier, expiresAt, paused.tierName));
    }

    /**
     * Safety-net cleanup, meant to run periodically (see CachePurgeTask) rather than be relied
     * on as the primary cleanup mechanism - normal expiry is already handled per-boost by
     * scheduleExpiryTask(), and saveToDisk() already skips writing expired active boosts. This
     * exists to catch two things per-boost scheduling doesn't:
     *   1. Active boosts that somehow never got cleaned up (e.g. a missed/cancelled task after
     *      a crash-recovery reload) - removed here as a fallback whenever isExpired() is true.
     *   2. Paused boosts belonging to players who haven't been seen on the server in longer than
     *      "cache-purge.max-paused-age-days" - a paused boost has no expiry of its own by design
     *      (offline time shouldn't burn through it), so without this it sits in boosts.yml
     *      forever for a player who never comes back. Set max-paused-age-days to 0 to disable
     *      this half of the sweep and only ever purge truly expired active entries.
     *
     * Returns true if anything was actually removed, so callers know a disk write/log happened.
     */
    public boolean purgeStaleEntries() {
        boolean changed = false;
        int expiredRemoved = 0;
        int staleRemoved = 0;

        for (UUID uuid : new ArrayList<>(activeBoosts.keySet())) {
            ActiveBoost boost = activeBoosts.get(uuid);
            if (boost != null && boost.isExpired()) {
                activeBoosts.remove(uuid);
                cancelTask(uuid);
                expiredRemoved++;
                changed = true;
            }
        }

        if (pausedBoostMaxAgeDays > 0) {
            long maxAgeMillis = pausedBoostMaxAgeDays * 24L * 60L * 60L * 1000L;
            long now = System.currentTimeMillis();

            for (UUID uuid : new ArrayList<>(pausedBoosts.keySet())) {
                long lastPlayed = plugin.getServer().getOfflinePlayer(uuid).getLastPlayed();
                if (lastPlayed > 0 && (now - lastPlayed) > maxAgeMillis) {
                    pausedBoosts.remove(uuid);
                    staleRemoved++;
                    changed = true;
                }
            }
        }

        if (changed) {
            saveToDisk();
            plugin.getLogger().info("Cache purge: removed " + expiredRemoved + " stale active boost(s) and "
                    + staleRemoved + " paused boost(s) for long-inactive players from boosts.yml.");
        }

        return changed;
    }

    /** Simple holder for a boost's state while its owner is offline: multiplier + time left + tier name. */
    private static class PausedBoost {
        final double multiplier;
        final long remainingMillis;
        final String tierName;

        PausedBoost(double multiplier, long remainingMillis, String tierName) {
            this.multiplier = multiplier;
            this.remainingMillis = remainingMillis;
            this.tierName = tierName;
        }
    }

    // ---------------------------------------------------------------------
    //  Command cooldown (anti-spam)
    // ---------------------------------------------------------------------

    public long getCooldownSeconds() {
        return cooldownSeconds;
    }

    public boolean isOnCooldown(Player player) {
        return getRemainingCooldownSeconds(player) > 0;
    }

    public long getRemainingCooldownSeconds(Player player) {
        if (cooldownSeconds <= 0) return 0;
        Long last = lastCommandUse.get(player.getUniqueId());
        if (last == null) return 0;
        long elapsedMillis = System.currentTimeMillis() - last;
        long remainingMillis = (cooldownSeconds * 1000L) - elapsedMillis;
        return remainingMillis <= 0 ? 0 : (remainingMillis + 999) / 1000;
    }

    public void recordCommandUse(Player player) {
        if (cooldownSeconds <= 0) return;
        lastCommandUse.put(player.getUniqueId(), System.currentTimeMillis());
    }

    // ---------------------------------------------------------------------
    //  Persistence
    // ---------------------------------------------------------------------

    public void loadFromDisk() {
        if (!storageFile.exists()) {
            return;
        }

        YamlConfiguration data = YamlConfiguration.loadConfiguration(storageFile);
        ConfigurationSection section = data.getConfigurationSection("active-boosts");

        int loaded = 0;
        int expired = 0;
        boolean anyClamped = false;

        if (section != null) {
            for (String uuidString : section.getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(uuidString);
                    double multiplier = section.getDouble(uuidString + ".multiplier", 1.0);
                    long expiresAt = section.getLong(uuidString + ".expires-at", 0L);

                    if (expiresAt <= System.currentTimeMillis()) {
                        expired++;
                        continue;
                    }

                    if (multiplier > maxMultiplier) {
                        plugin.getLogger().warning("Loaded boost from boosts.yml for " + uuidString + " ("
                                + multiplier + "x) exceeds max-multiplier (" + maxMultiplier
                                + "x) and has been capped.");
                        multiplier = maxMultiplier;
                        anyClamped = true;
                    }

                    String tierName = section.getString(uuidString + ".tier", null);
                    ActiveBoost boost = new ActiveBoost(multiplier, expiresAt, tierName);
                    activeBoosts.put(uuid, boost);
                    scheduleExpiry(uuid, boost);
                    loaded++;
                } catch (IllegalArgumentException ex) {
                    plugin.getLogger().warning("Skipping malformed entry in boosts.yml: " + uuidString);
                }
            }
        }

        if (loaded > 0 || expired > 0) {
            plugin.getLogger().info("Loaded " + loaded + " active XP boost(s) from disk ("
                    + expired + " had already expired while offline).");
        }

        ConfigurationSection pausedSection = data.getConfigurationSection("paused-boosts");
        if (pausedSection != null) {
            int pausedLoaded = 0;
            for (String uuidString : pausedSection.getKeys(false)) {
                try {
                    UUID uuid = UUID.fromString(uuidString);
                    double multiplier = pausedSection.getDouble(uuidString + ".multiplier", 1.0);
                    long remainingMillis = pausedSection.getLong(uuidString + ".remaining-millis", 0L);
                    if (remainingMillis <= 0) continue;

                    if (multiplier > maxMultiplier) {
                        plugin.getLogger().warning("Loaded paused boost from boosts.yml for " + uuidString + " ("
                                + multiplier + "x) exceeds max-multiplier (" + maxMultiplier
                                + "x) and has been capped.");
                        multiplier = maxMultiplier;
                        anyClamped = true;
                    }

                    String tierName = pausedSection.getString(uuidString + ".tier", null);
                    pausedBoosts.put(uuid, new PausedBoost(multiplier, remainingMillis, tierName));
                    pausedLoaded++;
                } catch (IllegalArgumentException ex) {
                    plugin.getLogger().warning("Skipping malformed paused entry in boosts.yml: " + uuidString);
                }
            }
            if (pausedLoaded > 0) {
                plugin.getLogger().info("Loaded " + pausedLoaded + " paused XP boost(s) from disk.");
            }
        }

        if (expired > 0 || anyClamped) {
            saveToDisk();
        }
    }

    public void saveToDisk() {
        YamlConfiguration data = new YamlConfiguration();
        ConfigurationSection section = data.createSection("active-boosts");

        for (Map.Entry<UUID, ActiveBoost> entry : activeBoosts.entrySet()) {
            ActiveBoost boost = entry.getValue();
            if (boost.isExpired()) continue;

            String path = entry.getKey().toString();
            section.set(path + ".multiplier", boost.getMultiplier());
            section.set(path + ".expires-at", boost.getExpiresAtMillis());
            if (boost.getTierName() != null) {
                section.set(path + ".tier", boost.getTierName());
            }
        }

        ConfigurationSection pausedSection = data.createSection("paused-boosts");
        for (Map.Entry<UUID, PausedBoost> entry : pausedBoosts.entrySet()) {
            PausedBoost paused = entry.getValue();
            String path = entry.getKey().toString();
            pausedSection.set(path + ".multiplier", paused.multiplier);
            pausedSection.set(path + ".remaining-millis", paused.remainingMillis);
            if (paused.tierName != null) {
                pausedSection.set(path + ".tier", paused.tierName);
            }
        }

        try {
            if (!plugin.getDataFolder().exists()) {
                plugin.getDataFolder().mkdirs();
            }
            data.save(storageFile);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save boosts.yml", ex);
        }
    }

    public static String formatDuration(long totalSeconds) {
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;

        StringBuilder sb = new StringBuilder();
        if (hours > 0) sb.append(hours).append("h ");
        if (minutes > 0) sb.append(minutes).append("m ");
        if (seconds > 0 || sb.length() == 0) sb.append(seconds).append("s");
        return sb.toString().trim();
    }
}