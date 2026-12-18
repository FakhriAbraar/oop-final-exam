package wordle.common;

import java.util.Map;

/**
 * Persistent player statistics DTO shared between DB, Server, Client, and GUI.
 */
public record PlayerStats(
    String username,
    int gamesPlayed,
    int wins,
    int currentStreak,
    int maxStreak,
    int bestGuesses
) {
    public static PlayerStats initial(String username) {
        return new PlayerStats(username, 0, 0, 0, 0, 0);
    }

    public PlayerStats recordWin(int guessesUsed) {
        int nextStreak = currentStreak + 1;
        int nextMax = Math.max(maxStreak, nextStreak);
        int nextBest = (bestGuesses == 0) ? guessesUsed : Math.min(bestGuesses, guessesUsed);
        return new PlayerStats(username, gamesPlayed + 1, wins + 1, nextStreak, nextMax, nextBest);
    }

    public PlayerStats recordLoss() {
        return new PlayerStats(username, gamesPlayed + 1, wins, 0, maxStreak, bestGuesses);
    }

    public int winRatePercent() {
        return gamesPlayed == 0 ? 0 : (int) Math.round((wins * 100.0) / gamesPlayed);
    }

    public Map<String, Object> toMap() {
        return JsonCodec.object(
            "username", username,
            "games_played", gamesPlayed,
            "wins", wins,
            "current_streak", currentStreak,
            "max_streak", maxStreak,
            "best_guesses", bestGuesses,
            "win_rate", winRatePercent()
        );
    }

    public static PlayerStats fromMap(Map<String, Object> map) {
        return new PlayerStats(
            JsonCodec.asString(map, "username", ""),
            JsonCodec.asInt(map, "games_played", 0),
            JsonCodec.asInt(map, "wins", 0),
            JsonCodec.asInt(map, "current_streak", 0),
            JsonCodec.asInt(map, "max_streak", 0),
            JsonCodec.asInt(map, "best_guesses", 0)
        );
    }
}
