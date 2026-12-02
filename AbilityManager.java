package ua.sunflower.hideandseek.ability;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.game.GameSession;
import ua.sunflower.hideandseek.game.Phase;
import ua.sunflower.hideandseek.game.Role;
import ua.sunflower.hideandseek.util.Fx;
import ua.sunflower.hideandseek.util.ItemFactory;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Здібності шукачів і хованців: предмети в інвентарі, перезарядка, ліміти використань,
 * активні ефекти (імпульс, компас, невидимість) та фальшиві сліди. Працює лише з головного потоку.
 */
public final class AbilityManager {

    private static final EquipmentSlot[] VISIBLE_SLOTS = {
            EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD,
            EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private static final class FakeTrail {
        final UUID owner;
        final Location pos;
        double dirX;
        double dirZ;
        int halfTicksLeft;
        final double step;
        final String particle;
        final int count;

        FakeTrail(UUID owner, Location pos, double angle, int halfTicks, double step, String particle, int count) {
            this.owner = owner;
            this.pos = pos;
            this.dirX = Math.cos(angle);
            this.dirZ = Math.sin(angle);
            this.halfTicksLeft = halfTicks;
            this.step = step;
            this.particle = particle;
            this.count = count;
        }
    }

    private final SunflowerHideAndSeek plugin;
    private final GameSession session;
    private final NamespacedKey abilityKey;
    private final Random random = new Random();

    private final Map<UUID, Map<AbilityType, Long>> cooldowns = new HashMap<>();
    private final Map<UUID, Map<AbilityType, Integer>> uses = new HashMap<>();
    private final Map<UUID, Long> pulseUntil = new HashMap<>();
    private final Map<UUID, Long> compassUntil = new HashMap<>();
    private final Map<UUID, Long> invisibleUntil = new HashMap<>();
    private final Map<UUID, Boolean> invisibleHidesGear = new HashMap<>();
    private final List<FakeTrail> trails = new ArrayList<>();

    public AbilityManager(SunflowerHideAndSeek plugin, GameSession session) {
        this.plugin = plugin;
        this.session = session;
        this.abilityKey = new NamespacedKey(plugin, "ability");
    }

    public NamespacedKey abilityKey() {
        return abilityKey;
    }

    private ConfigurationSection section(AbilityType type) {
        return plugin.getConfig().getConfigurationSection("abilities." + type.path());
    }

    private String abilityName(AbilityType type) {
        return plugin.getConfig().getString("messages.ability-names." + type.nameKey(), type.name());
    }

    private void actionBar(Player p, String key, String... kv) {
        p.sendActionBar(plugin.messages().component(key, kv));
    }

    // ------------------------------------------------------------------ предмети

    private static Material defaultMaterial(AbilityType type) {
        return switch (type) {
            case PULSE -> Material.ECHO_SHARD;
            case COMPASS -> Material.COMPASS;
            case NIGHT_VISION -> Material.ENDER_EYE;
            case SPEED -> Material.SUGAR;
            case INVISIBILITY -> Material.PHANTOM_MEMBRANE;
            case FAKE_TRAIL -> Material.FEATHER;
        };
    }

    public AbilityType abilityOf(ItemStack stack) {
        String tag = ItemFactory.tag(stack, abilityKey);
        if (tag == null) {
            return null;
        }
        try {
            return AbilityType.valueOf(tag);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    public void removeItems(Player p) {
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            ItemStack it = p.getInventory().getItem(i);
            if (it != null && abilityOf(it) != null) {
                p.getInventory().setItem(i, null);
            }
        }
    }

    /** Видає предмети здібностей відповідної ролі (попередні прибирає). */
    public void giveItems(Player p, Role role) {
        removeItems(p);
        int fallbackSlot = 0;
        for (AbilityType type : AbilityType.values()) {
            if (type.role() != role) {
                continue;
            }
            ConfigurationSection s = section(type);
            if (s == null || !s.getBoolean("enabled", true)) {
                continue;
            }
            ItemStack stack = ItemFactory.build(s.getConfigurationSection("item"), defaultMaterial(type), abilityKey, type.name());
            int slot = s.getInt("item.slot", fallbackSlot);
            if (slot < 0 || slot > 8) {
                slot = fallbackSlot;
            }
            p.getInventory().setItem(slot, stack);
            fallbackSlot++;
        }
    }

    // ------------------------------------------------------------------ використання

    /** Повертає true, якщо подію слід скасувати (предмет був предметом здібності). */
    public boolean use(Player p, AbilityType type) {
        UUID id = p.getUniqueId();
        Role role = session.roleOf(id);
        if (role == null || role != type.role()) {
            return true;
        }
        Phase phase = session.phase();
        boolean allowed = phase == Phase.SEEKING || (phase == Phase.HIDING && type.role() == Role.HIDER);
        if (!allowed) {
            actionBar(p, "ability.not-now");
            return true;
        }
        ConfigurationSection s = section(type);
        if (s == null || !s.getBoolean("enabled", true)) {
            return true;
        }
        long now = System.currentTimeMillis();
        Long until = cooldowns.getOrDefault(id, Map.of()).get(type);
        if (until != null && until > now) {
            int left = (int) Math.ceil((until - now) / 1000.0);
            actionBar(p, "ability.cooldown", "ability", abilityName(type), "seconds", String.valueOf(left));
            return true;
        }
        int max = s.getInt("max-uses", 0);
        int used = uses.getOrDefault(id, Map.of()).getOrDefault(type, 0);
        if (max > 0 && used >= max) {
            actionBar(p, "ability.no-uses", "ability", abilityName(type));
            return true;
        }

        boolean ok = switch (type) {
            case PULSE -> usePulse(p, s);
            case COMPASS -> useCompass(p, s);
            case NIGHT_VISION -> useNightVision(p, s);
            case SPEED -> {
                startSpeed(p, s.getInt("duration-seconds", 6), s.getInt("amplifier", 1));
                yield true;
            }
            case INVISIBILITY -> {
                startInvisibility(p, s.getInt("duration-seconds", 8), s.getBoolean("hide-equipment", true));
                yield true;
            }
            case FAKE_TRAIL -> {
                startFakeTrail(p);
                yield true;
            }
        };
        if (!ok) {
            return true;
        }
        cooldowns.computeIfAbsent(id, k -> new EnumMap<>(AbilityType.class))
                .put(type, now + s.getInt("cooldown-seconds", 60) * 1000L);
        uses.computeIfAbsent(id, k -> new EnumMap<>(AbilityType.class)).merge(type, 1, Integer::sum);
        Fx.sound(p, s.getString("sound", ""));
        actionBar(p, "ability.activated", "ability", abilityName(type));
        return true;
    }

    private boolean usePulse(Player p, ConfigurationSection s) {
        long dur = s.getInt("duration-seconds", 3) * 1000L;
        pulseUntil.put(p.getUniqueId(), System.currentTimeMillis() + dur);
        int found = pulseBurst(p, s);
        if (found == 0) {
            actionBar(p, "ability.pulse-empty");
        }
        return true;
    }

    private boolean useCompass(Player p, ConfigurationSection s) {
        if (nearestHider(p, s.getDouble("max-range", 0)) == null) {
            actionBar(p, "ability.no-hiders");
            return false;
        }
        compassUntil.put(p.getUniqueId(), System.currentTimeMillis() + s.getInt("duration-seconds", 20) * 1000L);
        updateCompass(p, s);
        return true;
    }

    private boolean useNightVision(Player p, ConfigurationSection s) {
        int ticks = s.getInt("duration-seconds", 30) * 20;
        p.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, ticks, 0, false, false, true));
        return true;
    }

