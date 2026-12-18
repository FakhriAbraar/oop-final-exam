package wordle.client;

import java.io.Closeable;
import java.io.IOException;
import java.util.Map;

/**
 * Interface Boundary #3 (Client Proxy <-> GUI Controller).
 * Hides socket I/O and wire format from the GUI, enabling independent GUI testing
 * with StubClientGateway.
 */
public interface ClientGateway extends Closeable {
    void setEventListener(ClientEventListener listener);

    Map<String, Object> connectAndJoin(String host, int port, String username, boolean autoReconnect) throws IOException;

    Map<String, Object> ping() throws IOException;

    Map<String, Object> submitGuess(String word) throws IOException;

    Map<String, Object> sendChat(String message) throws IOException;

    Map<String, Object> requestLeaderboard() throws IOException;

    Map<String, Object> requestState() throws IOException;

    Map<String, Object> startNewRound(String adminToken) throws IOException;

    void disconnectGracefully();

    boolean isConnected();

    @Override
    void close();
}
