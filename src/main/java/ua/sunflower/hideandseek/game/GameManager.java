package ua.sunflower.hideandseek.game;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.snapshot.PlayerSnapshot;
import ua.sunflower.hideandseek.stats.Achievement;
import ua.sunflower.hideandseek.stats.RoundResult;
import ua.sunflower.hideandseek.util.Fx;
import ua.sunflower.hideandseek.util.Text;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Керує єдиною активною сесією: вступ/вихід, запуск і зупинка, відновлення гравців. */
public final class GameManager {

    private final SunflowerHideAndSeek plugin;
    private volatile GameSession session;
    private boolean internalTeleport;

    public GameManager(SunflowerHideAndSeek plugin) {
        this.plugin = plugin;
    }

    public GameSession session() {
        return session;
    }

    /** Сесія, у якій гравець зараз бере участь (активний), або null. */
    public GameSession sessionOf(Player p) {
        GameSession s = session;
        return s != null && s.isActive(p.getUniqueId()) ? s : null;
    }

    /** Сесія, у якій гравець бере участь у запущеній грі (етапи HIDING/SEEKING), або null. */
    public GameSession runningSessionOf(Player p) {
        GameSession s = sessionOf(p);
        return s != null && s.phase().isRunning() ? s : null;
    }

    void clearSession(GameSession s) {
        if (session == s) {
            session = null;
        }
    }

    // ------------------------------------------------------------------ телепортація

    /** Телепорт, який плагін дозволяє (інші телепорти учасників під час гри блокуються). */
    public void teleport(Player p, Location loc) {
        if (loc == null) {
            return;
        }
        internalTeleport = true;
        try {
            p.teleport(loc);
        } finally {
            internalTeleport = false;
        }
    }

    public boolean isInternalTeleport() {
        return internalTeleport;
    }

    // ------------------------------------------------------------------ команди гравця

