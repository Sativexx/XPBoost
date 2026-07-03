package com.sativexx.xpboost.tasks;

import com.sativexx.xpboost.XPBoostPlugin;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * Periodically merges nearby XP orb entities into one, on top of the single-orb-per-kill
 * behaviour in MobDeathListener. This catches orbs that end up clustered for other reasons -
 * several mobs dying at once (TNT, a mob farm, another plugin's loot), orbs from before this
 * plugin was installed, etc. - each of which is its own entity the server has to tick and
 * sync, so combining them helps TPS the same way stack-orbs.enabled does for single kills.
 *
 * Only scans around online players (via Player#getNearbyEntities) rather than every loaded
 * chunk, since that's where players - and therefore orb clutter that actually matters for
 * their experience - will be.
 */
public class OrbMergeTask implements Runnable {

    private final XPBoostPlugin plugin;

    public OrbMergeTask(XPBoostPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void run() {
        double radius = plugin.getMergeRadius();
        if (radius <= 0) return;

        for (Player player : plugin.getServer().getOnlinePlayers()) {
            List<ExperienceOrb> orbs = new ArrayList<>();
            for (Entity entity : player.getNearbyEntities(radius, radius, radius)) {
                if (entity instanceof ExperienceOrb) {
                    orbs.add((ExperienceOrb) entity);
                }
            }

            if (orbs.size() < 2) continue;

            int total = 0;
            for (ExperienceOrb orb : orbs) {
                total += orb.getExperience();
            }

            // Keep the first orb as the "survivor" and fold every other one's value into it.
            ExperienceOrb keeper = orbs.get(0);
            keeper.setExperience(total);
            for (int i = 1; i < orbs.size(); i++) {
                orbs.get(i).remove();
            }
        }
    }
}