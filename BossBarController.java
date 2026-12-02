package ua.sunflower.hideandseek.game;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.util.Text;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Єдиний BossBar на всіх учасників раунду: таймер, кількість шукачів і хованців, етап. */
public final class BossBarController {

    private final SunflowerHideAndSeek plugin;
    private BossBar bar;
    private final Set<UUID> viewers = new HashSet<>();

    public BossBarController(SunflowerHideAndSeek plugin) {
        this.plugin = plugin;
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("bossbar.enabled", true);
    }

    public void show(Player p) {
        if (!enabled()) {
            return;
        }
        if (bar == null) {
            bar = BossBar.bossBar(Component.empty(), 1.0f, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS);
        }
        if (viewers.add(p.getUniqueId())) {
            p.showBossBar(bar);
        }
    }

    public void hide(Player p) {
        if (bar != null && viewers.remove(p.getUniqueId())) {
            p.hideBossBar(bar);
        }
    }

    /** Знімає бар з усіх і видаляє його. */
    public void remove() {
        if (bar == null) {
            return;
        }
        for (UUID id : new ArrayList<>(viewers)) {
            Player p = plugin.getServer().getPlayer(id);
            if (p != null) {
                p.hideBossBar(bar);
            }
        }
        viewers.clear();
        bar = null;
    }

    /**
     * @param stageKey  waiting / hiding / seeking / final-hunt / ending
     * @param remaining секунд до кінця етапу
     * @param total     тривалість етапу в секундах
     */
    public void update(String stageKey, int hiders, int seekers, int remaining, int total) {
        if (bar == null) {
            return;
        }
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("bossbar");
        if (c == null) {
            return;
        }
        String stage = c.getString("stages." + stageKey, stageKey.toUpperCase(Locale.ROOT));
        boolean finalHunt = stageKey.equals("final-hunt");
        boolean hiding = stageKey.equals("hiding");
        boolean ending = stageKey.equals("ending");
        int lastMinute = c.getInt("last-minute.seconds", 60);
        boolean inLastMinute = !hiding && !ending && !finalHunt && remaining <= lastMinute && remaining > 0
                && c.getBoolean("last-minute.enabled", true);

        String format;
        BossBar.Color color;
        BossBar.Overlay overlay;

        if (finalHunt) {
            format = c.getString("final-hunt.format", c.getString("format", ""));
            color = parseColor(c.getString("final-hunt.color"), BossBar.Color.RED);
            overlay = parseOverlay(c.getString("final-hunt.overlay"), BossBar.Overlay.NOTCHED_10);
        } else if (hiding) {
            format = c.getString("hiding.format", c.getString("format", ""));
            color = parseColor(c.getString("hiding.color"), BossBar.Color.BLUE);
            overlay = parseOverlay(c.getString("hiding.overlay"), BossBar.Overlay.PROGRESS);
        } else if (ending) {
            format = c.getString("ending.format", c.getString("format", ""));
            color = parseColor(c.getString("ending.color"), BossBar.Color.PURPLE);
            overlay = BossBar.Overlay.PROGRESS;
        } else if (inLastMinute) {
            format = c.getString("last-minute.format", c.getString("format", ""));
            color = parseColor(c.getString("last-minute.color"), BossBar.Color.RED);
            if (c.getBoolean("last-minute.blink", true) && remaining % 2 == 0) {
                color = parseColor(c.getString("last-minute.blink-color"), BossBar.Color.WHITE);
            }
            overlay = parseOverlay(c.getString("last-minute.overlay"), BossBar.Overlay.NOTCHED_20);
        } else {
            format = c.getString("format", "");
            color = colorByTime(c, remaining);
            overlay = parseOverlay(c.getString("overlay"), BossBar.Overlay.PROGRESS);
        }

        Component title = Text.parse(Text.apply(format,
                "stage", stage,
                "hiders", String.valueOf(hiders),
                "seekers", String.valueOf(seekers),
                "time", Text.formatTime(remaining)));
        bar.name(title);
        bar.color(color);
        bar.overlay(overlay);
        float progress = total <= 0 ? 0f : Math.max(0f, Math.min(1f, remaining / (float) total));
        bar.progress(progress);
    }

    private BossBar.Color colorByTime(ConfigurationSection c, int remaining) {
        List<ConfigurationSection> rules = new ArrayList<>();
        List<?> raw = c.getMapList("colors");
        for (Object o : raw) {
            if (o instanceof java.util.Map<?, ?> m) {
                org.bukkit.configuration.MemoryConfiguration mc = new org.bukkit.configuration.MemoryConfiguration();
                for (java.util.Map.Entry<?, ?> e : m.entrySet()) {
                    mc.set(String.valueOf(e.getKey()), e.getValue());
                }
                rules.add(mc);
            }
        }
        rules.sort(Comparator.comparingInt((ConfigurationSection s) -> s.getInt("above-seconds")).reversed());
        for (ConfigurationSection rule : rules) {
            if (remaining > rule.getInt("above-seconds")) {
                return parseColor(rule.getString("color"), BossBar.Color.GREEN);
            }
        }
        return BossBar.Color.YELLOW;
    }

    private static BossBar.Color parseColor(String name, BossBar.Color fallback) {
        if (name == null) {
            return fallback;
        }
        try {
            return BossBar.Color.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private static BossBar.Overlay parseOverlay(String name, BossBar.Overlay fallback) {
        if (name == null) {
            return fallback;
        }
        try {
            return BossBar.Overlay.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }
}