    public void join(Player p) {
        GameSession s = session;
        if (s != null && s.isParticipant(p.getUniqueId())) {
            plugin.messages().send(p, "join.already");
            return;
        }
        if (s == null) {
            if (!plugin.arena().isReady()) {
                plugin.messages().send(p, "join.arena-not-ready");
                return;
            }
            s = new GameSession(plugin, this);
            session = s;
        }
        int max = plugin.getConfig().getInt("game.max-players", 30);
        if (s.phase() == Phase.WAITING) {
            if (max > 0 && s.waitingCount() >= max) {
                plugin.messages().send(p, "join.full");
                return;
            }
            if (!s.addWaiting(p)) {
                plugin.messages().send(p, "join.already");
                return;
            }
            plugin.messages().send(p, "join.success", "players", String.valueOf(s.waitingCount()),
                    "min", String.valueOf(plugin.getConfig().getInt("game.min-players", 3)));
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (!other.equals(p) && s.isParticipant(other.getUniqueId())) {
                    plugin.messages().send(other, "join.broadcast", "player", p.getName(),
                            "players", String.valueOf(s.waitingCount()));
                }
            }
            return;
        }
        if (s.phase().isRunning() && plugin.getConfig().getBoolean("game.allow-late-join", false)) {
            if (max > 0 && s.memberCount() >= max) {
                plugin.messages().send(p, "join.full");
                return;
            }
            s.addLate(p);
            return;
        }
        plugin.messages().send(p, "join.game-running");
    }

    public void leave(Player p) {
        GameSession s = session;
        if (s == null || !s.isActive(p.getUniqueId())) {
            plugin.messages().send(p, "leave.not-in-game");
            return;
        }
        boolean waiting = s.phase() == Phase.WAITING;
        s.leave(p);
        plugin.messages().send(p, "leave.success");
        if (waiting) {
            GameSession now = session;
            if (now != null) {
                for (Player other : Bukkit.getOnlinePlayers()) {
                    if (now.isParticipant(other.getUniqueId())) {
                        plugin.messages().send(other, "leave.broadcast", "player", p.getName(),
                                "players", String.valueOf(now.waitingCount()));
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ команди адміністратора

    public void start(CommandSender sender) {
        GameSession s = session;
        if (s == null) {
            plugin.messages().send(sender, "start.no-session");
            return;
        }
        if (s.phase() != Phase.WAITING) {
            plugin.messages().send(sender, "start.already-running");
            return;
        }
        if (!plugin.arena().isReady()) {
            plugin.messages().send(sender, "start.arena-not-ready");
            return;
        }
        int min = Math.max(2, plugin.getConfig().getInt("game.min-players", 3));
        if (s.waitingCount() < min) {
            plugin.messages().send(sender, "start.not-enough", "min", String.valueOf(min),
                    "players", String.valueOf(s.waitingCount()));
            return;
        }
        if (!s.begin()) {
            plugin.messages().send(sender, "start.not-enough", "min", String.valueOf(min),
                    "players", String.valueOf(s.waitingCount()));
            return;
        }
        plugin.messages().send(sender, "start.success");
    }

    public void stop(CommandSender sender) {
        GameSession s = session;
        if (s == null) {
            plugin.messages().send(sender, "stop.no-game");
            return;
        }
        if (s.phase() == Phase.WAITING) {
            // розпустити лобі
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (s.isParticipant(p.getUniqueId())) {
                    plugin.messages().send(p, "stop.lobby-closed");
                }
            }
            clearSession(s);
        } else {
            s.end(GameSession.EndReason.ADMIN);
        }
        plugin.messages().send(sender, "stop.success");
    }

    /** /hs seeker &lt;player&gt;: до старту призначає першого шукача, під час гри перетворює хованця на шукача. */
    public void assignSeeker(CommandSender sender, Player target) {
        GameSession s = session;
        if (s == null || !s.isActive(target.getUniqueId())) {
            plugin.messages().send(sender, "seeker.not-in-game", "player", target.getName());
            return;
        }
        if (s.phase() == Phase.WAITING) {
            s.setForcedSeeker(target.getUniqueId());
            plugin.messages().send(sender, "seeker.set", "player", target.getName());
            return;
        }
        if (!s.phase().isRunning()) {
            plugin.messages().send(sender, "seeker.not-now");
            return;
        }
        if (s.forceConvert(target)) {
            plugin.messages().send(sender, "seeker.converted", "player", target.getName());
        } else {
            plugin.messages().send(sender, "seeker.not-hider", "player", target.getName());
        }
    }

    // ------------------------------------------------------------------ події Bukkit

    public void handleQuit(Player p) {
        GameSession s = session;
        if (s != null) {
            s.handleQuit(p);
        }
    }

    /** Після входу: повернути в гру (якщо встигли) або відновити стан із файлу знімка. */
    public void handleJoin(Player p) {
        UUID id = p.getUniqueId();
        GameSession s = session;
        if (s != null && s.tryRejoin(p)) {
            return;
        }
        if (plugin.snapshots().hasPending(id) && (s == null || !s.isActive(id))) {
            restoreFromDisk(p);
        }
    }

    private void restoreFromDisk(Player p) {
        UUID id = p.getUniqueId();
        plugin.snapshots().readAsync(id).thenAccept(yaml -> {
            try {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!p.isOnline()) {
                        return;
                    }
                    GameSession s = session;
                    if (s != null && s.isActive(id)) {
                        return; // гравець тим часом повернувся в гру
                    }
                    if (yaml == null) {
                        plugin.snapshots().deleteAsync(id);
                        return;
                    }
                    PlayerSnapshot snap = PlayerSnapshot.fromYaml(id, yaml);
                    if (snap == null) {
                        plugin.getLogger().warning("Пошкоджений знімок гравця " + p.getName() + " — файл залишено для ручної перевірки.");
                        return;
                    }
                    snap.restore(p);
                    teleport(p, snap.returnLocation());
                    plugin.snapshots().deleteAsync(id);
                    plugin.messages().send(p, "game.state-restored");
                });
            } catch (IllegalStateException ex) {
                // плагін вимикається — знімок залишиться на диску
            }
        });
    }

    /** Після перезавантаження плагіна: відновити онлайн-гравців, які лишились зі знімками. */
    public void restoreLeftovers() {
        for (UUID id : plugin.snapshots().pendingIds()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                restoreFromDisk(p);
            }
        }
    }

    public void shutdown() {
        GameSession s = session;
        if (s != null) {
            s.end(GameSession.EndReason.SHUTDOWN);
            session = null;
        }
    }

    // ------------------------------------------------------------------ статистика та досягнення

    void submitResults(List<RoundResult> results) {
        plugin.stats().submitRound(results).thenAccept(map -> {
            if (map.isEmpty()) {
                return;
            }
            try {
                Bukkit.getScheduler().runTask(plugin, () -> announceAchievements(map));
            } catch (IllegalStateException ex) {
                // плагін уже вимкнений
            }
        });
    }

    private void announceAchievements(Map<UUID, List<Achievement>> map) {
        for (Map.Entry<UUID, List<Achievement>> entry : map.entrySet()) {
            Player p = Bukkit.getPlayer(entry.getKey());
            for (Achievement a : entry.getValue()) {
                ConfigurationSection cfg = plugin.getConfig().getConfigurationSection("achievements." + a.id());
                String name = cfg == null ? a.id() : cfg.getString("name", a.id());
                String desc = cfg == null ? "" : cfg.getString("description", "");
                if (p != null) {
                    plugin.messages().send(p, "achievement.unlocked", "name", name, "description", desc);
                    Fx.sound(p, plugin.getConfig().getString("sounds.achievement", ""));
                    if (cfg != null) {
                        for (String cmd : cfg.getStringList("commands")) {
                            String c = Text.apply(cmd, "player", p.getName(), "uuid", p.getUniqueId().toString());
                            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.startsWith("/") ? c.substring(1) : c);
                        }
                    }
                }
            }
        }
    }
}