    // ------------------------------------------------------------------ ефекти (також для бонусів)

    public void startSpeed(Player p, int seconds, int amplifier) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, seconds * 20, Math.max(0, amplifier), false, false, true));
    }

    public void startInvisibility(Player p, int seconds, boolean hideGear) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, seconds * 20, 0, false, false, true));
        invisibleUntil.put(p.getUniqueId(), System.currentTimeMillis() + seconds * 1000L);
        invisibleHidesGear.put(p.getUniqueId(), hideGear);
        if (hideGear) {
            hideEquipment(p);
        }
    }

    public void startFakeTrail(Player p) {
        ConfigurationSection s = section(AbilityType.FAKE_TRAIL);
        double min = s == null ? 15 : s.getDouble("min-distance", 15);
        double max = s == null ? 30 : s.getDouble("max-distance", 30);
        double step = s == null ? 1.5 : s.getDouble("step", 1.5);
        int seconds = s == null ? 20 : s.getInt("duration-seconds", 20);
        int maxActive = s == null ? 1 : Math.max(1, s.getInt("max-active", 1));
        String particle = s == null ? "END_ROD" : s.getString("particle", "END_ROD");
        int count = s == null ? 4 : s.getInt("particle-count", 4);

        // не більше N слідів одного гравця: найстаріший зникає
        List<FakeTrail> own = new ArrayList<>();
        for (FakeTrail t : trails) {
            if (t.owner.equals(p.getUniqueId())) {
                own.add(t);
            }
        }
        while (own.size() >= maxActive) {
            trails.remove(own.remove(0));
        }

        Location base = p.getLocation();
        Location pos = null;
        for (int i = 0; i < 16 && pos == null; i++) {
            double ang = random.nextDouble() * Math.PI * 2;
            double d = min + random.nextDouble() * Math.max(0.0, max - min);
            Location c = base.clone().add(Math.cos(ang) * d, 0, Math.sin(ang) * d);
            if (!plugin.arena().isOutside(c)) {
                pos = c;
            }
        }
        if (pos == null) {
            pos = plugin.arena().clampXZ(base.clone().add(min, 0, 0));
        }
        trails.add(new FakeTrail(p.getUniqueId(), pos, random.nextDouble() * Math.PI * 2, seconds * 2, step, particle, count));
    }

    /** Бонус «додатковий імпульс»: скидає перезарядку і повертає використання. */
    public void grantExtraPulse(Player p) {
        Map<AbilityType, Long> cd = cooldowns.get(p.getUniqueId());
        if (cd != null) {
            cd.remove(AbilityType.PULSE);
        }
        Map<AbilityType, Integer> u = uses.get(p.getUniqueId());
        if (u != null) {
            u.computeIfPresent(AbilityType.PULSE, (k, v) -> Math.max(0, v - 1));
        }
    }

    public boolean isInvisible(UUID id) {
        return invisibleUntil.getOrDefault(id, 0L) > System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ тікі

    /** Кожні 0,5 с: частинки імпульсу, рух фальшивих слідів. */
    public void tickHalf() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<UUID, Long>> it = pulseUntil.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Long> e = it.next();
            Player p = plugin.getServer().getPlayer(e.getKey());
            if (p == null || e.getValue() < now || session.roleOf(e.getKey()) != Role.SEEKER) {
                it.remove();
                continue;
            }
            ConfigurationSection s = section(AbilityType.PULSE);
            if (s != null) {
                pulseBurst(p, s);
            }
        }
        tickTrails();
    }

    /** Щосекунди: оновлення компаса, перевірка невидимості. */
    public void tickSecond() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<UUID, Long>> it = compassUntil.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Long> e = it.next();
            Player p = plugin.getServer().getPlayer(e.getKey());
            if (p == null) {
                it.remove();
                continue;
            }
            if (e.getValue() < now || session.roleOf(e.getKey()) != Role.SEEKER) {
                p.setCompassTarget(p.getWorld().getSpawnLocation());
                it.remove();
                continue;
            }
            ConfigurationSection s = section(AbilityType.COMPASS);
            if (s != null) {
                updateCompass(p, s);
            }
        }
        for (Iterator<Map.Entry<UUID, Long>> it = invisibleUntil.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Long> e = it.next();
            Player p = plugin.getServer().getPlayer(e.getKey());
            boolean gear = invisibleHidesGear.getOrDefault(e.getKey(), true);
            if (p == null) {
                it.remove();
                invisibleHidesGear.remove(e.getKey());
                continue;
            }
            if (e.getValue() < now) {
                it.remove();
                invisibleHidesGear.remove(e.getKey());
                restoreEquipment(p);
                continue;
            }
            if (gear) {
                hideEquipment(p); // клієнт може перемалювати предмети — повторюємо щосекунди
            }
        }
    }

    private int pulseBurst(Player seeker, ConfigurationSection s) {
        double radius = s.getDouble("radius", 25);
        double r2 = radius * radius;
        String particle = s.getString("particle", "END_ROD");
        int count = s.getInt("particle-count", 6);
        double jitter = s.getDouble("approximate-offset", 2.0);
        boolean ignoreInvisible = s.getBoolean("ignore-invisible", true);
        int found = 0;
        for (Player h : session.onlineOf(Role.HIDER)) {
            if (!h.getWorld().equals(seeker.getWorld())) {
                continue;
            }
            if (ignoreInvisible && isInvisible(h.getUniqueId())) {
                continue;
            }
            if (h.getLocation().distanceSquared(seeker.getLocation()) > r2) {
                continue;
            }
            Location l = h.getLocation().add(
                    (random.nextDouble() * 2 - 1) * jitter,
                    1.0 + (random.nextDouble() - 0.5),
                    (random.nextDouble() * 2 - 1) * jitter);
            Fx.particle(seeker, particle, l, count, 0.15, 0.3, 0.15);
            found++;
        }
        return found;
    }

    private Player nearestHider(Player seeker, double maxRange) {
        Player best = null;
        double bestDist = Double.MAX_VALUE;
        for (Player h : session.onlineOf(Role.HIDER)) {
            if (!h.getWorld().equals(seeker.getWorld())) {
                continue;
            }
            double d = h.getLocation().distanceSquared(seeker.getLocation());
            if (maxRange > 0 && d > maxRange * maxRange) {
                continue;
            }
            if (d < bestDist) {
                bestDist = d;
                best = h;
            }
        }
        return best;
    }

    private void updateCompass(Player p, ConfigurationSection s) {
        Player target = nearestHider(p, s.getDouble("max-range", 0));
        if (target == null) {
            actionBar(p, "ability.no-hiders");
            return;
        }
        p.setCompassTarget(target.getLocation());
        double dist = target.getLocation().distance(p.getLocation());
        actionBar(p, "ability.compass-hint", "distance", Hints.distanceWord(plugin, dist));
    }

    private void tickTrails() {
        double renderDistance = plugin.getConfig().getDouble("abilities.hider.fake-trail.render-distance", 48);
        double rd2 = renderDistance * renderDistance;
        for (Iterator<FakeTrail> it = trails.iterator(); it.hasNext(); ) {
            FakeTrail t = it.next();
            if (t.halfTicksLeft-- <= 0 || session.roleOf(t.owner) != Role.HIDER) {
                it.remove();
                continue;
            }
            // невеликі випадкові повороти, щоб слід виглядав як жива ціль
            if (random.nextInt(4) == 0) {
                double a = Math.atan2(t.dirZ, t.dirX) + (random.nextDouble() - 0.5) * 1.2;
                t.dirX = Math.cos(a);
                t.dirZ = Math.sin(a);
            }
            Location next = t.pos.clone().add(t.dirX * t.step, 0, t.dirZ * t.step);
            if (plugin.arena().isOutside(next)) {
                t.dirX = -t.dirX;
                t.dirZ = -t.dirZ;
            } else {
                t.pos.setX(next.getX());
                t.pos.setZ(next.getZ());
            }
            Location show = t.pos.clone().add(0, 1.0, 0);
            for (Player seeker : session.onlineOf(Role.SEEKER)) {
                if (seeker.getWorld().equals(show.getWorld()) && seeker.getLocation().distanceSquared(show) <= rd2) {
                    Fx.particle(seeker, t.particle, show, t.count, 0.15, 0.3, 0.15);
                }
            }
        }
    }

    // ------------------------------------------------------------------ екіпірування під невидимістю

    private void hideEquipment(Player hider) {
        ItemStack air = new ItemStack(Material.AIR);
        for (Player viewer : session.onlinePlayers()) {
            if (viewer.equals(hider)) {
                continue;
            }
            for (EquipmentSlot slot : VISIBLE_SLOTS) {
                viewer.sendEquipmentChange(hider, slot, air);
            }
        }
    }

    private void restoreEquipment(Player hider) {
        for (Player viewer : session.onlinePlayers()) {
            if (viewer.equals(hider)) {
                continue;
            }
            for (EquipmentSlot slot : VISIBLE_SLOTS) {
                viewer.sendEquipmentChange(hider, slot, hider.getInventory().getItem(slot));
            }
        }
    }

    // ------------------------------------------------------------------ очищення

    /** Прибирає всі активні ефекти здібностей гравця (при зміні ролі, виході, кінці гри). */
    public void resetActive(Player p) {
        UUID id = p.getUniqueId();
        pulseUntil.remove(id);
        if (compassUntil.remove(id) != null) {
            p.setCompassTarget(p.getWorld().getSpawnLocation());
        }
        boolean wasInvisible = invisibleUntil.remove(id) != null;
        invisibleHidesGear.remove(id);
        p.removePotionEffect(PotionEffectType.SPEED);
        p.removePotionEffect(PotionEffectType.INVISIBILITY);
        p.removePotionEffect(PotionEffectType.NIGHT_VISION);
        if (wasInvisible) {
            restoreEquipment(p);
        }
        trails.removeIf(t -> t.owner.equals(id));
    }

    /** Повне очищення даних гравця (вихід із гри). */
    public void forget(UUID id) {
        pulseUntil.remove(id);
        compassUntil.remove(id);
        invisibleUntil.remove(id);
        invisibleHidesGear.remove(id);
        cooldowns.remove(id);
        uses.remove(id);
        trails.removeIf(t -> t.owner.equals(id));
    }

    public void clearAll() {
        for (Player p : session.onlinePlayers()) {
            resetActive(p);
        }
        pulseUntil.clear();
        compassUntil.clear();
        invisibleUntil.clear();
        invisibleHidesGear.clear();
        trails.clear();
    }
}
