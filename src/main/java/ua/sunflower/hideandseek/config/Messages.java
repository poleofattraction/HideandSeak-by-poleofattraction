package ua.sunflower.hideandseek.config;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;
import ua.sunflower.hideandseek.util.Text;

import java.util.ArrayList;
import java.util.List;

/** Усі повідомлення беруться з розділу messages у config.yml. */
public final class Messages {

    private final SunflowerHideAndSeek plugin;

    public Messages(SunflowerHideAndSeek plugin) {
        this.plugin = plugin;
    }

    public String raw(String path) {
        return plugin.getConfig().getString("messages." + path);
    }

    /** Повідомлення без префікса. */
    public Component component(String path, String... kv) {
        String raw = raw(path);
        if (raw == null) {
            return Text.parse("<red>[немає тексту messages." + path + "]");
        }
        return Text.parse(Text.apply(raw, kv));
    }

    /** Повідомлення з префіксом. */
    public Component prefixed(String path, String... kv) {
        String prefix = plugin.getConfig().getString("messages.prefix", "");
        String raw = raw(path);
        if (raw == null) {
            return Text.parse("<red>[немає тексту messages." + path + "]");
        }
        return Text.parse(Text.apply(prefix + raw, kv));
    }

    public List<Component> lines(String path, String... kv) {
        List<Component> out = new ArrayList<>();
        for (String line : plugin.getConfig().getStringList("messages." + path)) {
            out.add(Text.parse(Text.apply(line, kv)));
        }
        return out;
    }

    public void send(CommandSender to, String path, String... kv) {
        if (to == null) {
            return;
        }
        String raw = raw(path);
        if (raw == null || raw.isEmpty()) {
            return;
        }
        to.sendMessage(prefixed(path, kv));
    }

    public void sendLines(CommandSender to, String path, String... kv) {
        for (Component c : lines(path, kv)) {
            to.sendMessage(c);
        }
    }

    public void sendTo(Iterable<? extends Audience> audiences, String path, String... kv) {
        String raw = raw(path);
        if (raw == null || raw.isEmpty()) {
            return;
        }
        Component c = prefixed(path, kv);
        for (Audience a : audiences) {
            a.sendMessage(c);
        }
    }
}
