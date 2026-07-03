package com.sativexx.xpboost.placeholder;

import com.sativexx.xpboost.XPBoostPlugin;
import com.sativexx.xpboost.models.ActiveBoost;
import com.sativexx.xpboost.managers.BoostManager;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * Exposes active-boost state to PlaceholderAPI, for use in scoreboards, tablists,
 * action bars, or anywhere else a server displays PlaceholderAPI placeholders.
 *
 * All placeholders only resolve meaningfully for ONLINE players - boosts are tracked
 * against a live Player object internally, and there's no boost state worth showing
 * for a fully offline player. Offline lookups just fall back to the same "no boost"
 * defaults as an online player with nothing active.
 *
 * Available placeholders:
 *   %xpboost_active%            - "true" / "false"
 *   %xpboost_multiplier%        - e.g. "2.0", or "1.0" if no boost is active
 *   %xpboost_remaining%         - formatted time left, e.g. "4m 12s", or "" if none active
 *   %xpboost_remaining_seconds% - raw seconds left, or "0" if none active
 *   %xpboost_tier%               - tier name if known, or "" (not always set - see note below)
 */
public class XPBoostExpansion extends PlaceholderExpansion {

    private final XPBoostPlugin plugin;

    public XPBoostExpansion(XPBoostPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "xpboost";
    }

    @Override
    public @NotNull String getAuthor() {
        return "sativexx";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getDescription().getVersion();
    }

    /** Keeps this expansion registered across "/papi reload" without needing our plugin to reload too. */
    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer offlinePlayer, @NotNull String params) {
        Player player = (offlinePlayer != null && offlinePlayer.isOnline()) ? offlinePlayer.getPlayer() : null;
        BoostManager boostManager = plugin.getBoostManager();
        ActiveBoost boost = player != null ? boostManager.getActiveBoost(player) : null;

        switch (params.toLowerCase()) {
            case "active":
                return boost != null ? "true" : "false";

            case "multiplier":
                return boost != null ? String.valueOf(boost.getMultiplier()) : "1.0";

            case "remaining":
                return boost != null ? BoostManager.formatDuration(boost.getRemainingSeconds()) : "";

            case "remaining_seconds":
                return boost != null ? String.valueOf(boost.getRemainingSeconds()) : "0";

            case "tier":
                return (boost != null && boost.getTierName() != null) ? boost.getTierName() : "";

            default:
                return null; // unknown placeholder - let PlaceholderAPI report it as such
        }
    }
}