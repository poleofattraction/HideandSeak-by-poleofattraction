package ua.sunflower.hideandseek.game;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.ability.AbilityManager;
import ua.sunflower.hideandseek.bonus.BonusManager;
import ua.sunflower.hideandseek.snapshot.PlayerSnapshot;
import ua.sunflower.hideandseek.stats.RoundResult;
import ua.sunflower.hideandseek.util.Fx;
import ua.sunflower.hideandseek.util.Text;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Одна ігрова сесія: збір гравців, ролі, фази, таймер, перехід хованців у шукачі, завершення раунду.
 * На всю сесію працює лише одна повторювана задача планувальника (крок 0,5 с).
 */
public final class GameSession {

    public enum EndReason { TIME, ALL_FOUND, ADMIN, ABORT, SHUTDOWN }

    private enum State { ACTIVE, DISCONNECTED, LEFT }

    private static final class PlayerData {
        final UUID uuid;
        String name;
        volatile Role role = Role.HIDER;
        volatile State state = State.ACTIVE;
        int found;
        int foundAtSec = -1;
        boolean initialSeeker;
        boolean wasLastHider;
        long disconnectedAt;
        Location lastSafe;
        PlayerSnapshot snapshot;

        PlayerData(Player p) {
            this.uuid = p.getUniqueId();
            this.name = p.getName();
        }
    }

    private final SunflowerHideAndSeek plugin;
    private final GameManager manager;
    private final Random random = new Random();
    private final Map<UUID, PlayerData> data = new ConcurrentHashMap<>();

    private final BossBarController bossBar;
    private final TensionManager tension;
    private final AbilityManager abilities;
    private final BonusManager bonuses;

    private volatile Phase phase = Phase.WAITING;
    private UUID forcedSeeker;
    private int initialHiders;
    private int tickCounter;
    private int hideRemaining;
    private int roundRemaining;
    private int endRemaining;
    private int seekElapsed;
    private BukkitTask loopTask;
    private EndReason endReason;
    private Role winnerRole;
    private boolean finished;

    public GameSession(SunflowerHideAndSeek plugin, GameManager manager) {
        this.plugin = plugin;
        this.manager = manager;
        this.bossBar = new BossBarController(plugin);
        this.tension = new TensionManager(plugin, this);
        this.abilities = new AbilityManager(plugin, this);
        this.bonuses = new BonusManager(plugin, this);
    }

    // ================================================================== доступ

    public Phase phase() {
        return phase;
    }

    public AbilityManager abilities() {
        return abilities;
    }

    public BonusManager bonuses() {
        return bonuses;
    }

    public int initialHiders() {
        return initialHiders;
    }

    public EndReason endReason() {
        return endReason;
    }

    /** Роль активного учасника або null. Потокобезпечно (читається з події UnlimitedNameTags). */
    public Role roleOf(UUID id) {
        PlayerData d = data.get(id);
        return d != null && d.state == State.ACTIVE ? d.role : null;
    }

    /** Учасник сесії, включно з тим, хто тимчасово відключився. */
    public boolean isParticipant(UUID id) {
        PlayerData d = data.get(id);
        return d != null && d.state != State.LEFT;
    }

    public boolean isActive(UUID id) {
        return roleOf(id) != null;
    }

    /** Шукач, який зараз стоїть нерухомо на етапі підготовки. */
    public boolean isFrozen(UUID id) {
        return phase == Phase.HIDING && roleOf(id) == Role.SEEKER
                && plugin.getConfig().getBoolean("game.freeze-seekers-while-hiding", true);
    }

    public List<Player> onlinePlayers() {
        List<Player> out = new ArrayList<>();
        for (PlayerData d : data.values()) {
            if (d.state == State.ACTIVE) {
                Player p = Bukkit.getPlayer(d.uuid);
                if (p != null && p.isOnline()) {
                    out.add(p);
                }
            }
        }
        return out;
    }

    public List<Player> onlineOf(Role role) {
        List<Player> out = new ArrayList<>();
        for (PlayerData d : data.values()) {
            if (d.state == State.ACTIVE && d.role == role) {
                Player p = Bukkit.getPlayer(d.uuid);
                if (p != null && p.isOnline()) {
                    out.add(p);
                }
            }
        }
        return out;
    }

