package ua.sunflower.hideandseek.integration;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.game.GameSession;
import ua.sunflower.hideandseek.game.Role;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Інтеграції з TAB, UnlimitedNameTags та Floodgate/Geyser.
 *
 * <p>Усі виклики сторонніх API зроблені через рефлексію лише за документованими іменами, тому плагін
 * завантажується і працює навіть без цих залежностей. Використані точки API:
 * <ul>
 *   <li>TAB: TabAPI.getInstance(), TabAPI#getPlayer(UUID), TabAPI#getNameTagManager(),
 *       NameTagManager#hideNametag(TabPlayer, TabPlayer) / showNametag(TabPlayer, TabPlayer).</li>
 *   <li>UnlimitedNameTags 2.x: подія PlayerNametagVisibilityEvent (getOwner/getViewer/setVisible),
 *       UNTPaperAPI#forceRefresh(Player).</li>
 *   <li>Floodgate: FloodgateApi.getInstance().isFloodgatePlayer(UUID).</li>
 * </ul>
 * Список гравців (tab) ховається через Paper API Player#unlistPlayer / listPlayer.
 */
public final class Integrations {

    private record Pair(UUID viewer, UUID owner) {
    }

    private static final String[] UNT_API_CLASSES = {
            "org.alexdev.unlimitednametags.api.UNTPaperAPI",
            "org.alexdev.unlimitednametags.api.paper.UNTPaperAPI"
    };
    private static final String UNT_EVENT = "org.alexdev.unlimitednametags.api.event.PlayerNametagVisibilityEvent";

    private final SunflowerHideAndSeek plugin;

    // налаштування, кешовані для безпечного читання з іншого потоку (подія UNT може бути асинхронною)
    private volatile boolean tabListSeekers;
    private volatile boolean tabListHiders;
    private volatile boolean tabNameSeekers;
    private volatile boolean tabNameHiders;
    private volatile boolean untSeekers;
    private volatile boolean untHiders;
    private volatile boolean bedrockEnabled;
    private volatile String bedrockPrefix = "";
    private volatile boolean untFallbackCommands;

    private final Set<Pair> unlisted = new HashSet<>();
    private final Set<Pair> tabHidden = new HashSet<>();

    private boolean untEventRegistered;
    private boolean untWarned;
    private boolean tabWarned;

    public Integrations(SunflowerHideAndSeek plugin) {
        this.plugin = plugin;
    }

    public void init() {
        reloadSettings();
        registerUntEvent();
    }

    public void reloadSettings() {
        var c = plugin.getConfig();
        tabListSeekers = c.getBoolean("integrations.tab.hide-tablist.for-seekers", true);
        tabListHiders = c.getBoolean("integrations.tab.hide-tablist.for-hiders", true);
        tabNameSeekers = c.getBoolean("integrations.tab.hide-nametags.for-seekers", true);
        tabNameHiders = c.getBoolean("integrations.tab.hide-nametags.for-hiders", true);
        untSeekers = c.getBoolean("integrations.unlimited-nametags.hide-nametags.for-seekers", true);
        untHiders = c.getBoolean("integrations.unlimited-nametags.hide-nametags.for-hiders", true);
        untFallbackCommands = c.getBoolean("integrations.unlimited-nametags.fallback-commands", true);
        bedrockEnabled = c.getBoolean("integrations.bedrock.enabled", true);
        bedrockPrefix = c.getString("integrations.bedrock.name-prefix", ".");
    }

    // ------------------------------------------------------------------ Bedrock

    public boolean isBedrock(Player p) {
        if (!bedrockEnabled) {
            return false;
        }
        Plugin floodgate = Bukkit.getPluginManager().getPlugin("floodgate");
        if (floodgate != null && floodgate.isEnabled()) {
            try {
                Class<?> api = floodgate.getClass().getClassLoader().loadClass("org.geysermc.floodgate.api.FloodgateApi");
                Object inst = api.getMethod("getInstance").invoke(null);
                Object result = api.getMethod("isFloodgatePlayer", UUID.class).invoke(inst, p.getUniqueId());
                if (result instanceof Boolean b) {
                    return b;
                }
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // переходимо до перевірки за префіксом
            }
        }
        String prefix = bedrockPrefix;
        return prefix != null && !prefix.isEmpty() && p.getName().startsWith(prefix);
    }

