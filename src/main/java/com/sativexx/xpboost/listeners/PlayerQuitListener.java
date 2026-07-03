package com.sativexx.xpboost.listeners;

import com.sativexx.xpboost.XPBoostPlugin;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Freezes a player's active boost timer the moment they log off, so time spent
 * offline (where they can't kill mobs anyway) doesn't eat into the boost. See
 * BoostManager.pauseBoost()/resumeBoost() - PlayerJoinListener resumes it on the
 * way back in.
 */
public class PlayerQuitListener implements Listener {

    private final XPBoostPlugin plugin;

    public PlayerQuitListener(XPBoostPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        plugin.getBoostManager().pauseBoost(event.getPlayer());
    }
}