    /** Кількість гравців ролі (активні та ті, що тимчасово відключилися). */
    public int count(Role role) {
        int n = 0;
        for (PlayerData d : data.values()) {
            if (d.state != State.LEFT && d.role == role) {
                n++;
            }
        }
        return n;
    }

    public int memberCount() {
        int n = 0;
        for (PlayerData d : data.values()) {
            if (d.state != State.LEFT) {
                n++;
            }
        }
        return n;
    }

    public int remainingSeconds() {
        return switch (phase) {
            case HIDING -> hideRemaining;
            case SEEKING -> roundRemaining;
            case ENDING -> endRemaining;
            default -> 0;
        };
    }

    // ================================================================== повідомлення

    private void broadcast(String path, String... kv) {
        plugin.messages().sendTo(onlinePlayers(), path, kv);
    }

    private void showTitle(Player p, String key, String... kv) {
        String title = plugin.getConfig().getString("messages.titles." + key + ".title", "");
        String sub = plugin.getConfig().getString("messages.titles." + key + ".subtitle", "");
        if (title.isEmpty() && sub.isEmpty()) {
            return;
        }
        Component t = Text.parse(Text.apply(title, kv));
        Component s = Text.parse(Text.apply(sub, kv));
        if (plugin.integrations().isBedrock(p)
                && plugin.getConfig().getBoolean("integrations.bedrock.titles-as-actionbar", true)) {
            p.sendActionBar(sub.isEmpty() ? t : t.append(Component.text(" ")).append(s));
            return;
        }
        p.showTitle(Title.title(t, s, Title.Times.times(Duration.ofMillis(400), Duration.ofSeconds(3), Duration.ofMillis(700))));
    }

    private String names(Collection<String> list) {
        int max = 10;
        List<String> shown = new ArrayList<>(list);
        String suffix = "";
        if (shown.size() > max) {
            suffix = " …";
            shown = shown.subList(0, max);
        }
        return String.join(", ", shown) + suffix;
    }

    // ================================================================== збір гравців

    public boolean addWaiting(Player p) {
        if (phase != Phase.WAITING || data.containsKey(p.getUniqueId())) {
            return false;
        }
        data.put(p.getUniqueId(), new PlayerData(p));
        return true;
    }

    public int waitingCount() {
        return (int) data.values().stream().filter(d -> d.state == State.ACTIVE).count();
    }

    public List<String> memberNames() {
        List<String> out = new ArrayList<>();
        for (PlayerData d : data.values()) {
            if (d.state != State.LEFT) {
                out.add(d.name);
            }
        }
        return out;
    }

    /** Запланувати першого шукача (до старту) або примусово зробити шукачем (під час гри). */
    public void setForcedSeeker(UUID id) {
        this.forcedSeeker = id;
    }

    public UUID forcedSeeker() {
        return forcedSeeker;
    }

    // ================================================================== старт

    /** Етап 1: підготовка. Повертає false, якщо запустити не вдалося. */
    public boolean begin() {
        if (phase != Phase.WAITING) {
            return false;
        }
        List<Player> online = new ArrayList<>();
        for (PlayerData d : new ArrayList<>(data.values())) {
            Player p = Bukkit.getPlayer(d.uuid);
            if (p == null || !p.isOnline()) {
                data.remove(d.uuid);
            } else {
                online.add(p);
            }
        }
        int min = Math.max(2, plugin.getConfig().getInt("game.min-players", 3));
        if (online.size() < min) {
            return false;
        }

        Player seeker = null;
        if (forcedSeeker != null) {
            for (Player p : online) {
                if (p.getUniqueId().equals(forcedSeeker)) {
                    seeker = p;
                    break;
                }
            }
        }
        if (seeker == null) {
            seeker = online.get(random.nextInt(online.size()));
        }

        initialHiders = online.size() - 1;
        hideRemaining = Math.max(5, plugin.getConfig().getInt("game.hide-time-seconds", 45));
        roundRemaining = Math.max(30, plugin.getConfig().getInt("game.round-time-seconds", 900));
        seekElapsed = 0;
        phase = Phase.HIDING;

        for (Player p : online) {
            PlayerData d = data.get(p.getUniqueId());
            d.role = p.equals(seeker) ? Role.SEEKER : Role.HIDER;
            d.initialSeeker = d.role == Role.SEEKER;
            admit(p, true);
        }

        refreshBossBar();
        plugin.integrations().applyVisibility(this);
        broadcast("game.hide-start", "seconds", String.valueOf(hideRemaining), "seeker", seeker.getName());
        Fx.sound(online, plugin.getConfig().getString("sounds.start", ""));

        loopTask = Bukkit.getScheduler().runTaskTimer(plugin, this::loop, 10L, 10L);
        return true;
    }

