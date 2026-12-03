package ua.sunflower.hideandseek.ability;

import ua.sunflower.hideandseek.game.Role;

/** Здібності та шляхи до їхніх налаштувань у config.yml (abilities.<path>). */
public enum AbilityType {
    PULSE("seeker.pulse", Role.SEEKER),
    COMPASS("seeker.compass", Role.SEEKER),
    NIGHT_VISION("seeker.night-vision", Role.SEEKER),
    SPEED("hider.speed", Role.HIDER),
    INVISIBILITY("hider.invisibility", Role.HIDER),
    FAKE_TRAIL("hider.fake-trail", Role.HIDER);

    private final String path;
    private final Role role;

    AbilityType(String path, Role role) {
        this.path = path;
        this.role = role;
    }

    public String path() {
        return path;
    }

    public Role role() {
        return role;
    }

    /** Ключ назви в messages.ability-names.* */
    public String nameKey() {
        return name().toLowerCase().replace('_', '-');
    }
}
