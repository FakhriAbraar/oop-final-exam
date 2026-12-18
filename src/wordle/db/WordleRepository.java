package wordle.db;

import wordle.common.ChatMessage;
import wordle.common.PlayerStats;
import wordle.common.RoundSummary;

import java.io.Closeable;
import java.util.List;
import java.util.Optional;

/**
 * Interface Boundary #2 (Server <-> Database).
 * Abstracts persistent storage so the Server can work identically against either
 * the zero-dependency FileWordleRepository or JdbcWordleRepository (SQLite/JDBC).
 * All implementations MUST be thread-safe.
 */
public interface WordleRepository extends Closeable {
    PlayerStats findOrCreatePlayer(String username);

    PlayerStats recordRoundOutcome(String username, int roundNumber, boolean won, int guessesUsed);

    List<PlayerStats> getLeaderboard(int limit);

    void saveChatMessage(ChatMessage message);

    List<ChatMessage> getRecentChat(int limit);

    Optional<RoundSummary> loadActiveRound();

    void saveActiveRound(RoundSummary round);

    @Override
    void close();
}
