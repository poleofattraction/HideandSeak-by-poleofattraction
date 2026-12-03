package ua.sunflower.hideandseek.stats;

import java.util.List;
import java.util.UUID;

public record PlayerStats(UUID uuid, String name, int roundsPlayed, int seekerWins, int hiderWins,
                          int playersFound, int longestSurvival, int successfulHides, List<String> achievements) {
}
