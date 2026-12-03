package ua.sunflower.hideandseek.game;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.ability.Hints;
import ua.sunflower.hideandseek.util.Fx;
import ua.sunflower.hideandseek.util.Text;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Система напруження: етапи вмикаються, коли кількість хованців падає до порогу
 * (tension.stages.&lt;id&gt;.hiders-at-most). Усі пороги, повідомлення, звуки та підказки — у config.yml.
 */
public final class TensionManager {

    private final SunflowerHideAndSeek plugin;
    private final GameSession session;
    private final Set<String> triggered = new HashSet<>();
    private final Random random = new Random();
    private int seconds;
    private boolean finalHunt;

    public TensionManager(SunflowerHideAndSeek plugin, GameSession session) {
        this.plugin = plugin;
        this.session = session;
    }

    public boolean isFinalHunt() {
        return finalHunt;
    }

    private ConfigurationSection stages() {
        return plugin.getConfig().getConfigurationSection("tension.stages");
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("tension.enabled", true);
    }

    /** Викликати після кожної зміни кількості хованців. */
    public void onHidersChanged() {
        if (!enabled() || session.phase() != Phase.SEEKING) {
            return;
        }
        ConfigurationSection stages = stages();
        if (stages == null) {
            return;
        }
        int hiders = session.count(Role.HIDER);
        int initial = session.initialHiders();
        for (String id : stages.getKeys(false)) {
            ConfigurationSection st = stages.getConfigurationSection(id);
            if (st == null || triggered.contains(id)) {
                continue;
            }
            int threshold = st.getInt("hiders-at-most", 0);
            // етап не вмикається одразу на старті, якщо гравців від початку замало
            if (hiders >= 1 && hiders <= threshold && initial > threshold) {
                trigger(id, st);
            }
        }
    }

    private void trigger(String id, ConfigurationSection st) {
        triggered.add(id);
        if (st.getBoolean("final-hunt", false)) {
            finalHunt = true;
        }
        List<Player> players = session.onlinePlayers();
        String message = st.getString("message");
        if (message != null && !message.isEmpty()) {
            Component c = Text.parse(plugin.getConfig().getString("messages.prefix", "") + message);
            for (Player p : players) {
                p.sendMessage(c);
            }
        }
        String title = st.getString("title");
        if (title != null && !title.isEmpty()) {
            Title t = Title.title(Text.parse(title), Text.parse(st.getString("subtitle", "")),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(2), Duration.ofMillis(600)));
            for (Player p : players) {
                if (plugin.integrations().isBedrock(p)
                        && plugin.getConfig().getBoolean("integrations.bedrock.titles-as-actionbar", true)) {
                    p.sendActionBar(Text.parse(title));
                } else {
                    p.showTitle(t);
                }
            }
        }
        Fx.sound(players, st.getString("sound", ""));
        session.refreshBossBar();
    }

    /** Щосекунди: звукові цикли та підказки активних етапів. */
    public void tickSecond() {
        if (!enabled() || triggered.isEmpty() || session.phase() != Phase.SEEKING) {
            return;
        }
        seconds++;
        ConfigurationSection stages = stages();
        if (stages == null) {
            return;
        }
        int hiders = session.count(Role.HIDER);
        for (String id : triggered) {
            ConfigurationSection st = stages.getConfigurationSection(id);
            if (st == null || hiders > st.getInt("hiders-at-most", 0) || hiders < 1) {
                continue;
            }
            ConfigurationSection loop = st.getConfigurationSection("loop-sound");
            if (loop != null && loop.getBoolean("enabled", false)) {
                int interval = Math.max(1, loop.getInt("interval-seconds", 8));
                if (seconds % interval == 0) {
                    Fx.sound(session.onlinePlayers(), loop.getString("sound", ""));
                }
            }
            ConfigurationSection hint = st.getConfigurationSection("hint");
            if (hint != null && hint.getBoolean("enabled", false)) {
                int interval = Math.max(1, hint.getInt("interval-seconds", 20));
                if (seconds % interval == 0) {
                    sendHints(hint);
                }
            }
        }
    }

    private void sendHints(ConfigurationSection hint) {
        List<String> modes = hint.getStringList("modes");
        if (modes.isEmpty()) {
            modes = List.of("DIRECTION");
        }
        boolean direction = modes.stream().anyMatch(m -> m.equalsIgnoreCase("DIRECTION"));
        boolean particles = modes.stream().anyMatch(m -> m.equalsIgnoreCase("PARTICLES"));
        List<Player> hiders = session.onlineOf(Role.HIDER);
        if (hiders.isEmpty()) {
            return;
        }
        for (Player seeker : session.onlineOf(Role.SEEKER)) {
            Player nearest = null;
            double best = Double.MAX_VALUE;
            for (Player h : hiders) {
                if (!h.getWorld().equals(seeker.getWorld()) || session.abilities().isInvisible(h.getUniqueId())) {
                    continue;
                }
                double d = h.getLocation().distanceSquared(seeker.getLocation());
                if (d < best) {
                    best = d;
                    nearest = h;
                }
            }
            if (nearest == null) {
                continue;
            }
            double dist = Math.sqrt(best);
            if (direction) {
                seeker.sendActionBar(plugin.messages().component("tension.direction-hint",
                        "arrow", Hints.arrow(seeker, nearest.getLocation()),
                        "distance", Hints.distanceWord(plugin, dist)));
            }
            if (particles) {
                double jitter = hint.getDouble("approximate-offset", 3.0);
                Location l = nearest.getLocation().add(
                        (random.nextDouble() * 2 - 1) * jitter, 1.0, (random.nextDouble() * 2 - 1) * jitter);
                Fx.particle(seeker, hint.getString("particle", "END_ROD"), l, hint.getInt("particle-count", 10), 0.3, 0.5, 0.3);
            }
        }
    }
}
