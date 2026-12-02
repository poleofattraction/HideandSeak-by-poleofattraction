package ua.sunflower.hideandseek.util;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/** Частинки та звуки, що задаються рядками з конфігурації. */
public final class Fx {

    private static final Map<String, Particle> PARTICLES = new ConcurrentHashMap<>();
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();
    private static Logger logger = Logger.getLogger("SunflowerHideAndSeek");

    private Fx() {
    }

    public static void setLogger(Logger l) {
        logger = l;
    }

    /** Шукає частинку за назвою константи (END_ROD, CLOUD, DUST ...). Рефлексія, щоб не залежати від зміни enum/registry. */
    public static Particle particle(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String key = name.trim().toUpperCase(Locale.ROOT);
        Particle cached = PARTICLES.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            Object value = Particle.class.getField(key).get(null);
            if (value instanceof Particle p) {
                PARTICLES.put(key, p);
                return p;
            }
        } catch (ReflectiveOperationException ignored) {
            // нижче попередження
        }
        if (WARNED.add(key)) {
            logger.warning("Невідома частинка у config.yml: " + name);
        }
        return null;
    }

    /** Показує частинки лише одному гравцеві. */
    public static void particle(Player viewer, String name, Location loc, int count, double dx, double dy, double dz) {
        if (viewer == null || loc == null || loc.getWorld() == null || count <= 0) {
            return;
        }
        Particle particle = particle(name);
        if (particle == null) {
            return;
        }
        Class<?> dataType = particle.getDataType();
        Object data = null;
        if (dataType == Particle.DustOptions.class) {
            data = new Particle.DustOptions(Color.fromRGB(255, 80, 80), 1.3f);
        } else if (dataType != Void.class) {
            return; // частинка потребує додаткових даних, яких немає в конфігурації
        }
        viewer.spawnParticle(particle, loc, count, dx, dy, dz, 0.0, data);
    }

    /** Формат: "ключ;гучність;тон", наприклад "entity.experience_orb.pickup;1.0;1.2". */
    public static void sound(Audience audience, String spec) {
        if (audience == null || spec == null || spec.isBlank() || spec.equalsIgnoreCase("none")) {
            return;
        }
        String[] parts = spec.split(";");
        try {
            Key key = Key.key(parts[0].trim().toLowerCase(Locale.ROOT));
            float volume = parts.length > 1 ? Float.parseFloat(parts[1].trim()) : 1.0f;
            float pitch = parts.length > 2 ? Float.parseFloat(parts[2].trim()) : 1.0f;
            audience.playSound(Sound.sound(key, Sound.Source.MASTER, volume, pitch));
        } catch (RuntimeException ex) {
            if (WARNED.add("sound:" + spec)) {
                logger.warning("Некоректний звук у config.yml: " + spec);
            }
        }
    }

    public static void sound(Collection<? extends Audience> audiences, String spec) {
        for (Audience a : audiences) {
            sound(a, spec);
        }
    }
}
