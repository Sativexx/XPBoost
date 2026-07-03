package com.sativexx.xpboost.tasks;

import com.sativexx.xpboost.XPBoostPlugin;

/**
 * Periodically sweeps boosts.yml for stale entries - see BoostManager.purgeStaleEntries()
 * for exactly what counts as "stale". Runs on the main thread since it touches Bukkit's
 * OfflinePlayer API and the plugin's own in-memory maps, but it's cheap (a couple of map
 * iterations plus one YAML write) and only runs once every cache-purge.interval-hours.
 */
public class CachePurgeTask implements Runnable {

    private final XPBoostPlugin plugin;

    public CachePurgeTask(XPBoostPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void run() {
        plugin.getBoostManager().purgeStaleEntries();
    }
}