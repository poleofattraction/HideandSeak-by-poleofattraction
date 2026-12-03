package ua.sunflower.hideandseek.game;

public enum Phase {
    /** Збір гравців через /hs join, гра ще не запущена. */
    WAITING,
    /** Етап 2: хованці ховаються, шукач сліпий і нерухомий. */
    HIDING,
    /** Етап 3: активна гра. */
    SEEKING,
    /** Етап 4: оголошення результатів, перед поверненням гравців. */
    ENDING;

    /** Чи діють у цій фазі ігрові правила (захист арени, приховані імена тощо). */
    public boolean isRunning() {
        return this == HIDING || this == SEEKING;
    }
}
