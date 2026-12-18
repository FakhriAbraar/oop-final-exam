package wordle.common;

/**
 * Shared protocol constants agreed upon by Server, Client, DB, and GUI components.
 */
public final class ProtocolConstants {
    private ProtocolConstants() {}

    public static final String PROTOCOL_VERSION = "1.0";
    public static final String SERVER_NAME = "WordleArena-Java";

    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 5060;

    public static final int MAX_LINE_LENGTH = 1024;
    public static final int MAX_CHAT_LENGTH = 200;
    public static final int MAX_USERNAME_LENGTH = 20;
    public static final int WORD_LENGTH = 5;
    public static final int MAX_ATTEMPTS = 6;

    public static final int CONNECT_TIMEOUT_MS = 3000;
    public static final int REQUEST_TIMEOUT_MS = 5000;
    public static final int SERVER_SOCKET_READ_TIMEOUT_MS = 600_000;
    public static final int SERVER_ACCEPT_TIMEOUT_MS = 300;

    public static final String ADMIN_TOKEN_ENV = "WORDLE_ADMIN_TOKEN";

    // Commands (Client -> Server)
    public static final String CMD_PING = "ping";
    public static final String CMD_JOIN = "join";
    public static final String CMD_GUESS = "guess";
    public static final String CMD_CHAT = "chat";
    public static final String CMD_LEADERBOARD = "leaderboard";
    public static final String CMD_STATE = "state";
    public static final String CMD_NEW_ROUND = "new_round";
    public static final String CMD_BYE = "bye";

    // Message types (Server -> Client)
    public static final String TYPE_RESPONSE = "response";
    public static final String TYPE_EVENT = "event";

    // Event names (Server -> Client push)
    public static final String EVT_WELCOME = "welcome";
    public static final String EVT_CHAT = "chat";
    public static final String EVT_PLAYER_JOINED = "player_joined";
    public static final String EVT_PLAYER_LEFT = "player_left";
    public static final String EVT_PLAYER_PROGRESS = "player_progress";
    public static final String EVT_ROUND_STARTED = "round_started";
    public static final String EVT_LEADERBOARD_UPDATED = "leaderboard_updated";
}
