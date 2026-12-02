package ua.sunflower.hideandseek.util;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/** Створює предмети з секцій конфігурації (material, amount, name, lore). */
public final class ItemFactory {

    private ItemFactory() {
    }

    public static ItemStack build(ConfigurationSection s, Material fallback, NamespacedKey tagKey, String tagValue) {
        Material material = fallback;
        int amount = 1;
        if (s != null) {
            Material parsed = Material.matchMaterial(s.getString("material", fallback.name()));
            if (parsed != null && parsed.isItem()) {
                material = parsed;
            }
            amount = Math.max(1, Math.min(64, s.getInt("amount", 1)));
        }
        ItemStack stack = new ItemStack(material, amount);
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return stack;
        }
        if (s != null) {
            String name = s.getString("name");
            if (name != null && !name.isEmpty()) {
                meta.displayName(Text.item(name));
            }
            List<String> lore = s.getStringList("lore");
            if (!lore.isEmpty()) {
                List<Component> lines = new ArrayList<>();
                for (String line : lore) {
                    lines.add(Text.item(line));
                }
                meta.lore(lines);
            }
        }
        if (tagKey != null && tagValue != null) {
            meta.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, tagValue);
        }
        stack.setItemMeta(meta);
        return stack;
    }

    /** Читає службову мітку предмета або null. */
    public static String tag(ItemStack stack, NamespacedKey key) {
        if (stack == null || stack.getType() == Material.AIR || !stack.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return null;
        }
        return meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }
}
