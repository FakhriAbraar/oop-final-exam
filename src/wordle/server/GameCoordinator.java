package wordle.server;

import wordle.common.ChatMessage;
import wordle.common.JsonCodec;
import wordle.common.PlayerStats;
import wordle.common.ProtocolConstants;
import wordle.common.RoundSummary;
import wordle.common.WordDictionary;
import wordle.common.WordleEngine;
import wordle.db.WordleRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe coordinator owning shared room state, active Wordle round, per-player
 * progress, live broadcasts, and persistence through WordleRepository.
 */
public final class GameCoordinator {
    public static final class GuessRecord {
        public final String word;
        public final String pattern;

        public GuessRecord(String word, String pattern) {
            this.word = word;
            this.pattern = pattern;
        }

        public Map<String, Object> toMap() {
            return JsonCodec.object("word", word, "pattern", pattern);
        }
    }

    public static final class PlayerRoundState {
        public final List<GuessRecord> guesses = new ArrayList<>();
        public String status = "PLAYING"; // PLAYING, WON, LOST

        public boolean isFinished() {
            return !"PLAYING".equals(status);
        }
    }

    private final WordleRepository repository;
    private final String adminToken;
    private final Random random;
    private final Map<String, ClientSink> activeClients = new ConcurrentHashMap<>();
    private final Map<String, String> canonicalNames = new ConcurrentHashMap<>();
    private final Map<String, PlayerRoundState> roundStates = new LinkedHashMap<>();

    private RoundSummary currentRound;
    private boolean roundHasWinner = false;

    public GameCoordinator(WordleRepository repository, String adminToken, String fixedInitialWord) {
        this.repository = repository;
        this.adminToken = adminToken;
        this.random = new Random();
        initializeRound(fixedInitialWord);
    }

    private synchronized void initializeRound(String fixedInitialWord) {
        if (fixedInitialWord != null && !fixedInitialWord.isBlank()) {
            String valid = WordleEngine.normalizeAndValidate(fixedInitialWord);
            currentRound = new RoundSummary(1, valid, System.currentTimeMillis());
            repository.saveActiveRound(currentRound);
            return;
        }
        currentRound = repository.loadActiveRound().orElseGet(() -> {
            RoundSummary fresh = new RoundSummary(1, WordDictionary.pickRandomWord(random, null), System.currentTimeMillis());
            repository.saveActiveRound(fresh);
            return fresh;
        });
    }

    public synchronized Map<String, Object> joinPlayer(String rawUsername, ClientSink sink) {
        String username = validateUsername(rawUsername);
        String key = username.toLowerCase();
        if (activeClients.containsKey(key)) {
            throw new IllegalStateException("username already online");
        }
        PlayerStats stats = repository.findOrCreatePlayer(username);
        activeClients.put(key, sink);
        canonicalNames.put(key, stats.username());
        PlayerRoundState pState = roundStates.computeIfAbsent(key, k -> new PlayerRoundState());

        ChatMessage joinMsg = new ChatMessage(System.currentTimeMillis(), "SYSTEM",
            "* " + stats.username() + " joined Wordle Arena", true);
        repository.saveChatMessage(joinMsg);

        // Broadcast player_joined to everyone else
        broadcastExcept(key, JsonCodec.object(
            "type", ProtocolConstants.TYPE_EVENT,
            "event", ProtocolConstants.EVT_PLAYER_JOINED,
            "username", stats.username(),
            "online_players", getOnlinePlayersSnapshot()
        ));
        broadcastExcept(key, JsonCodec.object(
            "type", ProtocolConstants.TYPE_EVENT,
            "event", ProtocolConstants.EVT_CHAT,
            "timestamp", joinMsg.timestampMs(),
            "sender", joinMsg.sender(),
            "text", joinMsg.text(),
            "system", true
        ));

        return buildStateSnapshot(stats.username(), stats, pState);
    }

    public synchronized void leavePlayer(String username, String reason) {
        if (username == null || username.isBlank()) {
            return;
        }
        String key = username.toLowerCase();
        ClientSink removed = activeClients.remove(key);
        String display = canonicalNames.remove(key);
        if (removed == null) {
            return;
        }
        if (display == null) {
            display = username;
        }
        String note = (reason == null || reason.isBlank())
            ? "* " + display + " left the arena"
            : "* " + display + " disconnected (" + reason + ")";
        ChatMessage leftMsg = new ChatMessage(System.currentTimeMillis(), "SYSTEM", note, true);
        repository.saveChatMessage(leftMsg);

        List<String> online = getOnlinePlayersSnapshot();
        broadcastAll(JsonCodec.object(
            "type", ProtocolConstants.TYPE_EVENT,
            "event", ProtocolConstants.EVT_PLAYER_LEFT,
            "username", display,
            "reason", reason == null ? "left" : reason,
            "online_players", online
        ));
        broadcastAll(JsonCodec.object(
            "type", ProtocolConstants.TYPE_EVENT,
            "event", ProtocolConstants.EVT_CHAT,
            "timestamp", leftMsg.timestampMs(),
            "sender", leftMsg.sender(),
            "text", leftMsg.text(),
            "system", true
        ));
    }