    /** Підготовка одного гравця: знімок стану, чистка, телепорт, предмети, ефекти. */
    private void admit(Player p, boolean capture) {
        PlayerData d = data.get(p.getUniqueId());
        d.state = State.ACTIVE;
        if (capture) {
            d.snapshot = PlayerSnapshot.capture(p);
            plugin.snapshots().saveAsync(d.snapshot);
        }
        prepare(p);
        Location dest = spawnFor(d.role);
        if (dest != null) {
            manager.teleport(p, dest);
            d.lastSafe = dest.clone();
        }
        abilities.giveItems(p, d.role);
        applyRoleEffects(p, d.role);
        bossBar.show(p);
        announceRole(p, d.role);
    }

    private void prepare(Player p) {
        p.leaveVehicle();
        for (PotionEffect e : new ArrayList<>(p.getActivePotionEffects())) {
            p.removePotionEffect(e.getType());
        }
        p.getInventory().clear();
        p.setGameMode(parseGameMode(plugin.getConfig().getString("game.gamemode", "ADVENTURE")));
        p.setAllowFlight(false);
        p.setFlying(false);
        try {
            p.setHealth(20.0);
        } catch (IllegalArgumentException ignored) {
            // максимум здоров'я менший за 20
        }
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setFireTicks(0);
        p.setFallDistance(0f);
    }

    private static GameMode parseGameMode(String name) {
        try {
            return GameMode.valueOf(name.toUpperCase());
        } catch (IllegalArgumentException ex) {
            return GameMode.ADVENTURE;
        }
    }

