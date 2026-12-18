package wordle.server;

import wordle.common.ProtocolConstants;
import wordle.db.RepositoryFactory;
import wordle.db.WordleRepository;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Scanner;

/**
 * CLI entry point for running the Wordle Arena Server.
 *
 * Usage:
 *   java -cp out wordle.server.WordleServerMain [--host 127.0.0.1] [--port 5060]
 *        [--db file|sqlite] [--data-dir data] [--threads 32] [--simulate-delay-ms 0]
 */
public final class WordleServerMain {
    public static void main(String[] args) throws Exception {
        String host = ProtocolConstants.DEFAULT_HOST;
        int port = ProtocolConstants.DEFAULT_PORT;
        String dbMode = "file";
        Path dataDir = Paths.get("data");
        int threads = 32;
        long delayMs = 0;
        String fixedWord = null;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--host" -> host = args[++i];
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--db" -> dbMode = args[++i];
                case "--data-dir" -> dataDir = Paths.get(args[++i]);
                case "--threads" -> threads = Integer.parseInt(args[++i]);
                case "--simulate-delay-ms" -> delayMs = Long.parseLong(args[++i]);
                case "--word" -> fixedWord = args[++i];
                case "--help", "-h" -> {
                    printUsage();
                    return;
                }
                default -> {
                    // Positional port shorthand: java WordleServerMain 5060
                    if (args[i].matches("\\d+")) {
                        port = Integer.parseInt(args[i]);
                    }
                }
            }
        }

        String adminToken = System.getenv(ProtocolConstants.ADMIN_TOKEN_ENV);
        WordleRepository repo = RepositoryFactory.create(dbMode, dataDir);
        WordleServer server = new WordleServer(host, repo, adminToken, fixedWord, threads, true, delayMs);

        Runtime.getRuntime().addShutdownHook(new Thread(server::stop, "wordle-shutdown"));
        int boundPort = server.start(port);
        System.out.println("[SERVER] Database backend: " + dbMode + " (dir=" + dataDir.toAbsolutePath() + ")");
        System.out.println("[SERVER] Active round #" + server.getCoordinator().getCurrentRoundNumber());
        System.out.println("[SERVER] Type 'status', 'stop', or press Ctrl+C to shut down.");

        try (Scanner scanner = new Scanner(System.in)) {
            while (server.isRunning() && scanner.hasNextLine()) {
                String cmd = scanner.nextLine().trim().toLowerCase();
                if ("stop".equals(cmd) || "quit".equals(cmd) || "exit".equals(cmd)) {
                    break;
                } else if ("status".equals(cmd)) {
                    System.out.println("[SERVER] Port=" + boundPort
                        + ", Online=" + server.getCoordinator().getOnlineCount()
                        + ", Round=#" + server.getCoordinator().getCurrentRoundNumber());
                }
            }
        }
        server.stop();
    }

    private static void printUsage() {
        System.out.println("""
            Wordle Arena Server
            Options:
              --host <addr>             Bind address (default 127.0.0.1; use 0.0.0.0 for LAN)
              --port <num>              TCP port (default 5060)
              --db <file|sqlite>        Storage backend (default file)
              --data-dir <path>         Directory for persistent data (default data)
              --threads <num>           Worker thread pool size (default 32)
              --simulate-delay-ms <ms>  Artificial latency per request for single-device WAN testing
            Environment:
              WORDLE_ADMIN_TOKEN        Optional admin token for forcing new rounds
            """);
    }
}
