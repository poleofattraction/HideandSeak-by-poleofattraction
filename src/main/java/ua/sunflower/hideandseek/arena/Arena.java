package ua.sunflower.hideandseek.arena;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.util.LocUtil;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Дані арени: точки появи, межі та точки бонусів. Зберігаються в arena.yml. */
public final class Arena {

    private final SunflowerHideAndSeek plugin;
    private final File file;

    private Location spawn;
    private Location seekerSpawn;
    private Location hiderSpawn;

    private boolean bounds;
    private String boundsWorld;
    private int minX, minY, minZ, maxX, maxY, maxZ;

    private Location pendingPos1;
    private Location pendingPos2;

    private final List<Location> bonusPoints = new ArrayList<>();

    public Arena(SunflowerHideAndSeek plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "arena.yml");
    }

    public void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        spawn = LocUtil.read(y.getConfigurationSection("spawn"));
        seekerSpawn = LocUtil.read(y.getConfigurationSection("seeker-spawn"));
        hiderSpawn = LocUtil.read(y.getConfigurationSection("hider-spawn"));

        bounds = y.getBoolean("bounds.enabled", false);
        boundsWorld = y.getString("bounds.world");
        minX = y.getInt("bounds.min-x");
        minY = y.getInt("bounds.min-y");
        minZ = y.getInt("bounds.min-z");
        maxX = y.getInt("bounds.max-x");
        maxY = y.getInt("bounds.max-y");
        maxZ = y.getInt("bounds.max-z");
        if (bounds && (boundsWorld == null || Bukkit.getWorld(boundsWorld) == null)) {
            plugin.getLogger().warning("Світ меж арени '" + boundsWorld + "' не завантажений — межі тимчасово не діють.");
        }

        bonusPoints.clear();
        ConfigurationSection bp = y.getConfigurationSection("bonus-points");
        if (bp != null) {
            for (String key : bp.getKeys(false)) {
                Location l = LocUtil.read(bp.getConfigurationSection(key));
                if (l != null) {
                    bonusPoints.add(l);
                }
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        LocUtil.write(y, "spawn", spawn);
        LocUtil.write(y, "seeker-spawn", seekerSpawn);
        LocUtil.write(y, "hider-spawn", hiderSpawn);
        y.set("bounds.enabled", bounds);
        y.set("bounds.world", boundsWorld);
        y.set("bounds.min-x", minX);
        y.set("bounds.min-y", minY);
        y.set("bounds.min-z", minZ);
        y.set("bounds.max-x", maxX);
        y.set("bounds.max-y", maxY);
        y.set("bounds.max-z", maxZ);
        ConfigurationSection bp = y.createSection("bonus-points");
        for (int i = 0; i < bonusPoints.size(); i++) {
            LocUtil.write(bp, "p" + (i + 1), bonusPoints.get(i));
        }
        String data = y.saveToString();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Files.createDirectories(file.getParentFile().toPath());
                Files.writeString(file.toPath(), data, StandardCharsets.UTF_8);
            } catch (IOException ex) {
                plugin.getLogger().warning("Не вдалося зберегти arena.yml: " + ex.getMessage());
            }
        });
    }

    // ---------- точки появи ----------

    public boolean isReady() {
        return spawn != null || (hiderSpawn != null && seekerSpawn != null);
    }

    public Location spawn() {
        return spawn == null ? null : spawn.clone();
    }

    public Location hiderSpawn() {
        Location l = hiderSpawn != null ? hiderSpawn : spawn;
        return l == null ? null : l.clone();
    }

    public Location seekerSpawn() {
        Location l = seekerSpawn != null ? seekerSpawn : spawn;
        return l == null ? null : l.clone();
    }

    public void setSpawn(Location l) {
        this.spawn = l.clone();
        save();
    }

    public void setSeekerSpawn(Location l) {
        this.seekerSpawn = l.clone();
        save();
    }

    public void setHiderSpawn(Location l) {
        this.hiderSpawn = l.clone();
        save();
    }

    // ---------- межі ----------

    public boolean hasBounds() {
        return bounds && boundsWorld != null && Bukkit.getWorld(boundsWorld) != null;
    }

    public void setPos1(Location l) {
        pendingPos1 = l.clone();
    }

    public void setPos2(Location l) {
        pendingPos2 = l.clone();
    }

    public boolean hasPendingCorners() {
        return pendingPos1 != null && pendingPos2 != null;
    }

    /** Застосовує дві збережені кутові точки. Повертає false, якщо вони в різних світах. */
    public boolean applyPendingCorners() {
        if (!hasPendingCorners()) {
            return false;
        }
        World w1 = pendingPos1.getWorld();
        World w2 = pendingPos2.getWorld();
        if (w1 == null || !w1.equals(w2)) {
            return false;
        }
        setBounds(w1.getName(),
                Math.min(pendingPos1.getBlockX(), pendingPos2.getBlockX()),
                Math.min(pendingPos1.getBlockY(), pendingPos2.getBlockY()),
                Math.min(pendingPos1.getBlockZ(), pendingPos2.getBlockZ()),
                Math.max(pendingPos1.getBlockX(), pendingPos2.getBlockX()),
                Math.max(pendingPos1.getBlockY(), pendingPos2.getBlockY()),
                Math.max(pendingPos1.getBlockZ(), pendingPos2.getBlockZ()));
        return true;
    }

    /** Квадрат навколо центра на всю висоту світу. */
    public void setRadius(Location center, int radius) {
        World w = center.getWorld();
        if (w == null) {
            return;
        }
        setBounds(w.getName(),
                center.getBlockX() - radius, w.getMinHeight(), center.getBlockZ() - radius,
                center.getBlockX() + radius, w.getMaxHeight(), center.getBlockZ() + radius);
    }

    private void setBounds(String world, int x1, int y1, int z1, int x2, int y2, int z2) {
        this.bounds = true;
        this.boundsWorld = world;
        this.minX = x1;
        this.minY = y1;
        this.minZ = z1;
        this.maxX = x2;
        this.maxY = y2;
        this.maxZ = z2;
        save();
    }

    public void clearBounds() {
        bounds = false;
        boundsWorld = null;
        pendingPos1 = null;
        pendingPos2 = null;
        save();
    }

    public String describeBounds() {
        if (!bounds) {
            return "—";
        }
        return boundsWorld + " [" + minX + ", " + minY + ", " + minZ + "] → [" + maxX + ", " + maxY + ", " + maxZ + "]";
    }

    /** true, якщо точка за межами арени (або в іншому світі / у безодні). */
    public boolean isOutside(Location l) {
        if (l == null || l.getWorld() == null) {
            return true;
        }
        if (hasBounds()) {
            return !boundsWorld.equals(l.getWorld().getName())
                    || l.getX() < minX || l.getX() >= maxX + 1.0
                    || l.getY() < minY || l.getY() >= maxY + 1.0
                    || l.getZ() < minZ || l.getZ() >= maxZ + 1.0;
        }
        Location ref = spawn != null ? spawn : (hiderSpawn != null ? hiderSpawn : seekerSpawn);
        if (ref != null && ref.getWorld() != null && !ref.getWorld().equals(l.getWorld())) {
            return true;
        }
        return l.getY() < l.getWorld().getMinHeight() - 5;
    }

    /** Притискає координати до меж арени (лише X/Z). */
    public Location clampXZ(Location l) {
        if (!hasBounds() || l.getWorld() == null || !boundsWorld.equals(l.getWorld().getName())) {
            return l;
        }
        Location c = l.clone();
        c.setX(Math.max(minX + 0.5, Math.min(maxX + 0.5, c.getX())));
        c.setZ(Math.max(minZ + 0.5, Math.min(maxZ + 0.5, c.getZ())));
        return c;
    }

    // ---------- бонуси ----------

    public List<Location> bonusPoints() {
        return Collections.unmodifiableList(bonusPoints);
    }

    public void addBonusPoint(Location l) {
        bonusPoints.add(l.clone());
        save();
    }

    public void clearBonusPoints() {
        bonusPoints.clear();
        save();
    }
}