    // ------------------------------------------------------------------ UnlimitedNameTags

    private Plugin untPlugin() {
        Plugin p = Bukkit.getPluginManager().getPlugin("UnlimitedNameTags");
        return p != null && p.isEnabled() ? p : null;
    }

    @SuppressWarnings("unchecked")
    private void registerUntEvent() {
        Plugin unt = untPlugin();
        if (unt == null || untEventRegistered) {
            return;
        }
        try {
            Class<?> eventClass = unt.getClass().getClassLoader().loadClass(UNT_EVENT);
            Method getOwner = eventClass.getMethod("getOwner");
            Method getViewer = eventClass.getMethod("getViewer");
            Method setVisible = eventClass.getMethod("setVisible", boolean.class);
            Listener listener = new Listener() {
            };
            Bukkit.getPluginManager().registerEvent((Class<? extends Event>) eventClass, listener, EventPriority.HIGH,
                    (l, event) -> {
                        if (!eventClass.isInstance(event)) {
                            return;
                        }
                        try {
                            Object owner = getOwner.invoke(event);
                            Object viewer = getViewer.invoke(event);
                            if (owner instanceof Player o && viewer instanceof Player v && shouldHideUnt(v.getUniqueId(), o.getUniqueId())) {
                                setVisible.invoke(event, false);
                            }
                        } catch (ReflectiveOperationException ignored) {
                            // подія змінила форму — нічого не робимо
                        }
                    }, plugin, false);
            untEventRegistered = true;
            plugin.getLogger().info("UnlimitedNameTags знайдено: видимість імен керується через PlayerNametagVisibilityEvent.");
        } catch (ReflectiveOperationException | LinkageError ex) {
            plugin.getLogger().warning("UnlimitedNameTags знайдено, але події PlayerNametagVisibilityEvent немає "
                    + "(стара версія?). Імена ховатимуться лише для всіх одразу (/unt hide).");
        }
    }

    /** Викликається з події UNT — може бути не з головного потоку, тому лише читаємо потокобезпечні дані. */
    private boolean shouldHideUnt(UUID viewer, UUID owner) {
        GameSession s = plugin.games().session();
        if (s == null || !s.phase().isRunning() || viewer.equals(owner)) {
            return false;
        }
        Role viewerRole = s.roleOf(viewer);
        if (viewerRole == null || s.roleOf(owner) == null) {
            return false;
        }
        return viewerRole == Role.SEEKER ? untSeekers : untHiders;
    }

