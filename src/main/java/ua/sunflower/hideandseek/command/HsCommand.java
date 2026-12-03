package ua.sunflower.hideandseek.command;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.game.GameSession;
import ua.sunflower.hideandseek.game.Phase;
import ua.sunflower.hideandseek.game.Role;
import ua.sunflower.hideandseek.stats.PlayerStats;
import ua.sunflower.hideandseek.util.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Команда /hs та її підкоманди. */
public final class HsCommand implements CommandExecutor, TabCompleter {

    private static final List<String> PLAYER_SUBS = List.of("help", "join", "leave", "status", "stats");
    private static final List<String> ADMIN_SUBS = List.of("start", "stop", "seeker", "reload",
            "setspawn", "setseeker", "sethider", "setarena", "addbonus", "clearbonus");

    private final SunflowerHideAndSeek plugin;

    public HsCommand(SunflowerHideAndSeek plugin) {
        this.plugin = plugin;
    }

    private boolean has(CommandSender s, String perm) {
        return s.hasPermission(perm) || s.hasPermission("hideandseek.admin");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            plugin.messages().sendLines(sender, "help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "join" -> {
                if (!(sender instanceof Player p)) {
                    plugin.messages().send(sender, "player-only");
                    return true;
                }
                if (!has(p, "hideandseek.play")) {
                    plugin.messages().send(p, "no-permission");
                    return true;
                }
                plugin.games().join(p);
            }
            case "leave" -> {
                if (!(sender instanceof Player p)) {
                    plugin.messages().send(sender, "player-only");
                    return true;
                }
                plugin.games().leave(p);
            }
            case "status" -> {
                if (!has(sender, "hideandseek.play")) {
                    plugin.messages().send(sender, "no-permission");
                    return true;
                }
                status(sender);
            }
            case "stats" -> {
                if (!has(sender, "hideandseek.play")) {
                    plugin.messages().send(sender, "no-permission");
                    return true;
                }
                stats(sender, args);
            }
            case "start" -> {
                if (!has(sender, "hideandseek.admin.start")) {
                    plugin.messages().send(sender, "no-permission");
                    return true;
                }
                plugin.games().start(sender);
            }
            case "stop" -> {
                if (!has(sender, "hideandseek.admin.stop")) {
                    plugin.messages().send(sender, "no-permission");
                    return true;
                }
                plugin.games().stop(sender);
            }
            case "seeker" -> {
                if (!has(sender, "hideandseek.admin.seeker")) {
                    plugin.messages().send(sender, "no-permission");
                    return true;
                }
                if (args.length < 2) {
                    plugin.messages().send(sender, "seeker.usage");
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    plugin.messages().send(sender, "player-not-found", "player", args[1]);
                    return true;
                }
                plugin.games().assignSeeker(sender, target);
            }
            case "reload" -> {
                if (!has(sender, "hideandseek.admin.reload")) {
                    plugin.messages().send(sender, "no-permission");
                    return true;
                }
                plugin.reloadAll();
                plugin.messages().send(sender, "reload.success");
            }
            case "setspawn", "setseeker", "sethider", "setarena", "addbonus", "clearbonus" -> setup(sender, sub, args);
            default -> plugin.messages().send(sender, "unknown-command");
        }
        return true;
    }

    // ------------------------------------------------------------------ status / stats

    private void status(CommandSender sender) {
        GameSession s = plugin.games().session();
        if (s == null) {
            plugin.messages().send(sender, "status.none");
            return;
        }
        String phase = plugin.getConfig().getString("messages.phase-names." + s.phase().name().toLowerCase(Locale.ROOT),
                s.phase().name());
        int hiders = s.phase() == Phase.WAITING ? 0 : s.count(Role.HIDER);
        int seekers = s.phase() == Phase.WAITING ? 0 : s.count(Role.SEEKER);
        plugin.messages().sendLines(sender, "status.lines",
                "phase", phase,
                "players", String.valueOf(s.memberCount()),
                "hiders", String.valueOf(hiders),
                "seekers", String.valueOf(seekers),
                "time", Text.formatTime(s.remainingSeconds()),
                "min", String.valueOf(plugin.getConfig().getInt("game.min-players", 3)));
    }

    private void stats(CommandSender sender, String[] args) {
        if (!plugin.stats().isAvailable()) {
            plugin.messages().send(sender, "stats.unavailable");
            return;
        }
        String name;
        if (args.length >= 2) {
            name = args[1];
        } else if (sender instanceof Player p) {
            name = p.getName();
        } else {
            plugin.messages().send(sender, "player-only");
            return;
        }
        Player online = Bukkit.getPlayerExact(name);
        plugin.stats().load(online == null ? null : online.getUniqueId(), name).thenAccept(st ->
                Bukkit.getScheduler().runTask(plugin, () -> showStats(sender, name, st)));
    }

    private void showStats(CommandSender sender, String name, PlayerStats st) {
        if (st == null) {
            plugin.messages().send(sender, "stats.no-data", "player", name);
            return;
        }
        List<String> names = new ArrayList<>();
        for (String id : st.achievements()) {
            names.add(plugin.getConfig().getString("achievements." + id + ".name", id));
        }
        plugin.messages().sendLines(sender, "stats.lines",
                "player", st.name(),
                "rounds", String.valueOf(st.roundsPlayed()),
                "seeker_wins", String.valueOf(st.seekerWins()),
                "hider_wins", String.valueOf(st.hiderWins()),
                "found", String.valueOf(st.playersFound()),
                "longest", Text.formatTime(st.longestSurvival()),
                "hides", String.valueOf(st.successfulHides()),
                "achievements", names.isEmpty() ? "—" : String.join(", ", names));
    }

    // ------------------------------------------------------------------ налаштування арени

    private void setup(CommandSender sender, String sub, String[] args) {
        if (!has(sender, "hideandseek.admin.setup")) {
            plugin.messages().send(sender, "no-permission");
            return;
        }
        if (!(sender instanceof Player p)) {
            plugin.messages().send(sender, "player-only");
            return;
        }
        var arena = plugin.arena();
        switch (sub) {
            case "setspawn" -> {
                arena.setSpawn(p.getLocation());
                plugin.messages().send(p, "setup.spawn-set");
            }
            case "setseeker" -> {
                arena.setSeekerSpawn(p.getLocation());
                plugin.messages().send(p, "setup.seeker-spawn-set");
            }
            case "sethider" -> {
                arena.setHiderSpawn(p.getLocation());
                plugin.messages().send(p, "setup.hider-spawn-set");
            }
            case "addbonus" -> {
                arena.addBonusPoint(p.getLocation());
                plugin.messages().send(p, "setup.bonus-added", "count", String.valueOf(arena.bonusPoints().size()));
            }
            case "clearbonus" -> {
                arena.clearBonusPoints();
                plugin.messages().send(p, "setup.bonus-cleared");
            }
            case "setarena" -> setArena(p, args);
            default -> {
            }
        }
    }

    private void setArena(Player p, String[] args) {
        var arena = plugin.arena();
        String mode = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "info";
        switch (mode) {
            case "pos1" -> {
                arena.setPos1(p.getLocation());
                plugin.messages().send(p, "setup.arena-pos1");
                applyCorners(p);
            }
            case "pos2" -> {
                arena.setPos2(p.getLocation());
                plugin.messages().send(p, "setup.arena-pos2");
                applyCorners(p);
            }
            case "radius" -> {
                if (args.length < 3) {
                    plugin.messages().send(p, "setup.arena-usage");
                    return;
                }
                int r;
                try {
                    r = Integer.parseInt(args[2]);
                } catch (NumberFormatException ex) {
                    plugin.messages().send(p, "setup.arena-usage");
                    return;
                }
                if (r < 5 || r > 2000) {
                    plugin.messages().send(p, "setup.arena-radius-range");
                    return;
                }
                arena.setRadius(p.getLocation(), r);
                plugin.messages().send(p, "setup.arena-set", "bounds", arena.describeBounds());
            }
            case "clear" -> {
                arena.clearBounds();
                plugin.messages().send(p, "setup.arena-cleared");
            }
            case "info" -> plugin.messages().send(p, "setup.arena-info", "bounds", arena.describeBounds(),
                    "bonus", String.valueOf(arena.bonusPoints().size()));
            default -> plugin.messages().send(p, "setup.arena-usage");
        }
    }

    private void applyCorners(Player p) {
        var arena = plugin.arena();
        if (arena.hasPendingCorners()) {
            if (arena.applyPendingCorners()) {
                plugin.messages().send(p, "setup.arena-set", "bounds", arena.describeBounds());
            } else {
                plugin.messages().send(p, "setup.arena-different-worlds");
            }
        }
    }

    // ------------------------------------------------------------------ автодоповнення

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : PLAYER_SUBS) {
                out.add(s);
            }
            if (has(sender, "hideandseek.admin.start") || has(sender, "hideandseek.admin.setup")) {
                out.addAll(ADMIN_SUBS);
            }
            return filter(out, args[0]);
        }
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("seeker") || sub.equals("stats")) {
                for (Player p : Bukkit.getOnlinePlayers()) {
                    out.add(p.getName());
                }
            } else if (sub.equals("setarena")) {
                out.addAll(List.of("pos1", "pos2", "radius", "clear", "info"));
            }
            return filter(out, args[1]);
        }
        return out;
    }

    private static List<String> filter(List<String> options, String prefix) {
        String p = prefix.toLowerCase(Locale.ROOT);
        List<String> res = new ArrayList<>();
        for (String o : options) {
            if (o.toLowerCase(Locale.ROOT).startsWith(p)) {
                res.add(o);
            }
        }
        return res;
    }
}
