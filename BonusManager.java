package ua.sunflower.hideandseek.bonus;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.game.GameSession;
import ua.sunflower.hideandseek.game.Role;
import ua.sunflower.hideandseek.util.Fx;
import ua.sunflower.hideandseek.util.ItemFactory;
import ua.sunflower.hideandseek.util.Text;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Бонуси на арені: поява у налаштованих точках, зникнення за часом, підбір гравцями. */
public final class BonusManager {

    private static final class Bonus {
        final Item item;
        final String type;
        final Location location;
        final int expireAt;

        Bonus(Item item, String type, Location location, int expireAt) {
            this.item = item;
            this.type = type;
            this.location = location;
            this.expireAt = expireAt;
        }
    }

    private final SunflowerHideAndSeek plugin;
    private final GameSession session;
    private final NamespacedKey bonusKey;
    private final Random random = new Random();
    private final List<Bonus> active = new ArrayList<>();
    private int nextSpawnAt;
    private boolean warnedNoPoints;

    public BonusManager(SunflowerHideAndSeek plugin, GameSession session) {
        this.plugin = plugin;
        this.session = session;
        this.bonusKey = new NamespacedKey(plugin, "bonus");
        this.nextSpawnAt = plugin.getConfig().getInt("bonuses.first-spawn-seconds", 60);
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("bonuses.enabled", true);
    }

    public boolean isBonusEntity(Entity entity) {
        return entity != null && entity.getPersistentDataContainer().has(bonusKey, PersistentDataType.STRING);
    }

    /** Щосекунди (час відраховується від початку пошуку). */
    public void tickSecond(int elapsedSeconds) {
        if (!enabled()) {
            return;
        }
        for (Iterator<Bonus> it = active.iterator(); it.hasNext(); ) {
            Bonus b = it.next();
            if (elapsedSeconds >= b.expireAt || !b.item.isValid()) {
                b.item.remove();
                it.remove();
            }
        }
        if (elapsedSeconds >= nextSpawnAt) {
            spawnWave(elapsedSeconds);
            nextSpawnAt = elapsedSeconds + Math.max(5, plugin.getConfig().getInt("bonuses.spawn-interval-seconds", 45));
        }
    }

    private void spawnWave(int elapsed) {
        List<Location> points = new ArrayList<>(plugin.arena().bonusPoints());
        if (points.isEmpty()) {
            if (!warnedNoPoints) {
                warnedNoPoints = true;
                plugin.getLogger().info("Бонуси увімкнені, але точок немає — додайте їх командою /hs addbonus.");
            }
            return;
        }
        int maxActive = plugin.getConfig().getInt("bonuses.max-active", 3);
        int perWave = Math.max(1, plugin.getConfig().getInt("bonuses.spawn-per-wave", 1));
        int lifetime = Math.max(5, plugin.getConfig().getInt("bonuses.lifetime-seconds", 60));
        for (int i = 0; i < perWave && active.size() < maxActive; i++) {
            String type = pickType();
            if (type == null) {
                return;
            }
            // вільні точки: де ще немає активного бонуса
            List<Location> free = new ArrayList<>();
            for (Location p : points) {
                boolean taken = false;
                for (Bonus b : active) {
                    if (b.location.getWorld() != null && b.location.getWorld().equals(p.getWorld())
                            && b.location.distanceSquared(p) < 2.25) {
                        taken = true;
                        break;
                    }
                }
                if (!taken) {
                    free.add(p);
                }
            }
            if (free.isEmpty()) {
                return;
            }
            Location where = free.get(random.nextInt(free.size())).clone().add(0, 0.3, 0);
            spawn(type, where, elapsed + lifetime);
        }
    }

    private String pickType() {
        ConfigurationSection types = plugin.getConfig().getConfigurationSection("bonuses.types");
        if (types == null) {
            return null;
        }
        int total = 0;
        List<String> ids = new ArrayList<>();
        List<Integer> weights = new ArrayList<>();
        for (String id : types.getKeys(false)) {
            ConfigurationSection t = types.getConfigurationSection(id);
            if (t == null || !t.getBoolean("enabled", true)) {
                continue;
            }
            int w = Math.max(0, t.getInt("weight", 1));
            if (w > 0) {
                ids.add(id);
                weights.add(w);
                total += w;
            }
        }
        if (total <= 0) {
            return null;
        }
        int roll = random.nextInt(total);
        for (int i = 0; i < ids.size(); i++) {
            roll -= weights.get(i);
            if (roll < 0) {
                return ids.get(i);
            }
        }
        return ids.get(ids.size() - 1);
    }

