package ua.sunflower.hideandseek;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import ua.sunflower.hideandseek.arena.Arena;
import ua.sunflower.hideandseek.command.HsCommand;
import ua.sunflower.hideandseek.config.Messages;
import ua.sunflower.hideandseek.game.GameManager;
import ua.sunflower.hideandseek.integration.Integrations;
import ua.sunflower.hideandseek.listener.GameListener;
import ua.sunflower.hideandseek.reward.RewardManager;
import ua.sunflower.hideandseek.snapshot.SnapshotStore;
import ua.sunflower.hideandseek.stats.StatsManager;
import ua.sunflower.hideandseek.util.Fx;

/** Хованки для сервера SUNFLOWER.IN.UA. */
public final class SunflowerHideAndSeek extends JavaPlugin {

    private Messages messages;
    private Arena arena;
    private StatsManager stats;
    private SnapshotStore snapshots;
    private Integrations integrations;
    private RewardManager rewards;
    private GameManager games;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Fx.setLogger(getLogger());

        messages = new Messages(this);
        arena = new Arena(this);
        arena.load();
        snapshots = new SnapshotStore(this);
        stats = new StatsManager(this);
        stats.init();
        rewards = new RewardManager(this);
        integrations = new Integrations(this);
        integrations.init();
        games = new GameManager(this);

        getServer().getPluginManager().registerEvents(new GameListener(this), this);

        HsCommand command = new HsCommand(this);
        PluginCommand pc = getCommand("hs");
        if (pc != null) {
            pc.setExecutor(command);
            pc.setTabCompleter(command);
        }

        // після перезавантаження/краху: повернути інвентар гравцям, що лишились зі знімками
        getServer().getScheduler().runTask(this, () -> games.restoreLeftovers());
        getLogger().info("SunflowerHideAndSeek увімкнено.");
    }

    @Override
    public void onDisable() {
        if (games != null) {
            games.shutdown();
        }
        if (integrations != null) {
            integrations.shutdown();
        }
        if (stats != null) {
            stats.shutdown();
        }
        if (snapshots != null) {
            snapshots.shutdown();
        }
    }

    /** /hs reload: перечитує config.yml та arena.yml. Поточний раунд підхоплює нові значення на льоту. */
    public void reloadAll() {
        reloadConfig();
        arena.load();
        integrations.reloadSettings();
    }

    public Messages messages() {
        return messages;
    }

    public Arena arena() {
        return arena;
    }

    public StatsManager stats() {
        return stats;
    }

    public SnapshotStore snapshots() {
        return snapshots;
    }

    public Integrations integrations() {
        return integrations;
    }

    public RewardManager rewards() {
        return rewards;
    }

    public GameManager games() {
        return games;
    }
}
