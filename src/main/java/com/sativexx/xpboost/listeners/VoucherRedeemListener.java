package com.sativexx.xpboost.listeners;

import com.sativexx.xpboost.XPBoostPlugin;
import com.sativexx.xpboost.models.ActiveBoost;
import com.sativexx.xpboost.managers.BoostManager;
import com.sativexx.xpboost.models.BoostTier;
import com.sativexx.xpboost.managers.VoucherManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

/**
 * Handles right-clicking a voucher item. Only intercepts items that are
 * actually vouchers (VoucherManager#inspect returns non-null) - anything
 * else (including a normal vanilla EXP bottle if voucher.material was left
 * at the default) passes through untouched.
 *
 * A voucher blocked by the stacking policy is NOT consumed or marked
 * redeemed, so the player can try it again once their current boost ends.
 */
public class VoucherRedeemListener implements Listener {

    private final XPBoostPlugin plugin;

    public VoucherRedeemListener(XPBoostPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return; // avoid double-firing for main+off hand

        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();

        VoucherManager voucherManager = plugin.getVoucherManager();
        VoucherManager.VoucherInfo info = voucherManager.inspect(item);
        if (info == null) return; // not a voucher - let vanilla behaviour (e.g. throwing) happen

        event.setCancelled(true); // never let a voucher item be thrown/used normally

        if (!info.isValid()) {
            plugin.sendMessage(player, "voucher-invalid");
            consumeOne(player, item);
            return;
        }

        if (voucherManager.isRedeemed(info.getVoucherId())) {
            plugin.sendMessage(player, "voucher-already-redeemed");
            consumeOne(player, item); // a stale duplicate - nothing more it can ever do
            return;
        }

        BoostTier syntheticTier = new BoostTier(info.getTierName(), info.getMultiplier(), info.getDurationSeconds());
        BoostManager.BoostApplyResult result = plugin.getBoostManager().applyTierRespectingStack(player, syntheticTier);

        if (result.getType() == BoostManager.BoostApplyResult.Type.BLOCKED) {
            plugin.sendMessage(player, "boost-blocked-stacking",
                    Map.of("multiplier", String.valueOf(result.getBlockingMultiplier())));
            return; // voucher stays intact and unredeemed
        }

        voucherManager.markRedeemed(info.getVoucherId());
        consumeOne(player, item);

        String multiplier = String.valueOf(syntheticTier.getMultiplier());
        String duration = BoostManager.formatDuration(syntheticTier.getDurationSeconds());

        if (result.getType() == BoostManager.BoostApplyResult.Type.STACKED) {
            ActiveBoost updated = plugin.getBoostManager().getActiveBoost(player);
            String remainingText = updated == null ? duration : BoostManager.formatDuration(updated.getRemainingSeconds());
            plugin.sendMessage(player, "boost-stacked",
                    Map.of("multiplier", multiplier, "duration", duration, "time", remainingText));
        } else {
            plugin.sendMessage(player, "boost-activated", Map.of("multiplier", multiplier, "duration", duration));
        }
    }

    private void consumeOne(Player player, ItemStack item) {
        if (item.getAmount() <= 1) {
            player.getInventory().setItemInMainHand(null);
        } else {
            item.setAmount(item.getAmount() - 1);
        }
    }
}