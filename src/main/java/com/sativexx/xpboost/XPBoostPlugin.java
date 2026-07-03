package com.sativexx.xpboost;

import com.sativexx.xpboost.commands.XPBoostCommand;
import com.sativexx.xpboost.config.ConfigMigrator;
import com.sativexx.xpboost.listeners.MobDeathListener;
import com.sativexx.xpboost.listeners.PlayerJoinListener;
import com.sativexx.xpboost.listeners.PlayerQuitListener;
import com.sativexx.xpboost.listeners.VoucherRedeemListener;
import com.sativexx.xpboost.placeholder.XPBoostExpansion;
import com.sativexx.xpboost.managers.BoostManager;
import com.sativexx.xpboost.tasks.CachePurgeTask;
import com.sativexx.xpboost.tasks.OrbMergeTask;
import com.sativexx.xpboost.update.UpdateChecker;
import com.sativexx.xpboost.utils.ConfigUtil;
import com.sativexx.xpboost.utils.MessageUtil;
import com.sativexx.xpboost.managers.VoucherManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.Map;
import java.util.logging.Level;

public class XPBoostPlugin extends JavaPlugin {

    private static XPBoostPlugin instance;
    private BoostManager boostManager;
    private VoucherManager voucherManager;
    private BukkitTask orbMergeTask;
    private BukkitTask cachePurgeTask;
    private UpdateChecker updateChecker;

    private boolean stackOrbsEnabled = true;
    private double mergeRadius = 4.0;
    private long mergeIntervalTicks = 100;

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();

        ConfigMigrator.migrateIfNeeded(this);
        reloadConfig();

        try {
            this.boostManager = new BoostManager(this);
            this.boostManager.loadTiersFromConfig();
            this.boostManager.loadFromDisk();
        } catch (Exception ex) {
            getLogger().log(Level.SEVERE, "Failed to fully load XPBoost's configuration/data - "
                    + "continuing with whatever loaded successfully.", ex);
            if (this.boostManager == null) {
                this.boostManager = new BoostManager(this);
            }
        }

        try {
            this.voucherManager = new VoucherManager(this);
            this.voucherManager.loadFromDisk();
        } catch (Exception ex) {
            getLogger().log(Level.SEVERE, "Failed to load vouchers.yml - continuing with no "
                    + "previously-redeemed vouchers recorded.", ex);
            if (this.voucherManager == null) {
                this.voucherManager = new VoucherManager(this);
            }
        }

        try {
            loadStackOrbsConfig();
        } catch (Exception ex) {
            getLogger().log(Level.SEVERE, "Failed to load XP orb stacking settings - using defaults.", ex);
        }

        getServer().getPluginManager().registerEvents(new MobDeathListener(this), this);
        getServer().getPluginManager().registerEvents(new PlayerJoinListener(this), this);
        getServer().getPluginManager().registerEvents(new PlayerQuitListener(this), this);
        getServer().getPluginManager().registerEvents(new VoucherRedeemListener(this), this);

        XPBoostCommand executor = new XPBoostCommand(this);
        getCommand("xpboost").setExecutor(executor);
        getCommand("xpboost").setTabCompleter(executor);

        startOrbMergeTask();
        startCachePurgeTask();

