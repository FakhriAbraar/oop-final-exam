package wordle.client;

import wordle.common.ChatMessage;
import wordle.common.JsonCodec;
import wordle.common.PlayerStats;
import wordle.common.ProtocolConstants;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntConsumer;

/**
 * Component 3: Socket-based Client Proxy implementing ClientGateway.
 *
 * Responsibilities:
 *  - Encapsulates TCP Socket, UTF-8 framing, and JSON-lines serialization.
 *  - Runs a background reader thread to demultiplex responses (matched by req_id) and push events.
 *  - Applies connect timeouts and request timeouts on every blocking operation.
 *  - Detects server outage immediately and optionally reconnects with exponential backoff.
 */
public final class WordleClient implements ClientGateway {
    private static final int DEFAULT_RECONNECT_ATTEMPTS = 8;
    private static final long INITIAL_BACKOFF_MS = 250;

    private final AtomicLong reqCounter = new AtomicLong(0);
    private final Map<String, CompletableFuture<Map<String, Object>>> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final AtomicBoolean manualClose = new AtomicBoolean(false);
    private final AtomicBoolean reconnecting = new AtomicBoolean(false);
    private final Object writeLock = new Object();

    private volatile ClientEventListener listener = new ClientEventListener() {};
    private volatile String host;
    private volatile int port;
    private volatile String username;
    private volatile boolean autoReconnectEnabled;

    private Socket socket;
    private BufferedReader in;
    private PrintWriter out;
    private Thread readerThread;

    public WordleClient() {}

    /**
     * Convenience constructor that opens a raw TCP connection immediately (without joining yet).
     */
    public WordleClient(String host, int port) throws IOException {
        openSocket(host, port);
    }

    /**
     * Connects to the server with exponential backoff retries (initialDelayMs, 2x, 4x, ...).
     */
    public static WordleClient connectWithRetry(String host, int port, int maxAttempts,
                                                long initialDelayMs, IntConsumer afterFailure)
        throws IOException, InterruptedException {
        long delay = Math.max(50, initialDelayMs);
        for (int attempt = 1; ; attempt++) {
            try {
                return new WordleClient(host, port);
            } catch (IOException e) {
                if (attempt >= maxAttempts) {
                    throw e;
                }
                if (afterFailure != null) {
                    afterFailure.accept(attempt);
                }
                Thread.sleep(delay);
                delay *= 2;
            }
        }
    }

    @Override
    public void setEventListener(ClientEventListener listener) {
        this.listener = (listener == null) ? new ClientEventListener() {} : listener;
    }

