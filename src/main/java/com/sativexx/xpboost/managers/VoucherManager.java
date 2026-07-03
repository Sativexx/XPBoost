package com.sativexx.xpboost.managers;

import com.sativexx.xpboost.XPBoostPlugin;
import com.sativexx.xpboost.models.BoostTier;
import com.sativexx.xpboost.utils.MessageUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * Creates and redeems XP boost voucher items.
 *
 * Anti-duplication: every voucher gets a random UUID stamped into its
 * PersistentDataContainer at creation time. That ID - not the item stack
 * itself - is what "has this been redeemed" is checked against, and the
 * redeemed-ID list is written to vouchers.yml immediately on every redeem
 * (not just on a clean shutdown), the same pattern BoostManager uses for
 * boosts.yml. If a voucher item is ever duplicated by some external exploit,
 * every copy shares the same ID, so only the first one anyone clicks will
 * ever actually grant a boost - every other copy reports "already redeemed"
 * and is deleted on click.
 */
public class VoucherManager {

    private final XPBoostPlugin plugin;
    private final NamespacedKey keyId;
    private final NamespacedKey keyMultiplier;
    private final NamespacedKey keyDuration;
    private final NamespacedKey keyTier;
    private final File file;

    private final Set<UUID> redeemedIds = ConcurrentHashMap.newKeySet();

    public VoucherManager(XPBoostPlugin plugin) {
        this.plugin = plugin;
        this.keyId = new NamespacedKey(plugin, "voucher_id");
        this.keyMultiplier = new NamespacedKey(plugin, "voucher_multiplier");
        this.keyDuration = new NamespacedKey(plugin, "voucher_duration");
        this.keyTier = new NamespacedKey(plugin, "voucher_tier");
        this.file = new File(plugin.getDataFolder(), "vouchers.yml");
    }

    // ------------------------------------------------------------------
    //  Creation
    // ------------------------------------------------------------------

    /** Builds one voucher item (amount 1) for the given tier, reading appearance fresh from config.yml. */
    public ItemStack createVoucher(BoostTier tier) {
        ItemStack item = new ItemStack(resolveMaterial(), 1);
        ItemMeta meta = item.getItemMeta();

        Map<String, String> placeholders = Map.of(
                "tier", tier.getName(),
                "multiplier", String.valueOf(tier.getMultiplier()),
                "duration", BoostManager.formatDuration(tier.getDurationSeconds())
        );

        String nameRaw = plugin.getConfig().getString("voucher.name",
                "<gradient:#7db9ff:#a06bff><bold>XP Boost Voucher</bold></gradient>");
        meta.displayName(noItalic(MessageUtil.parse(nameRaw, placeholders)));

        List<String> loreLines = plugin.getConfig().getStringList("voucher.lore");
        if (loreLines.isEmpty()) {
            loreLines = List.of(
                    "&7Temporarily boost your XP by &e%multiplier%x &7for &e%duration%&7.",
                    "&aRight click to redeem"
            );
        }
        List<Component> lore = new ArrayList<>();
        for (String line : loreLines) {
            lore.add(noItalic(MessageUtil.parse(line, placeholders)));
        }
        meta.lore(lore);

        if (plugin.getConfig().getBoolean("voucher.glow", true)) {
            // Fake-enchant purely for the shimmer effect; the enchant itself does nothing
            // and is hidden from the tooltip.
            meta.addEnchant(Enchantment.LUCK, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keyId, PersistentDataType.STRING, UUID.randomUUID().toString());
        pdc.set(keyMultiplier, PersistentDataType.DOUBLE, tier.getMultiplier());
        pdc.set(keyDuration, PersistentDataType.LONG, tier.getDurationSeconds());
        pdc.set(keyTier, PersistentDataType.STRING, tier.getName());

        item.setItemMeta(meta);
        return item;
    }

    private Component noItalic(Component component) {
        return component.decoration(TextDecoration.ITALIC, false);
    }

    private Material resolveMaterial() {
        String name = plugin.getConfig().getString("voucher.material", "EXPERIENCE_BOTTLE");
        Material material = Material.matchMaterial(name);
        if (material == null) {
            plugin.getLogger().warning("Config value 'voucher.material' ('" + name
                    + "') is not a valid material. Falling back to EXPERIENCE_BOTTLE.");
            return Material.EXPERIENCE_BOTTLE;
        }
        return material;
    }

    // ------------------------------------------------------------------
    //  Redemption
    // ------------------------------------------------------------------

    /** Snapshot of a voucher item's stamped data. */
    public static class VoucherInfo {
        private final boolean valid;
        private final UUID voucherId;
        private final double multiplier;
        private final long durationSeconds;
        private final String tierName;

        private VoucherInfo(boolean valid, UUID voucherId, double multiplier, long durationSeconds, String tierName) {
            this.valid = valid;
            this.voucherId = voucherId;
            this.multiplier = multiplier;
            this.durationSeconds = durationSeconds;
            this.tierName = tierName;
        }

        public boolean isValid() {
            return valid;
        }

        public UUID getVoucherId() {
            return voucherId;
        }

        public double getMultiplier() {
            return multiplier;
        }

        public long getDurationSeconds() {
            return durationSeconds;
        }

        public String getTierName() {
            return tierName;
        }
    }

    /** Returns null if the item isn't one of our vouchers at all (so callers can leave it untouched). */
    public VoucherInfo inspect(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;

        ItemMeta meta = item.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        if (!pdc.has(keyId, PersistentDataType.STRING)) return null;

        String idRaw = pdc.get(keyId, PersistentDataType.STRING);
        UUID voucherId;
        try {
            voucherId = UUID.fromString(idRaw);
        } catch (IllegalArgumentException ex) {
            return new VoucherInfo(false, null, 0, 0, null);
        }

        Double multiplier = pdc.get(keyMultiplier, PersistentDataType.DOUBLE);
        Long duration = pdc.get(keyDuration, PersistentDataType.LONG);
        String tierName = pdc.get(keyTier, PersistentDataType.STRING);

        if (multiplier == null || duration == null || duration <= 0) {
            return new VoucherInfo(false, voucherId, 0, 0, null);
        }

        return new VoucherInfo(true, voucherId, multiplier, duration,
                (tierName == null || tierName.isEmpty()) ? "voucher" : tierName);
    }

    public boolean isRedeemed(UUID voucherId) {
        return voucherId != null && redeemedIds.contains(voucherId);
    }

    /** Marks a voucher permanently spent and writes it to disk immediately - not just on shutdown. */
    public synchronized void markRedeemed(UUID voucherId) {
        redeemedIds.add(voucherId);
        saveToDisk();
    }

    // ------------------------------------------------------------------
    //  Persistence
    // ------------------------------------------------------------------

    public void loadFromDisk() {
        redeemedIds.clear();
        if (!file.exists()) return;

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String raw : yaml.getStringList("redeemed-vouchers")) {
            try {
                redeemedIds.add(UUID.fromString(raw));
            } catch (IllegalArgumentException ignored) {
                // Corrupt entry - skip rather than fail the whole load.
            }
        }
    }

    public synchronized void saveToDisk() {
        YamlConfiguration yaml = new YamlConfiguration();
        List<String> ids = redeemedIds.stream().map(UUID::toString).collect(Collectors.toList());
        yaml.set("redeemed-vouchers", ids);
        try {
            yaml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().log(Level.SEVERE, "Failed to save vouchers.yml - redeemed voucher "
                    + "state may not survive a crash until the next successful save.", ex);
        }
    }
}