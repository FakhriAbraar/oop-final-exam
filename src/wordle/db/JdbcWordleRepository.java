package wordle.db;

import wordle.common.ChatMessage;
import wordle.common.PlayerStats;
import wordle.common.RoundSummary;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * JDBC implementation of WordleRepository backed by SQLite (or any JDBC-compatible SQL database).
 * Compiles with standard JDK java.sql.* (zero compile-time external dependencies).
 * At runtime, place sqlite-jdbc.jar on the classpath and start server with --db=sqlite.
 */
public final class JdbcWordleRepository implements WordleRepository {
    private final Connection connection;

    public JdbcWordleRepository(String jdbcUrl) {
        try {
            this.connection = DriverManager.getConnection(jdbcUrl);
            initializeSchema();
        } catch (SQLException e) {
            throw new IllegalStateException("Unable to open JDBC connection to " + jdbcUrl
                + ". Ensure the JDBC driver (e.g. sqlite-jdbc.jar) is on the classpath.", e);
        }
    }

    private synchronized void initializeSchema() throws SQLException {
        try (Statement st = connection.createStatement()) {
            st.execute("""
                CREATE TABLE IF NOT EXISTS players (
                    username_key TEXT PRIMARY KEY,
                    username TEXT NOT NULL,
                    games_played INTEGER NOT NULL DEFAULT 0,
                    wins INTEGER NOT NULL DEFAULT 0,
                    current_streak INTEGER NOT NULL DEFAULT 0,
                    max_streak INTEGER NOT NULL DEFAULT 0,
                    best_guesses INTEGER NOT NULL DEFAULT 0
                )
                """);
            st.execute("""
                CREATE TABLE IF NOT EXISTS matches (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    timestamp_ms INTEGER NOT NULL,
                    round_number INTEGER NOT NULL,
                    username TEXT NOT NULL,
                    won INTEGER NOT NULL,
                    guesses_used INTEGER NOT NULL
                )
                """);
            st.execute("""
                CREATE TABLE IF NOT EXISTS chat_messages (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    timestamp_ms INTEGER NOT NULL,
                    sender TEXT NOT NULL,
                    text TEXT NOT NULL,
                    is_system INTEGER NOT NULL
                )
                """);
            st.execute("""
                CREATE TABLE IF NOT EXISTS active_round (
                    id INTEGER PRIMARY KEY CHECK (id = 1),
                    round_number INTEGER NOT NULL,
                    secret_word TEXT NOT NULL,
                    started_at_ms INTEGER NOT NULL
                )
                """);
        }
    }

