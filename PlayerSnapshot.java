package ua.sunflower.hideandseek.snapshot;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/** Стан гравця до гри: координати, інвентар, режим гри, здоров'я, ефекти. Відновлюється після раунду. */
public final class PlayerSnapshot {

    private final UUID uuid;
    private final Location location;
    private final String worldName;
    private final GameMode gameMode;
    private final ItemStack[] contents;
    private final double health;
    private final int food;
    private final float saturation;
    private final boolean allowFlight;
    private final List<PotionEffect> effects;

    private PlayerSnapshot(UUID uuid, Location location, String worldName, GameMode gameMode, ItemStack[] contents,
                           double health, int food, float saturation, boolean allowFlight, List<PotionEffect> effects) {
        this.uuid = uuid;
        this.location = location;
        this.worldName = worldName;
        this.gameMode = gameMode;
        this.contents = contents;
        this.health = health;
        this.food = food;
        this.saturation = saturation;
        this.allowFlight = allowFlight;
        this.effects = effects;
    }

    public static PlayerSnapshot capture(Player p) {
        ItemStack[] raw = p.getInventory().getContents();
        ItemStack[] copy = new ItemStack[raw.length];
        for (int i = 0; i < raw.length; i++) {
            copy[i] = raw[i] == null ? new ItemStack(Material.AIR) : raw[i].clone();
        }
        Location loc = p.getLocation().clone();
        return new PlayerSnapshot(p.getUniqueId(), loc, loc.getWorld() == null ? null : loc.getWorld().getName(),
                p.getGameMode(), copy, p.getHealth(), p.getFoodLevel(), p.getSaturation(), p.getAllowFlight(),
                new ArrayList<>(p.getActivePotionEffects()));
    }

    public UUID uuid() {
        return uuid;
    }

    /** Місце, куди треба повернути гравця (якщо світ зник — спавн основного світу). */
    public Location returnLocation() {
        World w = worldName == null ? null : Bukkit.getWorld(worldName);
        if (w == null) {
            World fallback = Bukkit.getWorlds().get(0);
            return fallback.getSpawnLocation();
        }
        Location l = location.clone();
        l.setWorld(w);
        return l;
    }

    /** Відновлює все, окрім позиції (її телепортує GameManager). */
    public void restore(Player p) {
        for (PotionEffect e : new ArrayList<>(p.getActivePotionEffects())) {
            p.removePotionEffect(e.getType());
        }
        p.getInventory().clear();
        p.getInventory().setContents(contents);
        p.setGameMode(gameMode);
        p.setFoodLevel(food);
        p.setSaturation(saturation);
        try {
            p.setHealth(health);
        } catch (IllegalArgumentException ignored) {
            // здоров'я більше за поточний максимум — залишаємо як є
        }
        p.setAllowFlight(allowFlight || gameMode == GameMode.CREATIVE || gameMode == GameMode.SPECTATOR);
        for (PotionEffect e : effects) {
            p.addPotionEffect(e);
        }
        p.setFireTicks(0);
        p.setFallDistance(0f);
    }

    // ---------- YAML ----------

    public String toYaml() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("world", worldName);
        y.set("x", location.getX());
        y.set("y", location.getY());
        y.set("z", location.getZ());
        y.set("yaw", (double) location.getYaw());
        y.set("pitch", (double) location.getPitch());
        y.set("gamemode", gameMode.name());
        y.set("health", health);
        y.set("food", food);
        y.set("saturation", (double) saturation);
        y.set("allow-flight", allowFlight);
        y.set("effects", effects);
        y.set("inventory", Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(contents)));
        return y.saveToString();
    }

    public static PlayerSnapshot fromYaml(UUID uuid, String data) {
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(data);
        } catch (Exception ex) {
            return null;
        }
        String worldName = y.getString("world");
        World w = worldName == null ? null : Bukkit.getWorld(worldName);
        Location loc = new Location(w, y.getDouble("x"), y.getDouble("y"), y.getDouble("z"),
                (float) y.getDouble("yaw"), (float) y.getDouble("pitch"));
        GameMode gm;
        try {
            gm = GameMode.valueOf(y.getString("gamemode", "SURVIVAL"));
        } catch (IllegalArgumentException ex) {
            gm = GameMode.SURVIVAL;
        }
        ItemStack[] items;
        String inv = y.getString("inventory");
        try {
            items = inv == null ? new ItemStack[0] : ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(inv));
        } catch (RuntimeException ex) {
            items = new ItemStack[0];
        }
        List<PotionEffect> fx = new ArrayList<>();
        List<?> rawEffects = y.getList("effects");
        if (rawEffects != null) {
            for (Object o : rawEffects) {
                if (o instanceof PotionEffect pe) {
                    fx.add(pe);
                }
            }
        }
        return new PlayerSnapshot(uuid, loc, worldName, gm, items, y.getDouble("health", 20.0),
                y.getInt("food", 20), (float) y.getDouble("saturation", 5.0), y.getBoolean("allow-flight"), fx);
    }
}
