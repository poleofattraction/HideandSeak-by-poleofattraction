package ua.sunflower.hideandseek.stats;

/** Досягнення. Ідентифікатор збігається з ключем у config.yml (achievements.<id>). */
public enum Achievement {
    MASTER_OF_DISGUISE("master-of-disguise"),
    ELUSIVE("elusive"),
    HUNTER("hunter"),
    LAST_WITNESS("last-witness"),
    RUTHLESS("ruthless");

    private final String id;

    Achievement(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static Achievement byId(String id) {
        for (Achievement a : values()) {
            if (a.id.equals(id)) {
                return a;
            }
        }
        return null;
    }
}
