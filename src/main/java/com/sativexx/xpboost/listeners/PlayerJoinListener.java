package com.sativexx.xpboost.listeners;

import com.sativexx.xpboost.models.ActiveBoost;
import com.sativexx.xpboost.managers.BoostManager;
import com.sativexx.xpboost.XPBoostPlugin;
import com.sativexx.xpboost.update.UpdateChecker;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.Map;

/**
 * Boosts persist across logout/login and server restarts (see BoostManager's
 * disk storage). This listener just lets a returning player know their boost
 * carried over. getActiveBoost() also lazily cleans up the entry if it
 * expired while they were offline.
 *
 * Also notifies ops of a pending update, if one was found - reads the result
 * UpdateChecker already cached on enable rather than hitting Modrinth again
 * here; joins don't trigger any network activity.
 */
public class PlayerJoinListener implements Listener {

    private final XPBoostPlugin plugin;

    public PlayerJoinListener(XPBoostPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        // If they logged off mid-boost, this converts their frozen remaining time
        // back into a fresh expiry starting now, before we check/report on it below.
        plugin.getBoostManager().resumeBoost(player);

        ActiveBoost boost = plugin.getBoostManager().getActiveBoost(player);
        if (boost != null) {
            plugin.sendMessage(player, "boost-info", Map.of(
                    "multiplier", String.valueOf(boost.getMultiplier()),
                    "time", BoostManager.formatDuration(boost.getRemainingSeconds())
            ));
        }

        notifyIfUpdateAvailable(player);
    }

    private void notifyIfUpdateAvailable(Player player) {
        if (!plugin.getConfig().getBoolean("update-checker.notify-ops-on-join", true)) return;
        if (!player.hasPermission("xpboost.update.notify")) return;

        UpdateChecker updateChecker = plugin.getUpdateChecker();
        if (updateChecker == null || !updateChecker.isUpdateAvailable()) return;

        plugin.sendMessage(player, "update-available", Map.of(
                "current", plugin.getDescription().getVersion(),
                "latest", updateChecker.getLatestVersion(),
                "url", updateChecker.getDownloadUrl()
        ));
    }
}