    public synchronized Map<String, Object> submitGuess(String username, String rawWord) {
        String key = username.toLowerCase();
        String display = canonicalNames.getOrDefault(key, username);
        PlayerRoundState pState = roundStates.computeIfAbsent(key, k -> new PlayerRoundState());

        if (pState.isFinished()) {
            throw new IllegalStateException("you already finished round #" + currentRound.roundNumber()
                + " (" + pState.status + "). Start a new round!");
        }

        String guess = WordleEngine.normalizeAndValidate(rawWord);
        String pattern = WordleEngine.evaluate(currentRound.secretWord(), guess);
        pState.guesses.add(new GuessRecord(guess, pattern));
        int attempt = pState.guesses.size();

        boolean won = WordleEngine.isWinPattern(pattern);
        boolean lost = !won && attempt >= ProtocolConstants.MAX_ATTEMPTS;
        PlayerStats updatedStats = null;

        if (won) {
            pState.status = "WON";
            roundHasWinner = true;
            updatedStats = repository.recordRoundOutcome(display, currentRound.roundNumber(), true, attempt);
        } else if (lost) {
            pState.status = "LOST";
            updatedStats = repository.recordRoundOutcome(display, currentRound.roundNumber(), false, attempt);
        } else {
            updatedStats = repository.findOrCreatePlayer(display);
        }

        // Broadcast non-spoiling progress event to all clients
        broadcastAll(JsonCodec.object(
            "type", ProtocolConstants.TYPE_EVENT,
            "event", ProtocolConstants.EVT_PLAYER_PROGRESS,
            "username", display,
            "round_number", currentRound.roundNumber(),
            "attempt", attempt,
            "pattern", pattern,
            "status", pState.status
        ));

        if (won || lost) {
            String announcement = won
                ? "* " + display + " solved Round #" + currentRound.roundNumber() + " in " + attempt + "/6! " + WordleEngine.patternToEmoji(pattern)
                : "* " + display + " ran out of guesses on Round #" + currentRound.roundNumber();
            ChatMessage sysMsg = new ChatMessage(System.currentTimeMillis(), "SYSTEM", announcement, true);
            repository.saveChatMessage(sysMsg);
            broadcastAll(JsonCodec.object(
                "type", ProtocolConstants.TYPE_EVENT,
                "event", ProtocolConstants.EVT_CHAT,
                "timestamp", sysMsg.timestampMs(),
                "sender", sysMsg.sender(),
                "text", sysMsg.text(),
                "system", true
            ));
            broadcastAll(JsonCodec.object(
                "type", ProtocolConstants.TYPE_EVENT,
                "event", ProtocolConstants.EVT_LEADERBOARD_UPDATED,
                "leaderboard", getLeaderboardMaps(15)
            ));
        }

        Map<String, Object> result = JsonCodec.object(
            "round_number", currentRound.roundNumber(),
            "word", guess,
            "pattern", pattern,
            "attempt", attempt,
            "status", pState.status,
            "stats", updatedStats.toMap()
        );
        if (won || lost) {
            result.put("answer", currentRound.secretWord());
        }
        return result;
    }

    public synchronized Map<String, Object> postChat(String username, String rawMessage) {
        if (rawMessage == null || rawMessage.trim().isEmpty()) {
            throw new IllegalArgumentException("chat message must not be empty");
        }
        String text = rawMessage.trim();
        if (text.length() > ProtocolConstants.MAX_CHAT_LENGTH) {
            throw new IllegalArgumentException("chat message too long (max " + ProtocolConstants.MAX_CHAT_LENGTH + " chars)");
        }
        String display = canonicalNames.getOrDefault(username.toLowerCase(), username);
        ChatMessage msg = new ChatMessage(System.currentTimeMillis(), display, text, false);
        repository.saveChatMessage(msg);

        broadcastAll(JsonCodec.object(
            "type", ProtocolConstants.TYPE_EVENT,
            "event", ProtocolConstants.EVT_CHAT,
            "timestamp", msg.timestampMs(),
            "sender", msg.sender(),
            "text", msg.text(),
            "system", false
        ));
        return msg.toMap();
    }

