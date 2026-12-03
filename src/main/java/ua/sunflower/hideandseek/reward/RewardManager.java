package ua.sunflower.hideandseek.reward;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.util.ItemFactory;
import ua.sunflower.hideandseek.util.Text;

import java.util.Map;

/** Видача нагород із розділу rewards у config.yml. Нічого не прописано в коді. */
public final class RewardManager {

    private final SunflowerHideAndSeek plugin;

    public RewardManager(SunflowerHideAndSeek plugin) {
        this.plugin = plugin;
    }

    /** section: hiders-win, seekers-win або participation. */
    public void give(Player player, String section) {
        if (!plugin.getConfig().getBoolean("rewards.enabled", true)) {
            return;
        }
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("rewards." + section);
        if (s == null || !s.getBoolean("enabled", true)) {
            return;
        }

        ConfigurationSection items = s.getConfigurationSection("items");
        if (items != null) {
            for (String key : items.getKeys(false)) {
                ConfigurationSection is = items.getConfigurationSection(key);
                if (is == null) {
                    continue;
                }
                ItemStack stack = ItemFactory.build(is, Material.DIAMOND, null, null);
                Map<Integer, ItemStack> leftover = player.getInventory().addItem(stack);
                for (ItemStack rest : leftover.values()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), rest);
                }
            }
        }

        for (String command : s.getStringList("commands")) {
            String cmd = Text.apply(command, "player", player.getName(), "uuid", player.getUniqueId().toString());
            if (cmd.startsWith("/")) {
                cmd = cmd.substring(1);
            }
            try {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Помилка виконання команди нагороди '" + cmd + "': " + ex.getMessage());
            }
        }

        String message = s.getString("message");
        if (message != null && !message.isEmpty()) {
            player.sendMessage(Text.parse(Text.apply(message, "player", player.getName())));
        }
    }
}
