package wordle.gui;

import wordle.client.ClientEventListener;
import wordle.client.ClientGateway;
import wordle.common.ChatMessage;
import wordle.common.JsonCodec;
import wordle.common.PlayerStats;
import wordle.common.ProtocolConstants;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MVC Controller mediating between WordleView and ClientGateway.
 * All blocking network I/O runs on a background worker thread; all View updates
 * are dispatched through uiExecutor (SwingUtilities::invokeLater in Swing,
 * Runnable::run in headless tests).
 */
public final class WordleController implements ClientEventListener {
    private final ClientGateway gateway;
    private final WordleView view;
    private final Executor uiExecutor;
    private final ExecutorService netExecutor;

    private final StringBuilder currentDraft = new StringBuilder();
    private int committedRows = 0;
    private int currentRoundNumber = 1;
    private String gameStatus = "DISCONNECTED"; // DISCONNECTED, PLAYING, WON, LOST

    public WordleController(ClientGateway gateway, WordleView view, Executor uiExecutor) {
        this.gateway = gateway;
        this.view = view;
        this.uiExecutor = uiExecutor;
        this.netExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "wordle-controller-net");
            t.setDaemon(true);
            return t;
        });
        this.gateway.setEventListener(this);
    }

    public void connect(String host, int port, String username) {
        String cleanHost = host == null ? ProtocolConstants.DEFAULT_HOST : host.trim();
        String cleanUser = username == null ? "" : username.trim();
        if (cleanUser.length() < 2) {
            uiExecutor.execute(() -> view.setBannerMessage("Username must be at least 2 characters.", true));
            return;
        }
        uiExecutor.execute(() -> {
            view.setConnectionStatus("Connecting to " + cleanHost + ":" + port + "...", false, true);
            view.setBannerMessage("Connecting...", false);
        });

        netExecutor.execute(() -> {
            try {
                gateway.connectAndJoin(cleanHost, port, cleanUser, true);
            } catch (IOException e) {
                uiExecutor.execute(() -> {
                    gameStatus = "DISCONNECTED";
                    view.setConnectionStatus("Offline", false, false);
                    view.setBannerMessage("Connection failed: " + e.getMessage(), true);
                });
            }
        });
    }

    public void disconnect() {
        netExecutor.execute(() -> {
            gateway.disconnectGracefully();
            uiExecutor.execute(() -> {
                gameStatus = "DISCONNECTED";
                currentDraft.setLength(0);
                committedRows = 0;
                view.setConnectionStatus("Disconnected", false, false);
                view.setRoundHeader(currentRoundNumber, "DISCONNECTED");
                view.setNewRoundEnabled(false);
                view.setBannerMessage("Disconnected from server.", false);
            });
        });
    }

    public synchronized void typeLetter(char c) {
        if (!"PLAYING".equals(gameStatus) || committedRows >= ProtocolConstants.MAX_ATTEMPTS) {
            return;
        }
        char upper = Character.toUpperCase(c);
        if (upper < 'A' || upper > 'Z') {
            return;
        }
        if (currentDraft.length() < ProtocolConstants.WORD_LENGTH) {
            currentDraft.append(upper);
            int row = committedRows;
            String draft = currentDraft.toString();
            uiExecutor.execute(() -> view.setDraftRow(row, draft));
        }
    }

    public synchronized void backspace() {
        if (!"PLAYING".equals(gameStatus) || currentDraft.isEmpty()) {
            return;
        }
        currentDraft.deleteCharAt(currentDraft.length() - 1);
        int row = committedRows;
        String draft = currentDraft.toString();
        uiExecutor.execute(() -> view.setDraftRow(row, draft));
    }

    public void submitCurrentGuess() {
        String word;
        synchronized (this) {
            if (!"PLAYING".equals(gameStatus)) {
                uiExecutor.execute(() -> view.setBannerMessage("Connect or start a new round to play.", true));
                return;
            }
            if (currentDraft.length() != ProtocolConstants.WORD_LENGTH) {
                uiExecutor.execute(() -> view.setBannerMessage("Enter all 5 letters before submitting.", true));
                return;
            }
            word = currentDraft.toString();
        }

        netExecutor.execute(() -> {
            try {
                Map<String, Object> resp = gateway.submitGuess(word);
                if (!JsonCodec.asBoolean(resp, "ok", false)) {
                    String err = JsonCodec.asString(resp, "error", "guess rejected");
                    uiExecutor.execute(() -> view.setBannerMessage(err, true));
                    return;
                }
                String pattern = JsonCodec.asString(resp, "pattern", "BBBBB");
                String nextStatus = JsonCodec.asString(resp, "status", "PLAYING");
                String answer = JsonCodec.asString(resp, "answer", "");
                int attempt = JsonCodec.asInt(resp, "attempt", committedRows + 1);

                synchronized (this) {
                    int row = attempt - 1;
                    committedRows = attempt;
                    currentDraft.setLength(0);
                    gameStatus = nextStatus;
                    uiExecutor.execute(() -> {
                        view.setCommittedRow(row, word, pattern);
                        view.setRoundHeader(currentRoundNumber, nextStatus);
                        if ("WON".equals(nextStatus)) {
                            view.setBannerMessage("You solved Round #" + currentRoundNumber + " (" + answer + ") in " + attempt + "/6!", false);
                            view.setNewRoundEnabled(true);
                        } else if ("LOST".equals(nextStatus)) {
                            view.setBannerMessage("Out of guesses! The word was " + answer + ".", true);
                            view.setNewRoundEnabled(true);
                        } else {
                            view.setBannerMessage("Attempt " + attempt + "/6 submitted.", false);
                        }
                    });
                }
            } catch (IOException e) {
                uiExecutor.execute(() -> view.setBannerMessage("Failed to submit guess: " + e.getMessage(), true));
            }
        });
    }

    public void sendChatMessage(String text) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        String trimmed = text.trim();
        netExecutor.execute(() -> {
            try {
                Map<String, Object> resp = gateway.sendChat(trimmed);
                if (!JsonCodec.asBoolean(resp, "ok", false)) {
                    String err = JsonCodec.asString(resp, "error", "chat failed");
                    uiExecutor.execute(() -> view.setBannerMessage(err, true));
                }
            } catch (IOException e) {
                uiExecutor.execute(() -> view.setBannerMessage("Chat error: " + e.getMessage(), true));
            }
        });
    }

    public void requestNewRound(String adminToken) {
        netExecutor.execute(() -> {
            try {
                Map<String, Object> resp = gateway.startNewRound(adminToken);
                if (!JsonCodec.asBoolean(resp, "ok", false)) {
                    String err = JsonCodec.asString(resp, "error", "cannot start new round yet");
                    uiExecutor.execute(() -> view.setBannerMessage(err, true));
                }
            } catch (IOException e) {
                uiExecutor.execute(() -> view.setBannerMessage("New round error: " + e.getMessage(), true));
            }
        });
    }

    public void shutdown() {
        gateway.close();
        netExecutor.shutdownNow();
    }

    // ---- ClientEventListener callbacks ----

    @Override
    @SuppressWarnings("unchecked")
    public void onConnected(String host, int port, Map<String, Object> snapshot) {
        int roundNum = JsonCodec.asInt(snapshot, "round_number", 1);
        String status = JsonCodec.asString(snapshot, "status", "PLAYING");
        String user = JsonCodec.asString(snapshot, "username", "");
        String answer = JsonCodec.asString(snapshot, "answer", "");

        List<Map<String, Object>> guesses = extractMapList(snapshot.get("guesses"));
        List<String> online = extractStringList(snapshot.get("online_players"));
        List<PlayerStats> lb = extractLeaderboard(snapshot.get("leaderboard"));
        List<ChatMessage> recentChat = extractChat(snapshot.get("recent_chat"));

        synchronized (this) {
            currentRoundNumber = roundNum;
            gameStatus = status;
            committedRows = guesses.size();
            currentDraft.setLength(0);
        }

        uiExecutor.execute(() -> {
            view.setConnectionStatus("Connected as " + user + " (" + host + ":" + port + ")", true, false);
            view.clearBoard();
            for (int i = 0; i < guesses.size(); i++) {
                Map<String, Object> g = guesses.get(i);
                view.setCommittedRow(i, JsonCodec.asString(g, "word", ""), JsonCodec.asString(g, "pattern", "BBBBB"));
            }
            view.setRoundHeader(roundNum, status);
            view.setOnlinePlayers(online);
            view.setLeaderboard(lb);
            view.clearChat();
            for (ChatMessage msg : recentChat) {
                view.appendChat(msg);
            }
            boolean finished = !"PLAYING".equals(status);
            view.setNewRoundEnabled(finished);
            if ("WON".equals(status)) {
                view.setBannerMessage("Rejoined Round #" + roundNum + " (already solved: " + answer + ").", false);
            } else if ("LOST".equals(status)) {
                view.setBannerMessage("Rejoined Round #" + roundNum + " (word was " + answer + ").", true);
            } else {
                view.setBannerMessage("Joined Round #" + roundNum + "! Guess the 5-letter word.", false);
            }
        });
    }

    @Override
    public void onDisconnected(String reason, boolean willRetry) {
        synchronized (this) {
            gameStatus = "DISCONNECTED";
        }
        uiExecutor.execute(() -> {
            view.setConnectionStatus(willRetry ? "Server down — reconnecting..." : "Disconnected", false, willRetry);
            view.setNewRoundEnabled(false);
            view.setBannerMessage(willRetry
                ? "Server connection lost (" + reason + "). Retrying automatically..."
                : "Disconnected: " + reason, true);
        });
    }

    @Override
    public void onReconnecting(int attempt, int maxAttempts, long delayMs) {
        uiExecutor.execute(() -> {
            view.setConnectionStatus("Reconnecting (" + attempt + "/" + maxAttempts + ")...", false, true);
            view.setBannerMessage("Server unreachable. Retry " + attempt + "/" + maxAttempts + " in " + delayMs + " ms...", true);
        });
    }

    @Override
    public void onReconnectFailed(String reason) {
        uiExecutor.execute(() -> {
            view.setConnectionStatus("Server Down (Offline)", false, false);
            view.setBannerMessage(reason + " Click Connect when server is back.", true);
        });
    }

    @Override
    public void onChatReceived(ChatMessage message) {
        uiExecutor.execute(() -> view.appendChat(message));
    }

    @Override
    public void onPlayerJoined(String username, List<String> onlinePlayers) {
        uiExecutor.execute(() -> view.setOnlinePlayers(onlinePlayers));
    }

    @Override
    public void onPlayerLeft(String username, String reason, List<String> onlinePlayers) {
        uiExecutor.execute(() -> view.setOnlinePlayers(onlinePlayers));
    }

    @Override
    public void onPlayerProgress(String username, int roundNumber, int attempt, String pattern, String status) {
        uiExecutor.execute(() -> {
            view.appendOpponentProgress(username, roundNumber, attempt, pattern, status);
            if ("WON".equals(status)) {
                view.setNewRoundEnabled(true);
            }
        });
    }

    @Override
    public void onRoundStarted(int roundNumber, String startedBy, String previousAnswer) {
        synchronized (this) {
            currentRoundNumber = roundNumber;
            committedRows = 0;
            currentDraft.setLength(0);
            gameStatus = "PLAYING";
        }
        uiExecutor.execute(() -> {
            view.clearBoard();
            view.setRoundHeader(roundNumber, "PLAYING");
            view.setNewRoundEnabled(false);
            view.setBannerMessage("Round #" + roundNumber + " started by " + startedBy
                + " (previous word: " + previousAnswer + "). Good luck!", false);
        });
    }

    @Override
    public void onLeaderboardUpdated(List<PlayerStats> leaderboard) {
        uiExecutor.execute(() -> view.setLeaderboard(leaderboard));
    }

    // ---- Helpers ----

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> extractMapList(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    out.add((Map<String, Object>) m);
                }
            }
        }
        return out;
    }

    private static List<String> extractStringList(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    out.add(String.valueOf(item));
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<PlayerStats> extractLeaderboard(Object raw) {
        List<PlayerStats> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    out.add(PlayerStats.fromMap((Map<String, Object>) m));
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<ChatMessage> extractChat(Object raw) {
        List<ChatMessage> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    out.add(ChatMessage.fromMap((Map<String, Object>) m));
                }
            }
        }
        return out;
    }
}