    @Override
    public synchronized PlayerStats findOrCreatePlayer(String username) {
        String key = username.toLowerCase();
        try {
            PlayerStats existing = findByKey(key);
            if (existing != null) {
                return existing;
            }
            try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO players (username_key, username, games_played, wins, current_streak, max_streak, best_guesses) "
                    + "VALUES (?, ?, 0, 0, 0, 0, 0)")) {
                ps.setString(1, key);
                ps.setString(2, username);
                ps.executeUpdate();
            }
            return PlayerStats.initial(username);
        } catch (SQLException e) {
            throw new IllegalStateException("DB error in findOrCreatePlayer", e);
        }
    }

    private PlayerStats findByKey(String key) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
            "SELECT username, games_played, wins, current_streak, max_streak, best_guesses "
                + "FROM players WHERE username_key = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new PlayerStats(
                    rs.getString("username"),
                    rs.getInt("games_played"),
                    rs.getInt("wins"),
                    rs.getInt("current_streak"),
                    rs.getInt("max_streak"),
                    rs.getInt("best_guesses")
                );
            }
        }
    }

    @Override
    public synchronized PlayerStats recordRoundOutcome(String username, int roundNumber, boolean won, int guessesUsed) {
        PlayerStats current = findOrCreatePlayer(username);
        PlayerStats updated = won ? current.recordWin(guessesUsed) : current.recordLoss();
        String key = username.toLowerCase();
        try {
            try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE players SET games_played = ?, wins = ?, current_streak = ?, max_streak = ?, best_guesses = ? "
                    + "WHERE username_key = ?")) {
                ps.setInt(1, updated.gamesPlayed());
                ps.setInt(2, updated.wins());
                ps.setInt(3, updated.currentStreak());
                ps.setInt(4, updated.maxStreak());
                ps.setInt(5, updated.bestGuesses());
                ps.setString(6, key);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO matches (timestamp_ms, round_number, username, won, guesses_used) VALUES (?, ?, ?, ?, ?)")) {
                ps.setLong(1, System.currentTimeMillis());
                ps.setInt(2, roundNumber);
                ps.setString(3, updated.username());
                ps.setInt(4, won ? 1 : 0);
                ps.setInt(5, guessesUsed);
                ps.executeUpdate();
            }
            return updated;
        } catch (SQLException e) {
            throw new IllegalStateException("DB error in recordRoundOutcome", e);
        }
    }

    @Override
    public synchronized List<PlayerStats> getLeaderboard(int limit) {
        List<PlayerStats> list = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
            "SELECT username, games_played, wins, current_streak, max_streak, best_guesses "
                + "FROM players ORDER BY wins DESC, (CASE WHEN best_guesses = 0 THEN 99 ELSE best_guesses END) ASC, username ASC LIMIT ?")) {
            ps.setInt(1, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new PlayerStats(
                        rs.getString("username"),
                        rs.getInt("games_played"),
                        rs.getInt("wins"),
                        rs.getInt("current_streak"),
                        rs.getInt("max_streak"),
                        rs.getInt("best_guesses")
                    ));
                }
            }
            return list;
        } catch (SQLException e) {
            throw new IllegalStateException("DB error in getLeaderboard", e);
        }
    }

    @Override
    public synchronized void saveChatMessage(ChatMessage message) {
        try (PreparedStatement ps = connection.prepareStatement(
            "INSERT INTO chat_messages (timestamp_ms, sender, text, is_system) VALUES (?, ?, ?, ?)")) {
            ps.setLong(1, message.timestampMs());
            ps.setString(2, message.sender());
            ps.setString(3, message.text());
            ps.setInt(4, message.system() ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("DB error in saveChatMessage", e);
        }
    }

    @Override
    public synchronized List<ChatMessage> getRecentChat(int limit) {
        List<ChatMessage> list = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
            "SELECT timestamp_ms, sender, text, is_system FROM chat_messages ORDER BY id DESC LIMIT ?")) {
            ps.setInt(1, Math.max(0, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new ChatMessage(
                        rs.getLong("timestamp_ms"),
                        rs.getString("sender"),
                        rs.getString("text"),
                        rs.getInt("is_system") != 0
                    ));
                }
            }
            Collections.reverse(list);
            return list;
        } catch (SQLException e) {
            throw new IllegalStateException("DB error in getRecentChat", e);
        }
    }

    @Override
    public synchronized Optional<RoundSummary> loadActiveRound() {
        try (PreparedStatement ps = connection.prepareStatement(
            "SELECT round_number, secret_word, started_at_ms FROM active_round WHERE id = 1");
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return Optional.empty();
            }
            return Optional.of(new RoundSummary(
                rs.getInt("round_number"),
                rs.getString("secret_word"),
                rs.getLong("started_at_ms")
            ));
        } catch (SQLException e) {
            throw new IllegalStateException("DB error in loadActiveRound", e);
        }
    }

    @Override
    public synchronized void saveActiveRound(RoundSummary round) {
        try (PreparedStatement ps = connection.prepareStatement(
            "INSERT INTO active_round (id, round_number, secret_word, started_at_ms) VALUES (1, ?, ?, ?) "
                + "ON CONFLICT(id) DO UPDATE SET round_number=excluded.round_number, secret_word=excluded.secret_word, started_at_ms=excluded.started_at_ms")) {
            ps.setInt(1, round.roundNumber());
            ps.setString(2, round.secretWord());
            ps.setLong(3, round.startedAtMs());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("DB error in saveActiveRound", e);
        }
    }

    @Override
    public synchronized void close() {
        try {
            connection.close();
        } catch (SQLException ignored) {
        }
    }
}
