package wordle.client;

import wordle.common.ChatMessage;
import wordle.common.PlayerStats;

import java.util.List;
import java.util.Map;

/**
 * Callback listener receiving asynchronous push events and lifecycle notifications
 * from ClientGateway (Interface Boundary #3: Client -> GUI).
 */
public interface ClientEventListener {
    default void onConnected(String host, int port, Map<String, Object> joinSnapshot) {}
    default void onDisconnected(String reason, boolean willRetry) {}
    default void onReconnecting(int attempt, int maxAttempts, long delayMs) {}
    default void onReconnectFailed(String reason) {}
    default void onChatReceived(ChatMessage message) {}
    default void onPlayerJoined(String username, List<String> onlinePlayers) {}
    default void onPlayerLeft(String username, String reason, List<String> onlinePlayers) {}
    default void onPlayerProgress(String username, int roundNumber, int attempt, String pattern, String status) {}
    default void onRoundStarted(int roundNumber, String startedBy, String previousAnswer) {}
    default void onLeaderboardUpdated(List<PlayerStats> leaderboard) {}
}