    private void spawn(String type, Location where, int expireAt) {
        if (where.getWorld() == null) {
            return;
        }
        ConfigurationSection t = plugin.getConfig().getConfigurationSection("bonuses.types." + type);
        ItemStack stack = ItemFactory.build(t, Material.NETHER_STAR, null, null);
        stack.setAmount(1);
        Item item = where.getWorld().dropItem(where, stack);
        item.setVelocity(new Vector(0, 0, 0));
        item.setGravity(false);
        item.setPickupDelay(32767);
        item.setUnlimitedLifetime(true);
        item.setPersistent(false);
        item.setInvulnerable(true);
        item.setGlowing(true);
        if (t != null && t.getString("name") != null) {
            item.customName(Text.parse(t.getString("name")));
            item.setCustomNameVisible(true);
        }
        item.getPersistentDataContainer().set(bonusKey, PersistentDataType.STRING, type);
        active.add(new Bonus(item, type, where.clone(), expireAt));
        Fx.sound(session.onlinePlayers(), plugin.getConfig().getString("bonuses.spawn-sound", ""));
        String msg = plugin.getConfig().getString("messages.bonus.spawned");
        if (msg != null && !msg.isEmpty()) {
            plugin.messages().sendTo(session.onlinePlayers(), "bonus.spawned");
        }
    }

    /** Кожні 0,5 с: чи не підібрав хтось бонус. */
    public void tickHalf() {
        if (active.isEmpty()) {
            return;
        }
        double radius = plugin.getConfig().getDouble("bonuses.pickup-radius", 1.6);
        double r2 = radius * radius;
        for (Iterator<Bonus> it = active.iterator(); it.hasNext(); ) {
            Bonus b = it.next();
            if (!b.item.isValid()) {
                it.remove();
                continue;
            }
            Location at = b.item.getLocation();
            for (Player p : session.onlinePlayers()) {
                Role role = session.roleOf(p.getUniqueId());
                if (role == null || !p.getWorld().equals(at.getWorld()) || p.getLocation().distanceSquared(at) > r2) {
                    continue;
                }
                if (!allowedRoles(b.type).contains(role)) {
                    continue;
                }
                apply(p, role, b.type);
                b.item.remove();
                it.remove();
                break;
            }
        }
    }

    private List<Role> allowedRoles(String type) {
        List<Role> out = new ArrayList<>();
        List<String> names = plugin.getConfig().getStringList("bonuses.types." + type + ".roles");
        if (names.isEmpty()) {
            names = switch (type) {
                case "extra-pulse" -> List.of("SEEKER");
                default -> List.of("HIDER");
            };
        }
        for (String n : names) {
            try {
                out.add(Role.valueOf(n.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
                // неправильна роль у конфігурації
            }
        }
        return out;
    }

    private void apply(Player p, Role role, String type) {
        ConfigurationSection t = plugin.getConfig().getConfigurationSection("bonuses.types." + type);
        int duration = t == null ? 8 : t.getInt("duration-seconds", 8);
        int amplifier = t == null ? 1 : t.getInt("amplifier", 1);
        switch (type) {
            case "speed" -> session.abilities().startSpeed(p, duration, amplifier);
            case "invisibility" -> session.abilities().startInvisibility(p, duration, true);
            case "extra-pulse" -> session.abilities().grantExtraPulse(p);
            case "fake-trail" -> session.abilities().startFakeTrail(p);
            default -> {
                return;
            }
        }
        String name = t == null ? type : t.getString("name", type);
        p.sendMessage(plugin.messages().prefixed("bonus.picked", "bonus", name));
        Fx.sound(p, plugin.getConfig().getString("bonuses.pickup-sound", ""));
    }

    public void clear() {
        for (Bonus b : active) {
            b.item.remove();
        }
        active.clear();
    }
}
