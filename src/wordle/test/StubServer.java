package wordle.test;

import wordle.common.JsonCodec;
import wordle.common.ProtocolConstants;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Minimal fake TCP Server stub used to test WordleClient independently of WordleServer.
 */
public final class StubServer implements AutoCloseable {
    private final ServerSocket serverSocket;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final boolean dropAfterFirstGuess;
    private final Thread thread;

    public StubServer(boolean dropAfterFirstGuess) throws IOException {
        this.dropAfterFirstGuess = dropAfterFirstGuess;
        this.serverSocket = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
        this.thread = new Thread(this::serve, "stub-server");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    public int getPort() {
        return serverSocket.getLocalPort();
    }

    private void serve() {
        while (running.get()) {
            try (Socket s = serverSocket.accept();
                 BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                 PrintWriter out = new PrintWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true)) {

                out.println(JsonCodec.stringify(JsonCodec.object(
                    "type", ProtocolConstants.TYPE_EVENT,
                    "event", ProtocolConstants.EVT_WELCOME,
                    "server", "StubServer"
                )));

                String line;
                while (running.get() && (line = in.readLine()) != null) {
                    Map<String, Object> req = JsonCodec.parseObject(line);
                    String reqId = JsonCodec.asString(req, "req_id", null);
                    String cmd = JsonCodec.asString(req, "cmd", "");

                    switch (cmd) {
                        case ProtocolConstants.CMD_JOIN -> out.println(JsonCodec.stringify(JsonCodec.object(
                            "type", ProtocolConstants.TYPE_RESPONSE,
                            "req_id", reqId,
                            "ok", true,
                            "username", JsonCodec.asString(req, "username", "StubUser"),
                            "round_number", 7,
                            "status", "PLAYING",
                            "guesses", List.of(),
                            "online_players", List.of(JsonCodec.asString(req, "username", "StubUser")),
                            "leaderboard", List.of(),
                            "recent_chat", List.of()
                        )));
                        case ProtocolConstants.CMD_PING -> {
                            // Push an asynchronous chat event BEFORE sending the ping response
                            // to verify WordleClient demultiplexes events and responses cleanly!
                            out.println(JsonCodec.stringify(JsonCodec.object(
                                "type", ProtocolConstants.TYPE_EVENT,
                                "event", ProtocolConstants.EVT_CHAT,
                                "timestamp", System.currentTimeMillis(),
                                "sender", "StubBot",
                                "text", "interleaved event",
                                "system", false
                            )));
                            out.println(JsonCodec.stringify(JsonCodec.object(
                                "type", ProtocolConstants.TYPE_RESPONSE,
                                "req_id", reqId,
                                "ok", true,
                                "reply", "pong",
                                "server", "StubServer"
                            )));
                        }
                        case ProtocolConstants.CMD_GUESS -> {
                            if (dropAfterFirstGuess) {
                                return; // Abruptly close socket to simulate server crash!
                            }
                            out.println(JsonCodec.stringify(JsonCodec.object(
                                "type", ProtocolConstants.TYPE_RESPONSE,
                                "req_id", reqId,
                                "ok", true,
                                "word", JsonCodec.asString(req, "word", "CRANE"),
                                "pattern", "GGGGG",
                                "attempt", 1,
                                "status", "WON",
                                "answer", "CRANE"
                            )));
                        }
                        default -> out.println(JsonCodec.stringify(JsonCodec.object(
                            "type", ProtocolConstants.TYPE_RESPONSE,
                            "req_id", reqId,
                            "ok", true,
                            "reply", "stub-ok"
                        )));
                    }
                }
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public void close() {
        running.set(false);
        try {
            serverSocket.close();
        } catch (IOException ignored) {
        }
    }
}
