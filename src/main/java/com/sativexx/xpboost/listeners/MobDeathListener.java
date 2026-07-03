package com.sativexx.xpboost.listeners;

import com.sativexx.xpboost.XPBoostPlugin;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;

public class MobDeathListener implements Listener {

    private final XPBoostPlugin plugin;

    public MobDeathListener(XPBoostPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Priority HIGH + ignoreCancelled so this only touches the *vanilla* XP-orb
     * value (event.getDroppedExp()) and does so after other plugins (loot
     * plugins, custom mob plugins, etc.) have had their say - we multiply
     * whatever final base value is present rather than overwriting it, and
     * never act on a cancelled death.
     *
     * This does NOT touch mcMMO's internal skill XP or any economy plugin's
     * balance (e.g. via Vault) - those are separate systems mcMMO/economy
     * plugins track themselves and don't read from getDroppedExp(), so this
     * plugin only affects the plain XP orbs vanilla Minecraft spawns.
     *
     * Orb stacking: vanilla splits a large XP value into several orb
     * entities (there's a per-orb value cap), which gets worse the bigger
     * the multiplier is. If "stack-orbs.enabled" is true in config.yml, we
     * cancel that default spawn (setDroppedExp(0)) and manually spawn a
     * single orb carrying the whole (boosted) value instead - one entity
     * per kill no matter how large the number is.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        int baseExp = event.getDroppedExp();
        if (baseExp <= 0) return;

        Player killer = event.getEntity().getKiller();
        double multiplier = (killer != null) ? plugin.getBoostManager().getMultiplier(killer) : 1.0;
        int finalExp = multiplier > 1.0 ? (int) Math.round(baseExp * multiplier) : baseExp;

        if (plugin.isStackOrbsEnabled()) {
            event.setDroppedExp(0);
            event.getEntity().getWorld().spawn(event.getEntity().getLocation(), ExperienceOrb.class,
                    orb -> orb.setExperience(finalExp));
        } else if (finalExp != baseExp) {
            event.setDroppedExp(finalExp);
        }
    }
}