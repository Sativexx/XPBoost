package com.sativexx.xpboost.commands;

import com.sativexx.xpboost.XPBoostPlugin;
import com.sativexx.xpboost.models.ActiveBoost;
import com.sativexx.xpboost.managers.BoostManager;
import com.sativexx.xpboost.models.BoostTier;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class XPBoostCommand implements CommandExecutor, TabCompleter {

    private final XPBoostPlugin plugin;

    public XPBoostCommand(XPBoostPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        String sub = args[0].toLowerCase();

        switch (sub) {
            case "reload":
                return handleReload(sender);
            case "list":
            case "tiers":
                return handleList(sender);
            case "clear":
                return handleClear(sender, args);
            case "info":
            case "status":
                return handleInfo(sender, args);
            case "set":
                return handleSet(sender, args);
            case "voucher":
                return handleVoucher(sender, args);
            default:
                return handleSetBoost(sender, args);
        }
    }

    private void sendHelp(CommandSender sender) {
        plugin.sendMessage(sender, "help-header");
        plugin.sendMessage(sender, "help-tier");
        plugin.sendMessage(sender, "help-info");
        plugin.sendMessage(sender, "help-clear");
        plugin.sendMessage(sender, "help-list");
        plugin.sendMessage(sender, "help-reload");
        if (sender.hasPermission("xpboost.set")) {
            plugin.sendMessage(sender, "help-set");
        }
        if (sender.hasPermission("xpboost.voucher")) {
            plugin.sendMessage(sender, "help-voucher");
        }
    }

    private boolean handleReload(CommandSender sender) {
        if (!sender.hasPermission("xpboost.reload")) {
            plugin.sendMessage(sender, "no-permission");
            return true;
        }
        plugin.reloadPluginConfig();
        plugin.sendMessage(sender, "reload-success");
        return true;
    }

    private boolean handleList(CommandSender sender) {
        plugin.sendMessage(sender, "list-header");
        plugin.getBoostManager().getTiers().values().forEach(tier ->
                plugin.sendMessage(sender, "list-entry", Map.of(
                        "tier", tier.getName(),
                        "multiplier", String.valueOf(tier.getMultiplier()),
                        "duration", BoostManager.formatDuration(tier.getDurationSeconds())
                ))
        );
        return true;
    }

    private boolean handleClear(CommandSender sender, String[] args) {
        boolean targetingOther = args.length > 1;
        if (targetingOther && !sender.hasPermission("xpboost.others")) {
            plugin.sendMessage(sender, "no-permission");
            return true;
        }

        Player target = resolveTarget(sender, args, 1);
        if (target == null) return true;

        plugin.getBoostManager().clearBoost(target);
        plugin.sendMessage(target, "boost-cleared");
        if (!target.equals(sender)) {
            plugin.sendMessage(sender, "boost-cleared-other", Map.of("player", target.getName()));
        }
        return true;
    }

    private boolean handleInfo(CommandSender sender, String[] args) {
        boolean targetingOther = args.length > 1;
        if (targetingOther && !sender.hasPermission("xpboost.others")) {
            plugin.sendMessage(sender, "no-permission");
            return true;
        }

        Player target = resolveTarget(sender, args, 1);
        if (target == null) return true;

        ActiveBoost boost = plugin.getBoostManager().getActiveBoost(target);
        if (boost == null) {
            plugin.sendMessage(sender, "no-active-boost");
        } else {
            plugin.sendMessage(sender, "boost-info", Map.of(
                    "multiplier", String.valueOf(boost.getMultiplier()),
                    "time", BoostManager.formatDuration(boost.getRemainingSeconds())
            ));
        }
        return true;
    }

    private boolean handleVoucher(CommandSender sender, String[] args) {
        if (!sender.hasPermission("xpboost.voucher")) {
            plugin.sendMessage(sender, "no-permission");
            return true;
        }

        if (args.length < 2) {
            plugin.sendMessage(sender, "usage-voucher");
            return true;
        }

        BoostTier tier = plugin.getBoostManager().getTier(args[1].toLowerCase());
        if (tier == null) {
            String tierList = String.join(", ", plugin.getBoostManager().getTiers().keySet());
            plugin.sendMessage(sender, "invalid-tier", Map.of("tiers", tierList));
            return true;
        }

        boolean targetingOther = args.length >= 3;
        if (targetingOther && !sender.hasPermission("xpboost.others")) {
            plugin.sendMessage(sender, "no-permission");
            return true;
        }

        Player target = resolveTarget(sender, args, 2);
        if (target == null) return true;

        ItemStack voucher = plugin.getVoucherManager().createVoucher(tier);
        Map<Integer, ItemStack> leftover = target.getInventory().addItem(voucher);
        leftover.values().forEach(item -> target.getWorld().dropItemNaturally(target.getLocation(), item));

        String multiplier = String.valueOf(tier.getMultiplier());
        String duration = BoostManager.formatDuration(tier.getDurationSeconds());

        if (targetingOther) {
            plugin.sendMessage(sender, "voucher-given-other", Map.of(
                    "player", target.getName(), "multiplier", multiplier, "duration", duration));
            plugin.sendMessage(target, "voucher-received", Map.of(
                    "sender", sender.getName(), "multiplier", multiplier, "duration", duration));
        } else {
            plugin.sendMessage(sender, "voucher-given", Map.of("multiplier", multiplier, "duration", duration));
        }

        return true;
    }

    private boolean handleSetBoost(CommandSender sender, String[] args) {
        String tierName = args[0].toLowerCase();
        BoostTier tier = plugin.getBoostManager().getTier(tierName);

        if (tier == null) {
            String tierList = String.join(", ", plugin.getBoostManager().getTiers().keySet());
            plugin.sendMessage(sender, "invalid-tier", Map.of("tiers", tierList));
            return true;
        }

        boolean targetingOther = args.length >= 2;

        if (targetingOther && !sender.hasPermission("xpboost.others")) {
            plugin.sendMessage(sender, "no-permission");
            return true;
        }
        if (!targetingOther && !sender.hasPermission("xpboost.use")) {
            plugin.sendMessage(sender, "no-permission");
            return true;
        }

        if (sender instanceof Player && !sender.hasPermission("xpboost.cooldown.bypass")) {
            Player senderPlayer = (Player) sender;
            long remaining = plugin.getBoostManager().getRemainingCooldownSeconds(senderPlayer);
            if (remaining > 0) {
                plugin.sendMessage(sender, "cooldown-active",
                        Map.of("time", BoostManager.formatDuration(remaining)));
                return true;
            }
        }

        Player target = resolveTarget(sender, args, 1);
        if (target == null) return true;

        BoostManager.BoostApplyResult result = plugin.getBoostManager().applyTierRespectingStack(target, tier);

        if (result.getType() == BoostManager.BoostApplyResult.Type.BLOCKED) {
            String existingMultiplier = String.valueOf(result.getBlockingMultiplier());
            if (targetingOther) {
                plugin.sendMessage(sender, "boost-blocked-stacking-other", Map.of(
                        "player", target.getName(), "multiplier", existingMultiplier));
            } else {
                plugin.sendMessage(sender, "boost-blocked-stacking", Map.of("multiplier", existingMultiplier));
            }
            return true;
        }

        if (sender instanceof Player) {
            plugin.getBoostManager().recordCommandUse((Player) sender);
        }

        String duration = BoostManager.formatDuration(tier.getDurationSeconds());
        String multiplier = String.valueOf(tier.getMultiplier());

        if (result.getType() == BoostManager.BoostApplyResult.Type.STACKED) {
            ActiveBoost updated = plugin.getBoostManager().getActiveBoost(target);
            String remainingText = updated == null ? duration : BoostManager.formatDuration(updated.getRemainingSeconds());

            if (targetingOther) {
                plugin.sendMessage(sender, "boost-stacked-other", Map.of(
                        "player", target.getName(), "multiplier", multiplier, "duration", duration, "time", remainingText));
                plugin.sendMessage(target, "boost-stacked", Map.of(
                        "multiplier", multiplier, "duration", duration, "time", remainingText));
            } else {
                plugin.sendMessage(target, "boost-stacked", Map.of(
                        "multiplier", multiplier, "duration", duration, "time", remainingText));
            }
            return true;
        }

        if (targetingOther) {
            plugin.sendMessage(sender, "boost-activated-other", Map.of(
                    "player", target.getName(), "multiplier", multiplier, "duration", duration));
            plugin.sendMessage(target, "boost-received", Map.of(
                    "sender", sender.getName(), "multiplier", multiplier, "duration", duration));
        } else {
            plugin.sendMessage(target, "boost-activated", Map.of(
                    "multiplier", multiplier, "duration", duration));
        }

        return true;
    }

    private boolean handleSet(CommandSender sender, String[] args) {
        if (!sender.hasPermission("xpboost.set")) {
            plugin.sendMessage(sender, "no-permission");
            return true;
        }

        if (args.length < 4) {
            plugin.sendMessage(sender, "usage-set");
            return true;
        }

        Player target = Bukkit.getPlayer(args[1]);
        if (target == null) {
            plugin.sendMessage(sender, "player-not-found");
            return true;
        }

        BoostTier tier = plugin.getBoostManager().getTier(args[2]);
        if (tier == null) {
            String tierList = String.join(", ", plugin.getBoostManager().getTiers().keySet());
            plugin.sendMessage(sender, "invalid-tier", Map.of("tiers", tierList));
            return true;
        }

        long durationSeconds = parseDurationSeconds(args[3]);
        if (durationSeconds <= 0) {
            plugin.sendMessage(sender, "invalid-time");
            return true;
        }

        plugin.getBoostManager().forceApplyBoost(target, tier.getMultiplier(), durationSeconds, tier.getName());

        String durationText = BoostManager.formatDuration(durationSeconds);
        String multiplierText = String.valueOf(tier.getMultiplier());

        plugin.sendMessage(sender, "force-set-confirmation", Map.of(
                "player", target.getName(), "multiplier", multiplierText, "duration", durationText));
        plugin.sendMessage(target, "boost-received", Map.of(
                "sender", sender.getName(), "multiplier", multiplierText, "duration", durationText));

        return true;
    }

    private static long parseDurationSeconds(String input) {
        if (input.matches("\\d+")) {
            long seconds = Long.parseLong(input);
            return seconds > 0 ? seconds : -1;
        }

        Matcher matcher = Pattern.compile("(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?")
                .matcher(input.toLowerCase());

        if (!matcher.matches()) {
            return -1;
        }

        long hours = matcher.group(1) != null ? Long.parseLong(matcher.group(1)) : 0;
        long minutes = matcher.group(2) != null ? Long.parseLong(matcher.group(2)) : 0;
        long seconds = matcher.group(3) != null ? Long.parseLong(matcher.group(3)) : 0;
        long total = hours * 3600 + minutes * 60 + seconds;
        return total > 0 ? total : -1;
    }

    private Player resolveTarget(CommandSender sender, String[] args, int argIndex) {
        if (args.length > argIndex) {
            Player target = Bukkit.getPlayer(args[argIndex]);
            if (target == null) {
                plugin.sendMessage(sender, "player-not-found");
                return null;
            }
            return target;
        }
        if (sender instanceof Player) {
            return (Player) sender;
        }
        plugin.sendMessage(sender, "console-must-specify-player");
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>(plugin.getBoostManager().getTiers().keySet());
            options.addAll(List.of("info", "clear", "list"));
            if (sender.hasPermission("xpboost.reload")) {
                options.add("reload");
            }
            if (sender.hasPermission("xpboost.set")) {
                options.add("set");
            }
            if (sender.hasPermission("xpboost.voucher")) {
                options.add("voucher");
            }
            return options.stream()
                    .filter(o -> o.startsWith(args[0].toLowerCase()))
                    .collect(Collectors.toList());
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("voucher") && sender.hasPermission("xpboost.voucher")) {
            return plugin.getBoostManager().getTiers().keySet().stream()
                    .filter(t -> t.startsWith(args[1].toLowerCase()))
                    .collect(Collectors.toList());
        }

        if (args.length == 2) {
            String sub = args[0].toLowerCase();
            boolean isSetSub = sub.equals("set");
            boolean isTierOrTargetable = sub.equals("clear") || sub.equals("info")
                    || plugin.getBoostManager().getTier(sub) != null;

            boolean allowed = (isSetSub && sender.hasPermission("xpboost.set"))
                    || (isTierOrTargetable && sender.hasPermission("xpboost.others"));

            if (allowed) {
                return Bukkit.getOnlinePlayers().stream()
                        .map(Player::getName)
                        .filter(n -> n.toLowerCase().startsWith(args[1].toLowerCase()))
                        .collect(Collectors.toList());
            }
        }

        if (args.length == 3 && args[0].equalsIgnoreCase("set") && sender.hasPermission("xpboost.set")) {
            return plugin.getBoostManager().getTiers().keySet().stream()
                    .filter(t -> t.startsWith(args[2].toLowerCase()))
                    .collect(Collectors.toList());
        }

        if (args.length == 3 && args[0].equalsIgnoreCase("voucher") && sender.hasPermission("xpboost.others")) {
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(n -> n.toLowerCase().startsWith(args[2].toLowerCase()))
                    .collect(Collectors.toList());
        }

        if (args.length == 4 && args[0].equalsIgnoreCase("set") && sender.hasPermission("xpboost.set")) {
            return List.of("30s", "5m", "10m", "1h").stream()
                    .filter(t -> t.startsWith(args[3].toLowerCase()))
                    .collect(Collectors.toList());
        }

        return new ArrayList<>();
    }
}