    private void refreshUnt(Collection<Player> players) {
        Plugin unt = untPlugin();
        if (unt == null) {
            return;
        }
        registerUntEvent(); // нічого не робить, якщо подію вже зареєстровано
        Object api = null;
        Method refresh = null;
        for (String className : UNT_API_CLASSES) {
            try {
                Class<?> apiClass = unt.getClass().getClassLoader().loadClass(className);
                api = apiClass.getMethod("getInstance").invoke(null);
                refresh = apiClass.getMethod("forceRefresh", Player.class);
                break;
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // пробуємо наступний варіант
            }
        }
        if (api != null && refresh != null) {
            for (Player p : players) {
                try {
                    refresh.invoke(api, p);
                } catch (ReflectiveOperationException ex) {
                    warnUnt("forceRefresh: " + ex.getMessage());
                }
            }
            return;
        }
        if (untFallbackCommands) {
            // Документовані команди UNT: перемикання знову запускає перевірку видимості для всіх глядачів.
            for (Player p : players) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "unt hide " + p.getName());
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "unt show " + p.getName());
            }
        } else {
            warnUnt("API UNTPaperAPI недоступне, оновлення імен пропущено.");
        }
    }

    private void warnUnt(String text) {
        if (!untWarned) {
            untWarned = true;
            plugin.getLogger().warning("UnlimitedNameTags: " + text);
        }
    }

    // ------------------------------------------------------------------ TAB

    private Plugin tabPlugin() {
        Plugin p = Bukkit.getPluginManager().getPlugin("TAB");
        return p != null && p.isEnabled() ? p : null;
    }

    private static Method findMethod(Object target, String name, int params) {
        for (Method m : target.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == params) {
                try {
                    m.setAccessible(true);
                } catch (RuntimeException ignored) {
                    // залишаємо як є
                }
                return m;
            }
        }
        return null;
    }

    private void applyTabNametags(Set<Pair> desired) {
        Plugin tab = tabPlugin();
        if (tab == null) {
            tabHidden.clear();
            return;
        }
        try {
            Class<?> apiClass = tab.getClass().getClassLoader().loadClass("me.neznamy.tab.api.TabAPI");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            if (api == null) {
                return;
            }
            Object manager = apiClass.getMethod("getNameTagManager").invoke(api); // null, якщо модуль вимкнений у TAB
            Method getPlayer = apiClass.getMethod("getPlayer", UUID.class);
            if (manager == null) {
                tabHidden.clear();
                return;
            }
            Method hide = findMethod(manager, "hideNametag", 2);
            Method show = findMethod(manager, "showNametag", 2);
            if (hide == null || show == null) {
                if (!tabWarned) {
                    tabWarned = true;
                    plugin.getLogger().warning("TAB: методи hideNametag/showNametag не знайдені — приховування імен через TAB пропущено.");
                }
                return;
            }
            // зняти приховування, яке більше не потрібне
            for (Pair p : new ArrayList<>(tabHidden)) {
                if (!desired.contains(p)) {
                    Object owner = getPlayer.invoke(api, p.owner());
                    Object viewer = getPlayer.invoke(api, p.viewer());
                    if (owner != null && viewer != null) {
                        show.invoke(manager, owner, viewer);
                    }
                    tabHidden.remove(p);
                }
            }
            // додати нове
            for (Pair p : desired) {
                if (tabHidden.contains(p)) {
                    continue;
                }
                Object owner = getPlayer.invoke(api, p.owner());
                Object viewer = getPlayer.invoke(api, p.viewer());
                if (owner != null && viewer != null) {
                    hide.invoke(manager, owner, viewer);
                    tabHidden.add(p);
                }
            }
        } catch (ReflectiveOperationException | LinkageError ex) {
            if (!tabWarned) {
                tabWarned = true;
                plugin.getLogger().warning("TAB API недоступне: " + ex.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ керування видимістю

    /** Перераховує, хто кого бачить, і застосовує різницю. Викликати з головного потоку. */
    public void applyVisibility(GameSession session) {
        List<Player> players = session.onlinePlayers();
        Set<Pair> desiredList = new HashSet<>();
        Set<Pair> desiredNames = new HashSet<>();
        if (session.phase().isRunning()) {
            for (Player viewer : players) {
                Role vr = session.roleOf(viewer.getUniqueId());
                if (vr == null) {
                    continue;
                }
                boolean hideList = vr == Role.SEEKER ? tabListSeekers : tabListHiders;
                boolean hideNames = vr == Role.SEEKER ? tabNameSeekers : tabNameHiders;
                for (Player owner : players) {
                    if (owner.equals(viewer) || session.roleOf(owner.getUniqueId()) == null) {
                        continue;
                    }
                    Pair pair = new Pair(viewer.getUniqueId(), owner.getUniqueId());
                    if (hideList) {
                        desiredList.add(pair);
                    }
                    if (hideNames) {
                        desiredNames.add(pair);
                    }
                }
            }
        }
        applyTabList(desiredList);
        applyTabNametags(desiredNames);
        refreshUnt(players);
    }

    private void applyTabList(Set<Pair> desired) {
        for (Pair p : new ArrayList<>(unlisted)) {
            if (!desired.contains(p)) {
                Player viewer = Bukkit.getPlayer(p.viewer());
                Player owner = Bukkit.getPlayer(p.owner());
                if (viewer != null && owner != null) {
                    viewer.listPlayer(owner);
                }
                unlisted.remove(p);
            }
        }
        for (Pair p : desired) {
            if (unlisted.contains(p)) {
                continue;
            }
            Player viewer = Bukkit.getPlayer(p.viewer());
            Player owner = Bukkit.getPlayer(p.owner());
            if (viewer != null && owner != null) {
                viewer.unlistPlayer(owner);
                unlisted.add(p);
            }
        }
    }

    /** Повертає все як було. Викликати після того, як сесія вже не в активній фазі. */
    public void clearVisibility(GameSession session) {
        applyTabList(Set.of());
        applyTabNametags(Set.of());
        refreshUnt(session.onlinePlayers());
        unlisted.clear();
        tabHidden.clear();
    }

    public void shutdown() {
        applyTabList(Set.of());
        unlisted.clear();
        tabHidden.clear();
    }
}
