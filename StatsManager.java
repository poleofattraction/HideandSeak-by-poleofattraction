package ua.sunflower.hideandseek.stats;

import ua.sunflower.hideandseek.SunflowerHideAndSeek;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Статистика та досягнення в SQLite (файл plugins/SunflowerHideAndSeek/stats.db). Усе виконується поза головним потоком. */
public final class StatsManager {

    private final SunflowerHideAndSeek plugin;
    private final ExecutorService db = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HideAndSeek-SQLite");
        t.setDaemon(true);
        return t;
    });
    private boolean available;
    private String url;

    public StatsManager(SunflowerHideAndSeek plugin) {
        this.plugin = plugin;
    }

    public void init() {
        if (!plugin.getConfig().getBoolean("stats.enabled", true)) {
            plugin.getLogger().info("Статистика вимкнена в config.yml.");
            return;
        }
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException ex) {
            plugin.getLogger().warning("Драйвер SQLite (org.sqlite.JDBC) не знайдено — статистика та досягнення вимкнені.");
            return;
        }
        if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
            plugin.getLogger().warning("Не вдалося створити теку плагіна.");
        }
        File file = new File(plugin.getDataFolder(), plugin.getConfig().getString("stats.file", "stats.db"));
        url = "jdbc:sqlite:" + file.getAbsolutePath();
        available = true;
        db.execute(() -> {
            try (Connection c = connect(); Statement st = c.createStatement()) {
                st.executeUpdate("CREATE TABLE IF NOT EXISTS hs_stats ("
                        + "uuid TEXT PRIMARY KEY, name TEXT NOT NULL,"
                        + "rounds_played INTEGER NOT NULL DEFAULT 0,"
                        + "seeker_wins INTEGER NOT NULL DEFAULT 0,"
                        + "hider_wins INTEGER NOT NULL DEFAULT 0,"
                        + "players_found INTEGER NOT NULL DEFAULT 0,"
                        + "longest_survival INTEGER NOT NULL DEFAULT 0,"
                        + "successful_hides INTEGER NOT NULL DEFAULT 0)");
                st.executeUpdate("CREATE TABLE IF NOT EXISTS hs_achievements ("
                        + "uuid TEXT NOT NULL, achievement TEXT NOT NULL, unlocked_at INTEGER NOT NULL,"
                        + "PRIMARY KEY (uuid, achievement))");
            } catch (SQLException ex) {
                plugin.getLogger().warning("Помилка ініціалізації SQLite: " + ex.getMessage());
                available = false;
            }
        });
    }

    public boolean isAvailable() {
        return available;
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url);
    }

    /** Записує результати раунду; повертає нові досягнення по гравцях. */
    public CompletableFuture<Map<UUID, List<Achievement>>> submitRound(List<RoundResult> results) {
        if (!available || results.isEmpty()) {
            return CompletableFuture.completedFuture(Map.of());
        }
        boolean achievementsEnabled = plugin.getConfig().getBoolean("achievements.enabled", true);
        int elusiveNeeded = plugin.getConfig().getInt("achievements.elusive.required-hides", 5);
        int hunterNeeded = plugin.getConfig().getInt("achievements.hunter.required-found", 5);
        return CompletableFuture.supplyAsync(() -> {
            Map<UUID, List<Achievement>> unlocked = new HashMap<>();
            try (Connection c = connect()) {
                c.setAutoCommit(false);
                for (RoundResult r : results) {
                    upsert(c, r);
                    if (!achievementsEnabled) {
                        continue;
                    }
                    Set<String> have = loadAchievementIds(c, r.uuid());
                    int hides = 0;
                    try (PreparedStatement ps = c.prepareStatement("SELECT successful_hides FROM hs_stats WHERE uuid = ?")) {
                        ps.setString(1, r.uuid().toString());
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                hides = rs.getInt(1);
                            }
                        }
                    }
                    List<Achievement> fresh = new ArrayList<>();
                    if (r.survivedRound()) {
                        addIfNew(fresh, have, Achievement.MASTER_OF_DISGUISE);
                    }
                    if (hides >= elusiveNeeded) {
                        addIfNew(fresh, have, Achievement.ELUSIVE);
                    }
                    if (r.playersFound() >= hunterNeeded) {
                        addIfNew(fresh, have, Achievement.HUNTER);
                    }
                    if (r.wasLastHider()) {
                        addIfNew(fresh, have, Achievement.LAST_WITNESS);
                    }
                    if (r.foundAllHiders()) {
                        addIfNew(fresh, have, Achievement.RUTHLESS);
                    }
                    for (Achievement a : fresh) {
                        try (PreparedStatement ps = c.prepareStatement(
                                "INSERT OR IGNORE INTO hs_achievements (uuid, achievement, unlocked_at) VALUES (?, ?, ?)")) {
                            ps.setString(1, r.uuid().toString());
                            ps.setString(2, a.id());
                            ps.setLong(3, System.currentTimeMillis() / 1000L);
                            ps.executeUpdate();
                        }
                    }
                    if (!fresh.isEmpty()) {
                        unlocked.put(r.uuid(), fresh);
                    }
                }
                c.commit();
            } catch (SQLException ex) {
                plugin.getLogger().warning("Не вдалося записати статистику раунду: " + ex.getMessage());
            }
            return unlocked;
        }, db);
    }

    private static void addIfNew(List<Achievement> fresh, Set<String> have, Achievement a) {
        if (!have.contains(a.id())) {
            fresh.add(a);
        }
    }

    private void upsert(Connection c, RoundResult r) throws SQLException {
        String sql = "INSERT INTO hs_stats (uuid, name, rounds_played, seeker_wins, hider_wins, players_found,"
                + " longest_survival, successful_hides) VALUES (?, ?, 1, ?, ?, ?, ?, ?)"
                + " ON CONFLICT(uuid) DO UPDATE SET name = excluded.name,"
                + " rounds_played = rounds_played + 1,"
                + " seeker_wins = seeker_wins + excluded.seeker_wins,"
                + " hider_wins = hider_wins + excluded.hider_wins,"
                + " players_found = players_found + excluded.players_found,"
                + " longest_survival = MAX(longest_survival, excluded.longest_survival),"
                + " successful_hides = successful_hides + excluded.successful_hides";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, r.uuid().toString());
            ps.setString(2, r.name());
            ps.setInt(3, r.wonAsSeeker() ? 1 : 0);
            ps.setInt(4, r.wonAsHider() ? 1 : 0);
            ps.setInt(5, r.playersFound());
            ps.setInt(6, r.survivalSeconds());
            ps.setInt(7, r.survivedRound() ? 1 : 0);
            ps.executeUpdate();
        }
    }

    private Set<String> loadAchievementIds(Connection c, UUID uuid) throws SQLException {
        Set<String> out = new HashSet<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT achievement FROM hs_achievements WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    /** Завантажує статистику за UUID або (якщо uuid == null) за ім'ям. Результат null — немає даних. */
    public CompletableFuture<PlayerStats> load(UUID uuid, String name) {
        if (!available) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = connect()) {
                String sql = uuid != null
                        ? "SELECT * FROM hs_stats WHERE uuid = ?"
                        : "SELECT * FROM hs_stats WHERE lower(name) = lower(?)";
                try (PreparedStatement ps = c.prepareStatement(sql)) {
                    ps.setString(1, uuid != null ? uuid.toString() : name);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            return null;
                        }
                        UUID id = UUID.fromString(rs.getString("uuid"));
                        List<String> ach = new ArrayList<>(loadAchievementIds(c, id));
                        return new PlayerStats(id, rs.getString("name"), rs.getInt("rounds_played"),
                                rs.getInt("seeker_wins"), rs.getInt("hider_wins"), rs.getInt("players_found"),
                                rs.getInt("longest_survival"), rs.getInt("successful_hides"), ach);
                    }
                }
            } catch (SQLException ex) {
                plugin.getLogger().warning("Не вдалося прочитати статистику: " + ex.getMessage());
                return null;
            }
        }, db);
    }

    public void shutdown() {
        db.shutdown();
        try {
            if (!db.awaitTermination(5, TimeUnit.SECONDS)) {
                db.shutdownNow();
            }
        } catch (InterruptedException ex) {
            db.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
