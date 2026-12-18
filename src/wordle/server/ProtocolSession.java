package wordle.server;

import wordle.common.JsonCodec;
import wordle.common.ProtocolConstants;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pure per-connection protocol state machine (decoupled from sockets for standalone unit testing).
 *
 * States:
 *   CONNECTED -> (join) -> IN_LOBBY -> (bye) -> CLOSED
 *   CONNECTED -> (bye) -> CLOSED
 */
public final class ProtocolSession {
    public enum State {
        CONNECTED,
        IN_LOBBY,
        CLOSED
    }

    private final GameCoordinator coordinator;
    private final ClientSink sink;
    private State state = State.CONNECTED;
    private String username;

    public ProtocolSession(GameCoordinator coordinator, ClientSink sink) {
        this.coordinator = coordinator;
        this.sink = sink;
    }

    public State getState() {
        return state;
    }

    public String getUsername() {
        return username;
    }

    public boolean isClosed() {
        return state == State.CLOSED;
    }

    public Map<String, Object> welcomeEvent() {
        return JsonCodec.object(
            "type", ProtocolConstants.TYPE_EVENT,
            "event", ProtocolConstants.EVT_WELCOME,
            "version", ProtocolConstants.PROTOCOL_VERSION,
            "server", ProtocolConstants.SERVER_NAME,
            "message", "Welcome to Wordle Arena! Send {\"cmd\":\"join\",\"username\":\"YourName\"} to begin."
        );
    }

    /**
     * Processes one raw JSON line from the client and returns the JSON response map.
     */
    public Map<String, Object> processLine(String rawLine) {
        if (state == State.CLOSED) {
            return errorResponse(null, "session closed");
        }
        Map<String, Object> req;
        try {
            req = JsonCodec.parseObject(rawLine);
        } catch (IllegalArgumentException e) {
            return errorResponse(null, "malformed request");
        }

        String reqId = JsonCodec.asString(req, "req_id", null);
        String cmd = JsonCodec.asString(req, "cmd", "").trim().toLowerCase();
        if (cmd.isEmpty()) {
            return errorResponse(reqId, "missing cmd");
        }

        try {
            return switch (cmd) {
                case ProtocolConstants.CMD_PING -> okResponse(reqId, JsonCodec.object(
                    "reply", "pong",
                    "server", ProtocolConstants.SERVER_NAME,
                    "online_count", coordinator.getOnlineCount()
                ));
                case ProtocolConstants.CMD_BYE -> handleBye(reqId);
                case ProtocolConstants.CMD_JOIN -> handleJoin(reqId, req);
                case ProtocolConstants.CMD_GUESS -> requireJoined(reqId, () ->
                    okResponse(reqId, coordinator.submitGuess(username, JsonCodec.asString(req, "word", ""))));
                case ProtocolConstants.CMD_CHAT -> requireJoined(reqId, () ->
                    okResponse(reqId, JsonCodec.object("chat", coordinator.postChat(username, JsonCodec.asString(req, "message", "")))));
                case ProtocolConstants.CMD_LEADERBOARD -> requireJoined(reqId, () ->
                    okResponse(reqId, JsonCodec.object("leaderboard", coordinator.getLeaderboardMaps(15))));
                case ProtocolConstants.CMD_STATE -> requireJoined(reqId, () ->
                    okResponse(reqId, coordinator.getStateFor(username)));
                case ProtocolConstants.CMD_NEW_ROUND -> requireJoined(reqId, () ->
                    okResponse(reqId, coordinator.startNewRound(
                        username,
                        JsonCodec.asString(req, "token", null),
                        JsonCodec.asString(req, "word", null)
                    )));
                default -> errorResponse(reqId, "unknown command: " + cmd);
            };
        } catch (IllegalArgumentException | IllegalStateException e) {
            return errorResponse(reqId, e.getMessage());
        }
    }

    public void onDisconnect(String reason) {
        if (state == State.IN_LOBBY && username != null) {
            coordinator.leavePlayer(username, reason);
        }
        state = State.CLOSED;
    }

    private Map<String, Object> handleJoin(String reqId, Map<String, Object> req) {
        if (state == State.IN_LOBBY) {
            return errorResponse(reqId, "already joined as " + username);
        }
        String requestedUser = JsonCodec.asString(req, "username", "");
        Map<String, Object> snapshot = coordinator.joinPlayer(requestedUser, sink);
        this.username = JsonCodec.asString(snapshot, "username", requestedUser);
        this.state = State.IN_LOBBY;
        return okResponse(reqId, snapshot);
    }

    private Map<String, Object> handleBye(String reqId) {
        if (state == State.IN_LOBBY && username != null) {
            coordinator.leavePlayer(username, null);
        }
        state = State.CLOSED;
        return okResponse(reqId, JsonCodec.object("reply", "goodbye"));
    }

    @FunctionalInterface
    private interface Action {
        Map<String, Object> run();
    }

    private Map<String, Object> requireJoined(String reqId, Action action) {
        if (state != State.IN_LOBBY) {
            return errorResponse(reqId, "must join first");
        }
        return action.run();
    }

    public static Map<String, Object> okResponse(String reqId, Map<String, Object> fields) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", ProtocolConstants.TYPE_RESPONSE);
        if (reqId != null) {
            map.put("req_id", reqId);
        }
        map.put("ok", true);
        if (fields != null) {
            map.putAll(fields);
        }
        return map;
    }

    public static Map<String, Object> errorResponse(String reqId, String error) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", ProtocolConstants.TYPE_RESPONSE);
        if (reqId != null) {
            map.put("req_id", reqId);
        }
        map.put("ok", false);
        map.put("error", error == null ? "internal error" : error);
        return map;
    }
}
