package ua.sunflower.hideandseek.util;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

public final class LocUtil {

    private LocUtil() {
    }

    public static void write(ConfigurationSection parent, String key, Location loc) {
        if (loc == null || loc.getWorld() == null) {
            parent.set(key, null);
            return;
        }
        ConfigurationSection s = parent.createSection(key);
        s.set("world", loc.getWorld().getName());
        s.set("x", loc.getX());
        s.set("y", loc.getY());
        s.set("z", loc.getZ());
        s.set("yaw", (double) loc.getYaw());
        s.set("pitch", (double) loc.getPitch());
    }

    /** Повертає null, якщо секції немає або світ не завантажений. */
    public static Location read(ConfigurationSection s) {
        if (s == null) {
            return null;
        }
        String worldName = s.getString("world");
        if (worldName == null) {
            return null;
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return null;
        }
        return new Location(world, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
                (float) s.getDouble("yaw"), (float) s.getDouble("pitch"));
    }
}
