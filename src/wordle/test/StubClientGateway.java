package wordle.test;

import wordle.client.ClientEventListener;
import wordle.client.ClientGateway;
import wordle.common.ChatMessage;
import wordle.common.JsonCodec;
import wordle.common.WordleEngine;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Fake ClientGateway stub used to test WordleController and RecordingView
 * independently of TCP sockets.
 */
public final class StubClientGateway implements ClientGateway {
    private final String secretWord;
    private final List<String> sentChats = new ArrayList<>();
    private ClientEventListener listener = new ClientEventListener() {};
    private boolean connected;
    private int attempts;

    public StubClientGateway(String secretWord) {
        this.secretWord = secretWord;
    }

    public List<String> getSentChats() {
        return sentChats;
    }

    public void simulateServerDrop() {
        connected = false;
        listener.onDisconnected("simulated drop", true);
    }

    @Override
    public void setEventListener(ClientEventListener listener) {
        this.listener = listener == null ? new ClientEventListener() {} : listener;
    }

    @Override
    public Map<String, Object> connectAndJoin(String host, int port, String username, boolean autoReconnect) {
        this.connected = true;
        this.attempts = 0;
        Map<String, Object> snap = JsonCodec.object(
            "ok", true,
            "username", username,
            "round_number", 1,
            "status", "PLAYING",
            "guesses", List.of(),
            "online_players", List.of(username),
            "leaderboard", List.of(),
            "recent_chat", List.of()
        );
        listener.onConnected(host, port, snap);
        return snap;
    }

    @Override
    public Map<String, Object> ping() {
        return JsonCodec.object("ok", true, "reply", "pong");
    }

    @Override
    public Map<String, Object> submitGuess(String word) {
        attempts++;
        String pattern = WordleEngine.evaluate(secretWord, word);
        String status = WordleEngine.isWinPattern(pattern) ? "WON" : (attempts >= 6 ? "LOST" : "PLAYING");
        Map<String, Object> resp = JsonCodec.object(
            "ok", true,
            "word", word,
            "pattern", pattern,
            "attempt", attempts,
            "status", status
        );
        if (!"PLAYING".equals(status)) {
            resp.put("answer", secretWord);
        }
        return resp;
    }

    @Override
    public Map<String, Object> sendChat(String message) {
        sentChats.add(message);
        listener.onChatReceived(new ChatMessage(System.currentTimeMillis(), "Tester", message, false));
        return JsonCodec.object("ok", true);
    }

    @Override
    public Map<String, Object> requestLeaderboard() {
        return JsonCodec.object("ok", true, "leaderboard", List.of());
    }

    @Override
    public Map<String, Object> requestState() {
        return JsonCodec.object("ok", true, "round_number", 1, "status", "PLAYING");
    }

    @Override
    public Map<String, Object> startNewRound(String adminToken) {
        attempts = 0;
        listener.onRoundStarted(2, "Tester", secretWord);
        return JsonCodec.object("ok", true, "round_number", 2);
    }

    @Override
    public void disconnectGracefully() {
        connected = false;
    }

    @Override
    public boolean isConnected() {
        return connected;
    }

    @Override
    public void close() {
        connected = false;
    }
}