    private void applyRoleEffects(Player p, Role role) {
        if (role == Role.SEEKER && phase == Phase.HIDING
                && plugin.getConfig().getBoolean("game.blind-seekers-while-hiding", true)) {
            int ticks = Math.max(40, hideRemaining * 20 + 40);
            p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, ticks, 0, false, false, false));
        }
    }

    private void announceRole(Player p, Role role) {
        if (role == Role.SEEKER) {
            showTitle(p, "role-seeker");
            plugin.messages().send(p, "game.role-seeker-chat");
        } else {
            showTitle(p, "role-hider");
            plugin.messages().send(p, "game.role-hider-chat");
        }
    }

    public Location spawnFor(Role role) {
        Location base = role == Role.SEEKER ? plugin.arena().seekerSpawn() : plugin.arena().hiderSpawn();
        if (base == null) {
            return null;
        }
        double spread = plugin.getConfig().getDouble("arena.spawn-spread", 0.0);
        if (spread > 0) {
            base.add((random.nextDouble() * 2 - 1) * spread, 0, (random.nextDouble() * 2 - 1) * spread);
        }
        return base;
    }

    // ================================================================== цикл

    private void loop() {
        tickCounter++;
        try {
            if (phase.isRunning()) {
                abilities.tickHalf();
                bonuses.tickHalf();
            }
            if (tickCounter % 2 == 0) {
                secondTick();
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().severe("Помилка в циклі гри: " + ex);
            ex.printStackTrace();
        }
    }

    private void secondTick() {
        expireDisconnected();
        switch (phase) {
            case HIDING -> {
                hideRemaining--;
                if (hideRemaining <= 5 && hideRemaining > 0) {
                    for (Player p : onlinePlayers()) {
                        p.sendActionBar(plugin.messages().component("game.countdown", "seconds", String.valueOf(hideRemaining)));
                    }
                    Fx.sound(onlinePlayers(), plugin.getConfig().getString("sounds.countdown", ""));
                }
                refreshBossBar();
                if (hideRemaining <= 0) {
                    startSeeking();
                }
            }
            case SEEKING -> {
                roundRemaining--;
                seekElapsed++;
                abilities.tickSecond();
                bonuses.tickSecond(seekElapsed);
                tension.tickSecond();
                if (roundRemaining <= 10 && roundRemaining > 0) {
                    Fx.sound(onlinePlayers(), plugin.getConfig().getString("sounds.last-seconds", ""));
                }
                refreshBossBar();
                if (roundRemaining <= 0) {
                    end(EndReason.TIME);
                }
            }
            case ENDING -> {
                endRemaining--;
                refreshBossBar();
                if (endRemaining <= 0) {
                    finish();
                }
            }
            default -> {
            }
        }
        if (phase.isRunning()) {
            boundsCheck();
        }
    }

    private void startSeeking() {
        phase = Phase.SEEKING;
        seekElapsed = 0;
        for (Player p : onlineOf(Role.SEEKER)) {
            p.removePotionEffect(PotionEffectType.BLINDNESS);
        }
        List<Player> players = onlinePlayers();
        broadcast("game.seek-start", "minutes", String.valueOf(roundRemaining / 60));
        for (Player p : players) {
            showTitle(p, "seek-start");
        }
        Fx.sound(players, plugin.getConfig().getString("sounds.seek-start", ""));
        refreshBossBar();
        tension.onHidersChanged();
    }

    public void refreshBossBar() {
        String stage;
        int remaining;
        int total;
        switch (phase) {
            case HIDING -> {
                stage = "hiding";
                remaining = hideRemaining;
                total = Math.max(1, plugin.getConfig().getInt("game.hide-time-seconds", 45));
            }
            case SEEKING -> {
                stage = tension.isFinalHunt() ? "final-hunt" : "seeking";
                remaining = roundRemaining;
                total = Math.max(1, plugin.getConfig().getInt("game.round-time-seconds", 900));
            }
            case ENDING -> {
                stage = "ending";
                remaining = Math.max(0, endRemaining);
                total = Math.max(1, plugin.getConfig().getInt("game.end-delay-seconds", 8));
            }
            default -> {
                return;
            }
        }
        bossBar.update(stage, count(Role.HIDER), count(Role.SEEKER), remaining, total);
    }

    private void boundsCheck() {
        for (Player p : onlinePlayers()) {
            PlayerData d = data.get(p.getUniqueId());
            Location l = p.getLocation();
            if (!plugin.arena().isOutside(l)) {
                d.lastSafe = l.clone();
                continue;
            }
            Location back = d.lastSafe != null ? d.lastSafe.clone() : spawnFor(d.role);
            if (back != null) {
                manager.teleport(p, back);
                plugin.messages().send(p, "game.out-of-bounds");
            }
        }
    }

    // ================================================================== знайдено хованця

    public void onHit(Player seeker, Player victim) {
        if (phase != Phase.SEEKING) {
            return;
        }
        if (roleOf(seeker.getUniqueId()) != Role.SEEKER || roleOf(victim.getUniqueId()) != Role.HIDER) {
            return; // повторне виявлення шукача нічого не змінює
        }
        convert(victim, seeker, "hit");
    }

    /** cause: hit, death, admin, promoted. */
    public void convert(Player target, Player finder, String cause) {
        PlayerData d = data.get(target.getUniqueId());
        if (d == null || d.state != State.ACTIVE || d.role != Role.HIDER) {
            return;
        }
        d.role = Role.SEEKER;
        d.foundAtSec = phase == Phase.SEEKING ? seekElapsed : 0;
        if (finder != null) {
            PlayerData fd = data.get(finder.getUniqueId());
            if (fd != null) {
                fd.found++;
            }
        }
        abilities.resetActive(target);
        abilities.giveItems(target, Role.SEEKER);
        applyRoleEffects(target, Role.SEEKER);

        String hiders = String.valueOf(count(Role.HIDER));
        String seekers = String.valueOf(count(Role.SEEKER));
        switch (cause) {
            case "hit" -> broadcast("game.found", "finder", finder == null ? "—" : finder.getName(),
                    "player", target.getName(), "hiders", hiders, "seekers", seekers);
            case "death" -> broadcast("game.found-death", "player", target.getName(), "hiders", hiders, "seekers", seekers);
            case "promoted" -> broadcast("game.seeker-promoted", "player", target.getName());
            default -> broadcast("game.found-admin", "player", target.getName(), "hiders", hiders, "seekers", seekers);
        }
        showTitle(target, "found", "finder", finder == null ? "—" : finder.getName());
        Fx.sound(target, plugin.getConfig().getString("sounds.found-self", ""));
        if (finder != null) {
            Fx.sound(finder, plugin.getConfig().getString("sounds.found-finder", ""));
        }
        Fx.sound(onlinePlayers(), plugin.getConfig().getString("sounds.found", ""));

        plugin.integrations().applyVisibility(this);
        if (count(Role.HIDER) == 1) {
            for (PlayerData other : data.values()) {
                if (other.state != State.LEFT && other.role == Role.HIDER) {
                    other.wasLastHider = true;
                }
            }
        }
        refreshBossBar();
        tension.onHidersChanged();
        checkEndConditions();
    }

    /** Адмін: зробити гравця шукачем під час гри. */
    public boolean forceConvert(Player target) {
        if (!phase.isRunning() || roleOf(target.getUniqueId()) != Role.HIDER) {
            return false;
        }
        convert(target, null, "admin");
        return true;
    }

    private void checkEndConditions() {
        if (!phase.isRunning()) {
            return;
        }
        if (memberCount() < 2) {
            end(EndReason.ABORT);
            return;
        }
        if (count(Role.SEEKER) == 0) {
            List<Player> hiders = onlineOf(Role.HIDER);
            if (!hiders.isEmpty()) {
                convert(hiders.get(random.nextInt(hiders.size())), null, "promoted");
                return;
            }
        }
        if (phase == Phase.SEEKING && count(Role.HIDER) == 0) {
            end(EndReason.ALL_FOUND);
        }
    }

    // ================================================================== вихід, відключення, смерть

    /** Добровільний вихід або вилучення з гри. */
    public void leave(Player p) {
        PlayerData d = data.get(p.getUniqueId());
        if (d == null || d.state == State.LEFT) {
            return;
        }
        if (phase == Phase.WAITING) {
            data.remove(p.getUniqueId());
            if (data.isEmpty()) {
                manager.clearSession(this);
            }
            return;
        }
        String name = d.name;
        Role role = d.role;
        if (d.state == State.ACTIVE) {
            restorePlayer(p, d);
        }
        d.state = State.LEFT;
        abilities.forget(p.getUniqueId());
        broadcast("game.player-left", "player", name, "role", role.name());
        plugin.integrations().applyVisibility(this);
        afterMembershipChange();
    }

    public void handleQuit(Player p) {
        PlayerData d = data.get(p.getUniqueId());
        if (d == null || d.state != State.ACTIVE) {
            return;
        }
        if (phase == Phase.WAITING) {
            data.remove(p.getUniqueId());
            if (data.isEmpty()) {
                manager.clearSession(this);
            }
            return;
        }
        abilities.resetActive(p);
        bossBar.hide(p);
        d.state = State.DISCONNECTED;
        d.disconnectedAt = System.currentTimeMillis();
        broadcast("game.player-disconnected", "player", d.name,
                "seconds", String.valueOf(plugin.getConfig().getInt("game.reconnect-grace-seconds", 60)));
        plugin.integrations().applyVisibility(this);
        refreshBossBar();
    }

    /** Повертає true, якщо гравця повернуто в гру після перепідключення. */
    public boolean tryRejoin(Player p) {
        PlayerData d = data.get(p.getUniqueId());
        if (d == null || d.state != State.DISCONNECTED || !phase.isRunning()) {
            return false;
        }
        long grace = plugin.getConfig().getInt("game.reconnect-grace-seconds", 60) * 1000L;
        if (System.currentTimeMillis() - d.disconnectedAt > grace) {
            return false;
        }
        d.name = p.getName();
        admit(p, false);
        broadcast("game.player-reconnected", "player", d.name);
        plugin.integrations().applyVisibility(this);
        refreshBossBar();
        return true;
    }

    private void expireDisconnected() {
        long grace = plugin.getConfig().getInt("game.reconnect-grace-seconds", 60) * 1000L;
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (PlayerData d : data.values()) {
            if (d.state == State.DISCONNECTED && now - d.disconnectedAt > grace) {
                d.state = State.LEFT;
                abilities.forget(d.uuid);
                broadcast("game.player-timeout", "player", d.name);
                changed = true;
            }
        }
        if (changed) {
            afterMembershipChange();
        }
    }

    private void afterMembershipChange() {
        if (phase.isRunning()) {
            refreshBossBar();
            checkEndConditions();
            tension.onHidersChanged();
        }
    }

    /** Гравець помер попри захист (наприклад, /kill). */
    public void handleDeath(Player p) {
        if (phase == Phase.SEEKING && roleOf(p.getUniqueId()) == Role.HIDER
                && "SEEKER".equalsIgnoreCase(plugin.getConfig().getString("game.on-hider-death", "SEEKER"))) {
            convert(p, null, "death");
        }
    }

    // ================================================================== завершення

    public void end(EndReason reason) {
        if (phase == Phase.ENDING) {
            if (reason == EndReason.SHUTDOWN) {
                finish();
            }
            return;
        }
        if (phase == Phase.WAITING) {
            manager.clearSession(this);
            return;
        }
        endReason = reason;
        phase = Phase.ENDING;
        abilities.clearAll();
        bonuses.clear();
        plugin.integrations().clearVisibility(this);

        List<Player> players = onlinePlayers();
        List<String> winnerNames = new ArrayList<>();
        winnerRole = switch (reason) {
            case TIME -> Role.HIDER;
            case ALL_FOUND -> Role.SEEKER;
            default -> null;
        };
        if (winnerRole != null) {
            for (PlayerData d : data.values()) {
                if (d.state == State.ACTIVE && d.role == winnerRole) {
                    winnerNames.add(d.name);
                }
            }
        }

        switch (reason) {
            case TIME -> {
                broadcast("end.time-up");
                broadcast("end.winners-hiders", "players", winnerNames.isEmpty() ? "—" : names(winnerNames));
            }
            case ALL_FOUND -> {
                broadcast("end.all-found");
                broadcast("end.winners-seekers", "players", winnerNames.isEmpty() ? "—" : names(winnerNames));
            }
            case ADMIN -> broadcast("end.admin");
            case ABORT -> broadcast("end.abort");
            default -> {
            }
        }

        if (winnerRole != null) {
            for (Player p : players) {
                Role r = roleOf(p.getUniqueId());
                showTitle(p, r == winnerRole ? "win" : "lose");
                Fx.sound(p, plugin.getConfig().getString(r == winnerRole ? "sounds.win" : "sounds.lose", ""));
            }
            sendRoundSummary(players);
        }

        endRemaining = reason == EndReason.SHUTDOWN ? 0 : Math.max(0, plugin.getConfig().getInt("game.end-delay-seconds", 8));
        refreshBossBar();
        if (endRemaining <= 0) {
            finish();
        }
    }

    private void sendRoundSummary(List<Player> players) {
        int totalFound = 0;
        PlayerData topFinder = null;
        PlayerData bestSurvivor = null;
        int bestSurvival = -1;
        for (PlayerData d : data.values()) {
            if (d.state == State.LEFT) {
                continue;
            }
            totalFound += d.found;
            if (topFinder == null || d.found > topFinder.found) {
                topFinder = d;
            }
            if (!d.initialSeeker) {
                int survival = d.role == Role.HIDER ? seekElapsed : Math.max(0, d.foundAtSec);
                if (survival > bestSurvival) {
                    bestSurvival = survival;
                    bestSurvivor = d;
                }
            }
        }
        String[] kv = {
                "duration", Text.formatTime(seekElapsed),
                "found_total", String.valueOf(totalFound),
                "top_finder", topFinder == null ? "—" : topFinder.name,
                "top_finder_count", String.valueOf(topFinder == null ? 0 : topFinder.found),
                "best_survivor", bestSurvivor == null ? "—" : bestSurvivor.name,
                "best_survivor_time", Text.formatTime(Math.max(0, bestSurvival))
        };
        for (Player p : players) {
            plugin.messages().sendLines(p, "end.stats", kv);
            PlayerData d = data.get(p.getUniqueId());
            if (d != null) {
                int survival = d.initialSeeker ? 0 : (d.role == Role.HIDER ? seekElapsed : Math.max(0, d.foundAtSec));
                plugin.messages().send(p, "end.personal", "found", String.valueOf(d.found),
                        "survival", Text.formatTime(survival));
            }
        }
    }

    /** Остаточне прибирання: стати, повернення гравців, нагороди, видалення сесії. */
    private void finish() {
        if (finished) {
            return;
        }
        finished = true;
        if (loopTask != null) {
            loopTask.cancel();
            loopTask = null;
        }

        List<RoundResult> results = buildResults();
        List<Player> participants = onlinePlayers();
        Role winners = winnerRole;

        abilities.clearAll();
        bonuses.clear();
        for (PlayerData d : data.values()) {
            Player p = Bukkit.getPlayer(d.uuid);
            if (d.state == State.ACTIVE && p != null) {
                restorePlayer(p, d);
            }
        }
        bossBar.remove();
        plugin.integrations().clearVisibility(this);

        if (endReason == EndReason.TIME || endReason == EndReason.ALL_FOUND) {
            for (Player p : participants) {
                if (!p.isOnline()) {
                    continue;
                }
                PlayerData d = data.get(p.getUniqueId());
                if (d != null && d.role == winners) {
                    plugin.rewards().give(p, winners == Role.HIDER ? "hiders-win" : "seekers-win");
                }
                plugin.rewards().give(p, "participation");
            }
            if (!results.isEmpty()) {
                manager.submitResults(results);
            }
        }
        manager.clearSession(this);
    }

    private List<RoundResult> buildResults() {
        List<RoundResult> list = new ArrayList<>();
        if (endReason != EndReason.TIME && endReason != EndReason.ALL_FOUND) {
            return list;
        }
        for (PlayerData d : data.values()) {
            if (d.state != State.ACTIVE) {
                continue;
            }
            boolean wonAsHider = endReason == EndReason.TIME && d.role == Role.HIDER;
            boolean wonAsSeeker = endReason == EndReason.ALL_FOUND && d.role == Role.SEEKER;
            int survival = d.initialSeeker ? 0 : (d.role == Role.HIDER ? seekElapsed : Math.max(0, d.foundAtSec));
            boolean foundAll = d.initialSeeker && initialHiders > 0 && d.found >= initialHiders;
            list.add(new RoundResult(d.uuid, d.name, wonAsSeeker, wonAsHider, d.found, survival, wonAsHider,
                    d.wasLastHider, foundAll));
        }
        return list;
    }

    /** Повертає гравця в стан до гри. Знімок береться з пам'яті, а файл на диску видаляється. */
    private void restorePlayer(Player p, PlayerData d) {
        abilities.resetActive(p);
        abilities.removeItems(p);
        bossBar.hide(p);
        PlayerSnapshot snap = d.snapshot;
        if (snap != null) {
            snap.restore(p);
            manager.teleport(p, snap.returnLocation());
            plugin.snapshots().deleteAsync(p.getUniqueId());
            d.snapshot = null;
        }
    }

    /** Точка відродження для гравця-учасника. */
    public Location respawnLocation(Player p) {
        Role r = roleOf(p.getUniqueId());
        return r == null ? null : spawnFor(r);
    }

    /** Пізнє приєднання до вже запущеної гри (якщо дозволено в конфігурації). */
    public boolean addLate(Player p) {
        if (!phase.isRunning() || data.containsKey(p.getUniqueId())) {
            return false;
        }
        PlayerData d = new PlayerData(p);
        d.role = phase == Phase.HIDING ? Role.HIDER : Role.SEEKER;
        data.put(p.getUniqueId(), d);
        admit(p, true);
        broadcast("game.late-join", "player", p.getName());
        plugin.integrations().applyVisibility(this);
        refreshBossBar();
        return true;
    }
}
