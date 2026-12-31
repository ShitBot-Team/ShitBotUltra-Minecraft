package shitbotteam.ultra.minecraft.bukkit;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import shitbotteam.ultra.minecraft.api.InventorySnapshot;
import shitbotteam.ultra.minecraft.api.JsonData;
import shitbotteam.ultra.minecraft.common.TextFormat;

/**
 * Captures cross-version (1.7.10-26.4) player inventories in two phases:
 * fast entity-thread raw extraction ({@link #captureRaw}) followed by off-thread JSON
 * serialization ({@link #serialize}) so Folia/Bukkit tick threads never spend CPU on Gson.
 */
final class BukkitInventoryReader {
    private BukkitInventoryReader() { }

    static final class RawItem {
        final int slot;
        final Material material;
        final int count;
        final int damage;
        final boolean unbreakable;
        final String displayName;
        final boolean enchanted;

        RawItem(int slot, Material material, int count, int damage,
                boolean unbreakable, String displayName, boolean enchanted) {
            this.slot = slot;
            this.material = material;
            this.count = count;
            this.damage = damage;
            this.unbreakable = unbreakable;
            this.displayName = displayName;
            this.enchanted = enchanted;
        }
    }

    static final class RawInventoryData {
        final List<RawItem> items;
        final List<RawItem> armor;
        final RawItem offhand;
        final double health;
        final int food;
        final int level;

        RawInventoryData(List<RawItem> items, List<RawItem> armor, RawItem offhand,
                         double health, int food, int level) {
            this.items = items;
            this.armor = armor;
            this.offhand = offhand;
            this.health = health;
            this.food = food;
            this.level = level;
        }
    }

    /** Convenience synchronous path combining extraction and serialization. */
    static InventorySnapshot capture(shitbotteam.ultra.minecraft.api.Player identity, Player player) {
        return serialize(identity, captureRaw(player));
    }

    /** Runs quickly on the player's owning region/main thread; avoids JSON and regex work. */
    static RawInventoryData captureRaw(Player player) {
        PlayerInventory inv = player.getInventory();
        ItemStack[] contents = inv.getContents();
        int storageLen = Math.min(36, contents == null ? 0 : contents.length);
        List<RawItem> items = new ArrayList<RawItem>();
        for (int slot = 0; slot < storageLen; slot++) {
            RawItem item = readItem(slot, contents[slot]);
            if (item != null) items.add(item);
        }

        ItemStack[] armorContents = inv.getArmorContents();
        List<RawItem> armor = new ArrayList<RawItem>(armorContents == null ? 0 : armorContents.length);
        if (armorContents != null) {
            for (int i = 0; i < armorContents.length; i++) {
                RawItem item = readItem(100 + i, armorContents[i]);
                if (item != null) armor.add(item);
            }
        }

        RawItem offhand = readItem(40, BukkitCompat.readOffhand(inv));
        return new RawInventoryData(
                items,
                armor,
                offhand,
                BukkitCompat.readHealth(player),
                player.getFoodLevel(),
                player.getLevel());
    }

    /** Thread-safe pure serialization safe to run asynchronously on worker threads. */
    static InventorySnapshot serialize(shitbotteam.ultra.minecraft.api.Player identity, RawInventoryData raw) {
        JsonObject root = new JsonObject();

        JsonArray items = new JsonArray();
        for (int i = 0; i < raw.items.size(); i++) {
            items.add(toJson(raw.items.get(i)));
        }
        root.add("items", items);

        JsonArray armor = new JsonArray();
        for (int i = 0; i < raw.armor.size(); i++) {
            armor.add(toJson(raw.armor.get(i)));
        }
        root.add("armor", armor);

        JsonArray offhand = new JsonArray();
        if (raw.offhand != null) {
            offhand.add(toJson(raw.offhand));
        }
        root.add("offhand", offhand);

        root.addProperty("health", raw.health);
        root.addProperty("food", raw.food);
        root.addProperty("level", raw.level);

        return InventorySnapshot.capture(identity, JsonData.of(root.toString()));
    }

    private static RawItem readItem(int slot, ItemStack stack) {
        if (stack == null || stack.getAmount() <= 0) return null;
        Material mat = stack.getType();
        if (mat == null || mat == Material.AIR) return null;

        ItemMeta meta = null;
        try { meta = stack.hasItemMeta() ? stack.getItemMeta() : null; }
        catch (Throwable ignored) { }

        int dmg = BukkitCompat.itemDamage(stack, meta);
        boolean unbreakable = BukkitCompat.isUnbreakable(meta);
        String display = null;
        boolean enchanted = false;
        if (meta != null) {
            try {
                if (meta.hasDisplayName()) {
                    display = meta.getDisplayName();
                }
            } catch (Throwable ignored) { }
            try {
                enchanted = meta.hasEnchants();
            } catch (Throwable ignored) { }
        }
        if (!enchanted && meta == null) {
            try {
                enchanted = !stack.getEnchantments().isEmpty();
            } catch (Throwable ignored) { }
        }
        return new RawItem(slot, mat, stack.getAmount(), dmg, unbreakable, display, enchanted);
    }

    private static JsonObject toJson(RawItem item) {
        JsonObject obj = new JsonObject();
        obj.addProperty("slot", item.slot);
        obj.addProperty("id", BukkitCompat.materialId(item.material));
        obj.addProperty("name", item.material.name());
        obj.addProperty("count", item.count);
        if (item.damage > 0) obj.addProperty("damage", item.damage);
        if (item.unbreakable) obj.addProperty("unbreakable", true);
        if (item.displayName != null) {
            String clean = TextFormat.stripLegacyColors(item.displayName).trim();
            if (!clean.isEmpty()) {
                obj.addProperty("display_name", clean);
            }
        }
        if (item.enchanted) obj.addProperty("enchanted", true);
        return obj;
    }
}
