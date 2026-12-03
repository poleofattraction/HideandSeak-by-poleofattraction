package ua.sunflower.hideandseek.stats;

import java.util.UUID;

/** Підсумок раунду для одного гравця. */
public record RoundResult(UUID uuid, String name, boolean wonAsSeeker, boolean wonAsHider, int playersFound,
                          int survivalSeconds, boolean survivedRound, boolean wasLastHider, boolean foundAllHiders) {
}