        if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new XPBoostExpansion(this).register();
            getLogger().info("PlaceholderAPI found - registered %xpboost_...% placeholders.");
        } else {
            getLogger().info("PlaceholderAPI not found - skipping placeholder registration.");
        }

        if (getConfig().getBoolean("update-checker.enabled", true)) {
            this.updateChecker = new UpdateChecker(this);
            updateChecker.checkAsync();
        }

        getLogger().info("XPBoost enabled with " + boostManager.getTiers().size() + " boost tier(s) loaded.");
    }

    @Override
    public void onDisable() {
        if (boostManager != null) {
            boostManager.saveToDisk();
            boostManager.cancelAllTasks();
        }
        if (voucherManager != null) {
            voucherManager.saveToDisk();
        }
        stopOrbMergeTask();
        stopCachePurgeTask();
        getLogger().info("XPBoost disabled.");
    }

    public static XPBoostPlugin getInstance() {
        return instance;
    }

    public BoostManager getBoostManager() {
        return boostManager;
    }

    public VoucherManager getVoucherManager() {
        return voucherManager;
    }

    public UpdateChecker getUpdateChecker() {
        return updateChecker;
    }

    public void reloadPluginConfig() {
        try {
            reloadConfig();
            boostManager.loadTiersFromConfig();
            loadStackOrbsConfig();
        } catch (Exception ex) {
            getLogger().log(Level.SEVERE, "Error while reloading XPBoost's configuration.", ex);
        }

        stopOrbMergeTask();
        startOrbMergeTask();
        stopCachePurgeTask();
        startCachePurgeTask();
    }

    private void loadStackOrbsConfig() {
        this.stackOrbsEnabled = ConfigUtil.getBoolean(getConfig(), "stack-orbs.enabled", true,
                getLogger(), "stack-orbs.enabled");
        this.mergeRadius = ConfigUtil.getDoubleOrDefault(getConfig(), "stack-orbs.merge-radius", 4.0,
                getLogger(), "stack-orbs.merge-radius");
        this.mergeIntervalTicks = ConfigUtil.getBoundedLong(getConfig(), "stack-orbs.merge-interval-ticks", 100, 1,
                getLogger(), "stack-orbs.merge-interval-ticks");
    }

    public boolean isStackOrbsEnabled() {
        return stackOrbsEnabled;
    }

    public double getMergeRadius() {
        return mergeRadius;
    }

    private void startOrbMergeTask() {
        if (!stackOrbsEnabled) {
            return;
        }
        orbMergeTask = getServer().getScheduler()
                .runTaskTimer(this, new OrbMergeTask(this), mergeIntervalTicks, mergeIntervalTicks);
    }

    private void stopOrbMergeTask() {
        if (orbMergeTask != null) {
            orbMergeTask.cancel();
            orbMergeTask = null;
        }
    }

    private void startCachePurgeTask() {
        if (boostManager == null || !boostManager.isCachePurgeEnabled()) {
            return;
        }
        long intervalTicks = boostManager.getCachePurgeIntervalHours() * 60L * 60L * 20L;
        cachePurgeTask = getServer().getScheduler()
                .runTaskTimer(this, new CachePurgeTask(this), intervalTicks, intervalTicks);
    }

    private void stopCachePurgeTask() {
        if (cachePurgeTask != null) {
            cachePurgeTask.cancel();
            cachePurgeTask = null;
        }
    }

    public Component buildMessage(String path, Map<String, String> placeholders) {
        String prefix = getConfig().getString("prefix", "");
        String raw = getConfig().getString("messages." + path, "");
        return MessageUtil.parse(prefix + raw, placeholders);
    }

    public Component buildMessage(String path) {
        return buildMessage(path, Map.of());
    }

    public Component buildRawMessage(String path, Map<String, String> placeholders) {
        String raw = getConfig().getString("messages." + path, "");
        return MessageUtil.parse(raw, placeholders);
    }

    public void sendMessage(CommandSender recipient, String path, Map<String, String> placeholders) {
        recipient.sendMessage(buildMessage(path, placeholders));
    }

    public void sendMessage(CommandSender recipient, String path) {
        sendMessage(recipient, path, Map.of());
    }

    public void sendWarningTitle(Player player, Map<String, String> placeholders,
                                 long fadeInTicks, long stayTicks, long fadeOutTicks) {
        Component title = buildRawMessage("boost-warning-title", placeholders);
        Component subtitle = buildRawMessage("boost-warning-subtitle", placeholders);

        Title.Times times = Title.Times.times(
                Duration.ofMillis(fadeInTicks * 50L),
                Duration.ofMillis(stayTicks * 50L),
                Duration.ofMillis(fadeOutTicks * 50L)
        );

        player.showTitle(Title.title(title, subtitle, times));
    }
}