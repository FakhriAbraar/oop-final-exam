package wordle.server;

import java.util.Map;

/**
 * Push-delivery abstraction for sending server-initiated events to a connected client.
 * Decouples GameCoordinator and ProtocolSession from raw Socket I/O so protocol
 * logic can be unit-tested without sockets.
 */
@FunctionalInterface
public interface ClientSink {
    void send(Map<String, Object> payload);
}
