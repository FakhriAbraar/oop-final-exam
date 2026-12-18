package wordle.db;

import wordle.common.ChatMessage;
import wordle.common.JsonCodec;
import wordle.common.PlayerStats;
import wordle.common.RoundSummary;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Zero-dependency, thread-safe, crash-safe file-backed implementation of WordleRepository.
 * Uses UTF-8 JSON-lines tables with atomic temp-file replacement so server restarts or
 * abrupt shutdowns preserve player stats, match history, chat logs, and active round state.
 */
public final class FileWordleRepository implements WordleRepository {
    private static final int MAX_STORED_CHAT = 200;

    private final Path dataDir;
    private final Path playersFile;
    private final Path matchesFile;
    private final Path chatFile;
    private final Path roundFile;

    private final Map<String, PlayerStats> players = new LinkedHashMap<>();
    private final List<ChatMessage> chatHistory = new ArrayList<>();
    private RoundSummary activeRound;

    public FileWordleRepository(Path dataDir) {
        this.dataDir = dataDir;
        this.playersFile = dataDir.resolve("players.jsonl");
        this.matchesFile = dataDir.resolve("matches.jsonl");
        this.chatFile = dataDir.resolve("chat.jsonl");
        this.roundFile = dataDir.resolve("active_round.json");
        initialize();
    }

    private synchronized void initialize() {
        try {
            Files.createDirectories(dataDir);
            loadPlayers();
            loadChat();
            loadRound();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to initialize FileWordleRepository at " + dataDir, e);
        }
    }

    private void loadPlayers() throws IOException {
        if (!Files.exists(playersFile)) {
            return;
        }
        for (String line : Files.readAllLines(playersFile, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            PlayerStats stats = PlayerStats.fromMap(JsonCodec.parseObject(line));
            if (!stats.username().isBlank()) {
                players.put(stats.username().toLowerCase(), stats);
            }
        }
    }

    private void loadChat() throws IOException {
        if (!Files.exists(chatFile)) {
            return;
        }
        for (String line : Files.readAllLines(chatFile, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            chatHistory.add(ChatMessage.fromMap(JsonCodec.parseObject(line)));
        }
        trimChat();
    }

    private void loadRound() throws IOException {
        if (!Files.exists(roundFile)) {
            return;
        }
        String raw = Files.readString(roundFile, StandardCharsets.UTF_8).trim();
        if (!raw.isEmpty()) {
            activeRound = RoundSummary.fromMap(JsonCodec.parseObject(raw));
        }
    }

    private void persistPlayersAtomically() throws IOException {
        StringBuilder sb = new StringBuilder();
        for (PlayerStats stats : players.values()) {
            sb.append(JsonCodec.stringify(stats.toMap())).append('\n');
        }
        atomicWrite(playersFile, sb.toString());
    }

    private void persistChatAtomically() throws IOException {
        StringBuilder sb = new StringBuilder();
        for (ChatMessage msg : chatHistory) {
            sb.append(JsonCodec.stringify(msg.toMap())).append('\n');
        }
        atomicWrite(chatFile, sb.toString());
    }

    private void atomicWrite(Path target, String content) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8,
            StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
    }

    private void trimChat() {
        while (chatHistory.size() > MAX_STORED_CHAT) {
            chatHistory.remove(0);
        }
    }

    @Override
    public synchronized PlayerStats findOrCreatePlayer(String username) {
        String key = username.toLowerCase();
        PlayerStats existing = players.get(key);
        if (existing != null) {
            return existing;
        }
        PlayerStats created = PlayerStats.initial(username);
        players.put(key, created);
        try {
            persistPlayersAtomically();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to save new player " + username, e);
        }
        return created;
    }

    @Override
    public synchronized PlayerStats recordRoundOutcome(String username, int roundNumber, boolean won, int guessesUsed) {
        String key = username.toLowerCase();
        PlayerStats current = players.getOrDefault(key, PlayerStats.initial(username));
        PlayerStats updated = won ? current.recordWin(guessesUsed) : current.recordLoss();
        players.put(key, updated);
        try {
            persistPlayersAtomically();
            String matchLine = JsonCodec.stringify(JsonCodec.object(
                "timestamp", System.currentTimeMillis(),
                "round_number", roundNumber,
                "username", updated.username(),
                "won", won,
                "guesses_used", guessesUsed
            )) + "\n";
            Files.writeString(matchesFile, matchLine, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to record round outcome for " + username, e);
        }
        return updated;
    }

    @Override
    public synchronized List<PlayerStats> getLeaderboard(int limit) {
        return players.values().stream()
            .sorted(Comparator
                .comparingInt(PlayerStats::wins).reversed()
                .thenComparing(Comparator.comparingInt(PlayerStats::winRatePercent).reversed())
                .thenComparingInt(p -> p.bestGuesses() == 0 ? Integer.MAX_VALUE : p.bestGuesses())
                .thenComparing(PlayerStats::username, String.CASE_INSENSITIVE_ORDER))
            .limit(Math.max(1, limit))
            .toList();
    }

    @Override
    public synchronized void saveChatMessage(ChatMessage message) {
        chatHistory.add(message);
        trimChat();
        try {
            persistChatAtomically();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to persist chat message", e);
        }
    }

    @Override
    public synchronized List<ChatMessage> getRecentChat(int limit) {
        int count = Math.min(Math.max(0, limit), chatHistory.size());
        return List.copyOf(chatHistory.subList(chatHistory.size() - count, chatHistory.size()));
    }

    @Override
    public synchronized Optional<RoundSummary> loadActiveRound() {
        return Optional.ofNullable(activeRound);
    }

    @Override
    public synchronized void saveActiveRound(RoundSummary round) {
        this.activeRound = round;
        try {
            atomicWrite(roundFile, JsonCodec.stringify(round.toMap()) + "\n");
        } catch (IOException e) {
            throw new IllegalStateException("Failed to save active round", e);
        }
    }

    @Override
    public synchronized void close() {
        // Atomic writes already flushed on every mutation.
    }
}