    public synchronized Map<String, Object> startNewRound(String username, String providedToken, String customWord) {
        String key = username.toLowerCase();
        String display = canonicalNames.getOrDefault(key, username);
        PlayerRoundState pState = roundStates.get(key);

        boolean adminAuthorized = isAdminTokenValid(providedToken);
        boolean requesterFinished = (pState != null && pState.isFinished());
        if (!adminAuthorized && !roundHasWinner && !requesterFinished) {
            throw new IllegalStateException("finish the current round (or provide admin token) before starting a new round");
        }

        String nextWord;
        if (customWord != null && !customWord.isBlank() && adminAuthorized) {
            nextWord = WordleEngine.normalizeAndValidate(customWord);
        } else {
            nextWord = WordDictionary.pickRandomWord(random, currentRound.secretWord());
        }

        String previousAnswer = currentRound.secretWord();
        int nextNum = currentRound.roundNumber() + 1;
        currentRound = new RoundSummary(nextNum, nextWord, System.currentTimeMillis());
        roundHasWinner = false;
        roundStates.clear();
        repository.saveActiveRound(currentRound);

        ChatMessage sysMsg = new ChatMessage(System.currentTimeMillis(), "SYSTEM",
            "* " + display + " started Round #" + nextNum + " (previous word: " + previousAnswer + ")", true);
        repository.saveChatMessage(sysMsg);

        broadcastAll(JsonCodec.object(
            "type", ProtocolConstants.TYPE_EVENT,
            "event", ProtocolConstants.EVT_ROUND_STARTED,
            "round_number", nextNum,
            "started_by", display,
            "previous_answer", previousAnswer
        ));
        broadcastAll(JsonCodec.object(
            "type", ProtocolConstants.TYPE_EVENT,
            "event", ProtocolConstants.EVT_CHAT,
            "timestamp", sysMsg.timestampMs(),
            "sender", sysMsg.sender(),
            "text", sysMsg.text(),
            "system", true
        ));

        return JsonCodec.object(
            "round_number", nextNum,
            "started_by", display,
            "previous_answer", previousAnswer
        );
    }

    public synchronized Map<String, Object> getStateFor(String username) {
        String key = username.toLowerCase();
        String display = canonicalNames.getOrDefault(key, username);
        PlayerStats stats = repository.findOrCreatePlayer(display);
        PlayerRoundState pState = roundStates.computeIfAbsent(key, k -> new PlayerRoundState());
        return buildStateSnapshot(display, stats, pState);
    }

    public synchronized List<Map<String, Object>> getLeaderboardMaps(int limit) {
        return repository.getLeaderboard(limit).stream().map(PlayerStats::toMap).toList();
    }

    public synchronized int getCurrentRoundNumber() {
        return currentRound.roundNumber();
    }

    public synchronized String getCurrentSecretWordForTest() {
        return currentRound.secretWord();
    }

    public synchronized int getOnlineCount() {
        return activeClients.size();
    }

    private Map<String, Object> buildStateSnapshot(String display, PlayerStats stats, PlayerRoundState pState) {
        List<Map<String, Object>> guessMaps = pState.guesses.stream().map(GuessRecord::toMap).toList();
        List<Map<String, Object>> recentChat = repository.getRecentChat(30).stream().map(ChatMessage::toMap).toList();
        Map<String, Object> snap = JsonCodec.object(
            "username", display,
            "round_number", currentRound.roundNumber(),
            "status", pState.status,
            "guesses", guessMaps,
            "stats", stats.toMap(),
            "online_players", getOnlinePlayersSnapshot(),
            "leaderboard", getLeaderboardMaps(15),
            "recent_chat", recentChat
        );
        if (pState.isFinished()) {
            snap.put("answer", currentRound.secretWord());
        }
        return snap;
    }

    private List<String> getOnlinePlayersSnapshot() {
        return canonicalNames.values().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private boolean isAdminTokenValid(String providedToken) {
        if (adminToken == null || adminToken.isBlank() || providedToken == null || providedToken.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
            adminToken.getBytes(StandardCharsets.UTF_8),
            providedToken.getBytes(StandardCharsets.UTF_8)
        );
    }

    private String validateUsername(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("username is required");
        }
        String trimmed = raw.trim();
        if (trimmed.length() < 2 || trimmed.length() > ProtocolConstants.MAX_USERNAME_LENGTH) {
            throw new IllegalArgumentException("username must be 2-" + ProtocolConstants.MAX_USERNAME_LENGTH + " characters");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            boolean ok = Character.isLetterOrDigit(c) || c == '_' || c == '-';
            if (!ok) {
                throw new IllegalArgumentException("username may only contain letters, digits, '_' or '-'");
            }
        }
        return trimmed;
    }

    private void broadcastAll(Map<String, Object> event) {
        for (Map.Entry<String, ClientSink> entry : activeClients.entrySet()) {
            try {
                entry.getValue().send(event);
            } catch (Exception ignored) {
                // Individual socket errors are handled by that client's handler thread.
            }
        }
    }

    private void broadcastExcept(String excludedKey, Map<String, Object> event) {
        for (Map.Entry<String, ClientSink> entry : activeClients.entrySet()) {
            if (entry.getKey().equals(excludedKey)) {
                continue;
            }
            try {
                entry.getValue().send(event);
            } catch (Exception ignored) {
            }
        }
    }
}