    public synchronized void openSocket(String host, int port) throws IOException {
        closeTransportOnly();
        this.host = host;
        this.port = port;
        this.manualClose.set(false);

        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), ProtocolConstants.CONNECT_TIMEOUT_MS);
        this.socket = s;
        this.in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
        this.out = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true);
        this.connected.set(true);

        readerThread = new Thread(this::readLoop, "wordle-client-reader");
        readerThread.setDaemon(true);
        readerThread.start();
    }

    @Override
    public Map<String, Object> connectAndJoin(String host, int port, String username, boolean autoReconnect)
        throws IOException {
        this.username = username;
        this.autoReconnectEnabled = autoReconnect;
        openSocket(host, port);
        Map<String, Object> resp = sendCommand(JsonCodec.object(
            "cmd", ProtocolConstants.CMD_JOIN,
            "username", username
        ));
        if (!JsonCodec.asBoolean(resp, "ok", false)) {
            String err = JsonCodec.asString(resp, "error", "join failed");
            disconnectGracefully();
            throw new ClientException(err);
        }
        listener.onConnected(host, port, resp);
        return resp;
    }

    @Override
    public Map<String, Object> ping() throws IOException {
        return sendCommand(JsonCodec.object("cmd", ProtocolConstants.CMD_PING));
    }

    @Override
    public Map<String, Object> submitGuess(String word) throws IOException {
        return sendCommand(JsonCodec.object("cmd", ProtocolConstants.CMD_GUESS, "word", word));
    }

    @Override
    public Map<String, Object> sendChat(String message) throws IOException {
        return sendCommand(JsonCodec.object("cmd", ProtocolConstants.CMD_CHAT, "message", message));
    }

    @Override
    public Map<String, Object> requestLeaderboard() throws IOException {
        return sendCommand(JsonCodec.object("cmd", ProtocolConstants.CMD_LEADERBOARD));
    }

    @Override
    public Map<String, Object> requestState() throws IOException {
        return sendCommand(JsonCodec.object("cmd", ProtocolConstants.CMD_STATE));
    }

    @Override
    public Map<String, Object> startNewRound(String adminToken) throws IOException {
        Map<String, Object> req = JsonCodec.object("cmd", ProtocolConstants.CMD_NEW_ROUND);
        if (adminToken != null && !adminToken.isBlank()) {
            req.put("token", adminToken);
        }
        return sendCommand(req);
    }

    public Map<String, Object> sendCommand(Map<String, Object> request) throws IOException {
        if (!connected.get()) {
            throw new ClientException("Not connected to server");
        }
        String reqId = "r-" + reqCounter.incrementAndGet();
        request.put("req_id", reqId);
        CompletableFuture<Map<String, Object>> future = new CompletableFuture<>();
        pending.put(reqId, future);

        String wire = JsonCodec.stringify(request);
        synchronized (writeLock) {
            if (out == null || socket == null || socket.isClosed()) {
                pending.remove(reqId);
                throw new ClientException("Connection is closed");
            }
            out.println(wire);
            if (out.checkError()) {
                pending.remove(reqId);
                throw new ClientException("Failed to write to server");
            }
        }
        return awaitFuture(reqId, future);
    }

    /**
     * Sends a raw text line directly over the socket (for cross-testing malformed/oversized inputs).
     */
    public Map<String, Object> sendRaw(String rawLine) throws IOException {
        if (!connected.get()) {
            throw new ClientException("Not connected to server");
        }
        String syntheticId = "__raw_" + reqCounter.incrementAndGet();
        CompletableFuture<Map<String, Object>> future = new CompletableFuture<>();
        pending.put(syntheticId, future);
        synchronized (writeLock) {
            if (out == null || socket == null || socket.isClosed()) {
                pending.remove(syntheticId);
                throw new ClientException("Connection is closed");
            }
            out.println(rawLine);
        }
        return awaitFuture(syntheticId, future);
    }

    private Map<String, Object> awaitFuture(String reqId, CompletableFuture<Map<String, Object>> future)
        throws IOException {
        try {
            return future.get(ProtocolConstants.REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.remove(reqId);
            throw new ClientException("Server did not respond within " + ProtocolConstants.REQUEST_TIMEOUT_MS + " ms", e);
        } catch (InterruptedException e) {
            pending.remove(reqId);
            Thread.currentThread().interrupt();
            throw new ClientException("Request interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) {
                throw io;
            }
            throw new ClientException(cause == null ? "Request failed" : cause.getMessage(), cause);
        }
    }

    private void readLoop() {
        String dropReason = "server closed the connection";
        try {
            String line;
            while (connected.get() && (line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                Map<String, Object> msg;
                try {
                    msg = JsonCodec.parseObject(line);
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                String type = JsonCodec.asString(msg, "type", ProtocolConstants.TYPE_RESPONSE);
                if (ProtocolConstants.TYPE_EVENT.equals(type)) {
                    dispatchEvent(msg);
                } else {
                    dispatchResponse(msg);
                }
            }
        } catch (IOException e) {
            dropReason = e.getMessage() == null ? "connection lost" : e.getMessage();
        } finally {
            boolean wasConnected = connected.getAndSet(false);
            failAllPending(new ClientException("Connection lost: " + dropReason));
            if (wasConnected && !manualClose.get()) {
                boolean willRetry = autoReconnectEnabled && username != null;
                listener.onDisconnected(dropReason, willRetry);
                if (willRetry) {
                    startAutoReconnectLoop();
                }
            }
        }
    }

    private void dispatchResponse(Map<String, Object> msg) {
        String reqId = JsonCodec.asString(msg, "req_id", null);
        if (reqId != null) {
            CompletableFuture<Map<String, Object>> f = pending.remove(reqId);
            if (f != null) {
                f.complete(msg);
                return;
            }
        }
        // Fallback for responses without req_id (e.g., malformed JSON or minimal stub servers)
        for (String key : pending.keySet()) {
            CompletableFuture<Map<String, Object>> f = pending.remove(key);
            if (f != null) {
                f.complete(msg);
                return;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void dispatchEvent(Map<String, Object> msg) {
        String event = JsonCodec.asString(msg, "event", "");
        switch (event) {
            case ProtocolConstants.EVT_CHAT -> listener.onChatReceived(ChatMessage.fromMap(msg));
            case ProtocolConstants.EVT_PLAYER_JOINED -> {
                String user = JsonCodec.asString(msg, "username", "");
                List<String> online = extractStringList(msg.get("online_players"));
                listener.onPlayerJoined(user, online);
            }
            case ProtocolConstants.EVT_PLAYER_LEFT -> {
                String user = JsonCodec.asString(msg, "username", "");
                String reason = JsonCodec.asString(msg, "reason", "left");
                List<String> online = extractStringList(msg.get("online_players"));
                listener.onPlayerLeft(user, reason, online);
            }
            case ProtocolConstants.EVT_PLAYER_PROGRESS -> listener.onPlayerProgress(
                JsonCodec.asString(msg, "username", ""),
                JsonCodec.asInt(msg, "round_number", 1),
                JsonCodec.asInt(msg, "attempt", 0),
                JsonCodec.asString(msg, "pattern", ""),
                JsonCodec.asString(msg, "status", "PLAYING")
            );
            case ProtocolConstants.EVT_ROUND_STARTED -> listener.onRoundStarted(
                JsonCodec.asInt(msg, "round_number", 1),
                JsonCodec.asString(msg, "started_by", ""),
                JsonCodec.asString(msg, "previous_answer", "")
            );
            case ProtocolConstants.EVT_LEADERBOARD_UPDATED -> {
                Object rawLb = msg.get("leaderboard");
                List<PlayerStats> stats = new ArrayList<>();
                if (rawLb instanceof List<?> list) {
                    for (Object item : list) {
                        if (item instanceof Map<?, ?> m) {
                            stats.add(PlayerStats.fromMap((Map<String, Object>) m));
                        }
                    }
                }
                listener.onLeaderboardUpdated(stats);
            }
            default -> {
                // Welcome or future events ignored safely
            }
        }
    }

    private static List<String> extractStringList(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o != null) {
                    out.add(String.valueOf(o));
                }
            }
        }
        return out;
    }

    private void startAutoReconnectLoop() {
        if (!reconnecting.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(() -> {
            long delay = INITIAL_BACKOFF_MS;
            try {
                for (int attempt = 1; attempt <= DEFAULT_RECONNECT_ATTEMPTS && !manualClose.get(); attempt++) {
                    listener.onReconnecting(attempt, DEFAULT_RECONNECT_ATTEMPTS, delay);
                    Thread.sleep(delay);
                    if (manualClose.get()) {
                        return;
                    }
                    try {
                        connectAndJoin(host, port, username, true);
                        return; // Reconnected successfully!
                    } catch (IOException ignored) {
                        delay = Math.min(delay * 2, 4000);
                    }
                }
                if (!manualClose.get()) {
                    listener.onReconnectFailed("Server unreachable after " + DEFAULT_RECONNECT_ATTEMPTS + " attempts.");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                reconnecting.set(false);
            }
        }, "wordle-client-reconnect");
        t.setDaemon(true);
        t.start();
    }

    private void failAllPending(IOException error) {
        for (String key : pending.keySet()) {
            CompletableFuture<Map<String, Object>> f = pending.remove(key);
            if (f != null) {
                f.completeExceptionally(error);
            }
        }
    }

    @Override
    public void disconnectGracefully() {
        manualClose.set(true);
        if (connected.get()) {
            try {
                sendCommand(JsonCodec.object("cmd", ProtocolConstants.CMD_BYE));
            } catch (IOException ignored) {
            }
        }
        closeTransportOnly();
        listener.onDisconnected("disconnected by user", false);
    }

    /**
     * Abruptly closes the socket without sending 'bye' (used to simulate client crash in tests).
     */
    public void abortConnectionForTest() {
        manualClose.set(true);
        closeTransportOnly();
    }

    private synchronized void closeTransportOnly() {
        connected.set(false);
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
        }
        socket = null;
        in = null;
        out = null;
    }

    @Override
    public boolean isConnected() {
        return connected.get();
    }

    @Override
    public void close() {
        manualClose.set(true);
        closeTransportOnly();
    }
}
