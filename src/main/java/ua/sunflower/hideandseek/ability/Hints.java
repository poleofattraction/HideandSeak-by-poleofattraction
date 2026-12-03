package ua.sunflower.hideandseek.ability;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import ua.sunflower.hideandseek.SunflowerHideAndSeek;

import java.util.List;

/** Загальні помічники для підказок шукачам: стрілка напрямку та словесна відстань (без координат). */
public final class Hints {

    private static final String[] ARROWS = {"⬆", "⬈", "➡", "⬊", "⬇", "⬋", "⬅", "⬉"};

    private Hints() {
    }

    /** Стрілка напрямку до цілі відносно погляду гравця. */
    public static String arrow(Player viewer, Location target) {
        Location from = viewer.getLocation();
        double dx = target.getX() - from.getX();
        double dz = target.getZ() - from.getZ();
        double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double rel = targetYaw - from.getYaw();
        rel = ((rel % 360) + 540) % 360 - 180; // [-180; 180)
        int idx = (int) Math.round(rel / 45.0);
        idx = ((idx % 8) + 8) % 8;
        return ARROWS[idx];
    }

    /** Текст відстані з messages.distance.* за порогами hints.distance-thresholds. */
    public static String distanceWord(SunflowerHideAndSeek plugin, double distance) {
        List<Integer> t = plugin.getConfig().getIntegerList("hints.distance-thresholds");
        int a = t.size() > 0 ? t.get(0) : 10;
        int b = t.size() > 1 ? t.get(1) : 25;
        int c = t.size() > 2 ? t.get(2) : 50;
        String key;
        if (distance <= a) {
            key = "very-near";
        } else if (distance <= b) {
            key = "near";
        } else if (distance <= c) {
            key = "far";
        } else {
            key = "very-far";
        }
        return plugin.getConfig().getString("messages.distance." + key, key);
    }
}
