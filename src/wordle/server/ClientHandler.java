package wordle.server;

import wordle.common.JsonCodec;
import wordle.common.ProtocolConstants;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Per-client worker task running on the server's thread pool.
 * Handles bounded UTF-8 line reading, thread-safe socket writes, exception handling
 * for vanished/crashed clients, and guaranteed cleanup in finally.
 */
public final class ClientHandler implements Runnable {
    private static final class LineTooLongException extends IOException {
        LineTooLongException() {
            super("request too long");
        }
    }

    private final int clientId;
    private final Socket socket;
    private final GameCoordinator coordinator;
    private final Runnable onFinished;
    private final boolean verbose;
    private final long simulatedDelayMs;
    private final Object writeLock = new Object();

    private PrintWriter out;

    public ClientHandler(int clientId, Socket socket, GameCoordinator coordinator,
                         Runnable onFinished, boolean verbose, long simulatedDelayMs) {
        this.clientId = clientId;
        this.socket = socket;
        this.coordinator = coordinator;
        this.onFinished = onFinished;
        this.verbose = verbose;
        this.simulatedDelayMs = simulatedDelayMs;
    }

    @Override
    public void run() {
        ProtocolSession session = null;
        String disconnectReason = "connection closed";
        try {
            socket.setSoTimeout(ProtocolConstants.SERVER_SOCKET_READ_TIMEOUT_MS);
            BufferedReader in = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new PrintWriter(
                new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);

            session = new ProtocolSession(coordinator, this::sendJson);
            log("client #" + clientId + " connected from " + socket.getRemoteSocketAddress());

            // Greet client upon TCP connect
            sendJson(session.welcomeEvent());

            while (!session.isClosed() && !socket.isClosed()) {
                String line;
                try {
                    line = readLimitedLine(in, ProtocolConstants.MAX_LINE_LENGTH);
                } catch (LineTooLongException e) {
                    sendJson(ProtocolSession.errorResponse(null, "request too long"));
                    disconnectReason = "request too long";
                    log("client #" + clientId + ": refused oversized line");
                    break;
                }
                if (line == null) {
                    disconnectReason = "client vanished (EOF)";
                    break;
                }
                if (simulatedDelayMs > 0) {
                    try {
                        Thread.sleep(simulatedDelayMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        disconnectReason = "server shutting down";
                        break;
                    }
                }
                Map<String, Object> response = session.processLine(line);
                sendJson(response);
                log("client #" + clientId + " (" + safeUser(session) + ") -> ok=" + response.get("ok"));
            }
            if (session.isClosed()) {
                disconnectReason = null;
            }
        } catch (SocketTimeoutException e) {
            disconnectReason = "idle timeout";
            log("client #" + clientId + " timed out: " + e.getMessage());
        } catch (IOException e) {
            disconnectReason = "connection lost";
            log("client #" + clientId + " connection error: " + e.getMessage());
        } catch (Exception e) {
            disconnectReason = "server error";
            log("client #" + clientId + " unexpected error: " + e.getMessage());
        } finally {
            if (session != null && !session.isClosed()) {
                session.onDisconnect(disconnectReason);
            }
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            onFinished.run();
            log("client #" + clientId + " disconnected");
        }
    }

    private void sendJson(Map<String, Object> payload) {
        String encoded = JsonCodec.stringify(payload);
        synchronized (writeLock) {
            if (out != null && !socket.isClosed()) {
                out.println(encoded);
            }
        }
    }

    /**
     * Reads one newline-terminated line with a strict upper bound so a malicious or
     * broken client cannot exhaust server memory by sending gigabytes without '\n'.
     */
    private static String readLimitedLine(BufferedReader reader, int maxChars) throws IOException {
        StringBuilder sb = new StringBuilder();
        int ch;
        while ((ch = reader.read()) != -1) {
            if (ch == '\n') {
                return sb.toString();
            }
            if (ch == '\r') {
                continue;
            }
            if (sb.length() >= maxChars) {
                throw new LineTooLongException();
            }
            sb.append((char) ch);
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private String safeUser(ProtocolSession session) {
        return session.getUsername() == null ? "guest" : session.getUsername();
    }

    private void log(String message) {
        if (verbose) {
            System.out.println("[SERVER] " + message);
        }
    }
}
