package wordle.test;

import wordle.client.ClientEventListener;
import wordle.client.WordleClient;
import wordle.common.ChatMessage;
import wordle.common.JsonCodec;
import wordle.common.PlayerStats;
import wordle.common.ProtocolConstants;
import wordle.common.WordleEngine;
import wordle.db.FileWordleRepository;
import wordle.db.WordleRepository;
import wordle.gui.RecordingView;
import wordle.gui.WordleController;
import wordle.server.GameCoordinator;
import wordle.server.ProtocolSession;
import wordle.server.WordleServer;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Automated Test Suite covering:
 *  1. Unit tests (WordleEngine, JsonCodec, ProtocolSession without sockets)
 *  2. Cross-interface tests (Repository contract, StubServer -> Client, StubClientGateway -> GUI MVC, Client -> Server)
 *  3. Multithreaded concurrency tests (20 concurrent clients, 10 concurrent leaderboard updates)
 *  4. Failure & exception handling tests (server down, exponential backoff retry, mid-session
 *     server restart + auto-reconnect, abrupt client crash cleanup & peer notification)
 *  5. Database persistence across server restart
 *
 * Run: java -cp out wordle.test.WordleTestSuite
 */
public final class WordleTestSuite {
    private static final String ADMIN_TOKEN = "test-admin-secret";
    private static int passed = 0;
    private static int failed = 0;

    @FunctionalInterface
    private interface TestCase {
        void run() throws Exception;
    }

    public static void main(String[] args) {
        System.out.println("============================================================");
        System.out.println("  WORDLE ARENA - AUTOMATED TEST SUITE");
        System.out.println("============================================================");

        // --- 1. UNIT TESTS (NO NETWORK) ---
        runTest("[Unit] WordleEngine exact, misplaced, and duplicate-letter rules", WordleTestSuite::testWordleEngine);
        runTest("[Unit] JsonCodec round-trip, escaping, and malformed rejection", WordleTestSuite::testJsonCodec);
        runTest("[Unit] ProtocolSession state machine standalone (no sockets)", WordleTestSuite::testProtocolSessionStandalone);

        // --- 2. CROSS-INTERFACE STUB TESTS ---
        runTest("[Cross: Server->DB] WordleRepository contract, sorting, streak reset, and reload", WordleTestSuite::testRepositoryContractAndReload);
        runTest("[Cross: Server->Client] WordleClient against StubServer (interleaved events)", WordleTestSuite::testClientAgainstStubServer);
        runTest("[Cross: Server->Client] WordleClient detects abrupt StubServer drop cleanly", WordleTestSuite::testClientDetectsStubServerDrop);
        runTest("[Cross: Client->GUI] WordleController + RecordingView against StubClientGateway", WordleTestSuite::testGuiControllerWithStub);
        runTest("[Cross: Client->Server] Malformed JSON, unknown cmd, oversized line (>1024) refused", WordleTestSuite::testServerInputValidationAndLimits);
        runTest("[Cross: Client->Server] Wordle gameplay, non-spoiling progress broadcast, and admin new_round", WordleTestSuite::testGameplayAndChatBroadcast);

        // --- 3. MULTITHREADED CONCURRENCY TESTS ---
        runTest("[Concurrency] 20 simultaneous clients join, guess, and chat without error", WordleTestSuite::testTwentyConcurrentClients);
        runTest("[Concurrency] 10 clients finish simultaneously with zero lost DB updates", WordleTestSuite::testConcurrentLeaderboardUpdates);

        // --- 4. FAILURE & EXCEPTION HANDLING TESTS ---
        runTest("[Failure] Stopped server gives ConnectException immediately (no hang)", WordleTestSuite::testStoppedServerRefusesConnection);
        runTest("[Failure] Exponential backoff connectWithRetry succeeds when server appears on attempt 4", WordleTestSuite::testConnectWithRetryBackoff);
        runTest("[Failure] Client abrupt crash triggers server cleanup and notifies remaining players", WordleTestSuite::testAbruptClientCrashNotifiesOthers);
        runTest("[Failure + Persistence] Server restarts mid-session; client auto-reconnects and DB data survives", WordleTestSuite::testServerRestartRecoveryAndPersistence);

        System.out.println("============================================================");
        System.out.println("TOTAL: " + (passed + failed) + " checks | PASSED: " + passed + " | FAILED: " + failed);
        System.out.println("============================================================");
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ---- 1. Unit Tests ----

    private static void testWordleEngine() {
        expect("GGGGG", WordleEngine.evaluate("CRANE", "crane"));
        expect("BBBBB", WordleEngine.evaluate("CRANE", "PLUMB"));
        // Duplicate-letter edge cases (official Wordle semantics)
        expect("GBGGB", WordleEngine.evaluate("SPEED", "STEER"));
        expect("YYBBB", WordleEngine.evaluate("SPEED", "EERIE")); // only two E's in SPEED
        expect("BYGYY", WordleEngine.evaluate("ABBEY", "KEBAB"));
        // Invalid inputs rejected
        expectThrows(() -> WordleEngine.evaluate("CRANE", "CAT"), "too short");
        expectThrows(() -> WordleEngine.evaluate("CRANE", "12345"), "digits rejected");
        expectThrows(() -> WordleEngine.evaluate("CRANE", "CRAN!"), "symbol rejected");
    }

    private static void testJsonCodec() {
        Map<String, Object> src = JsonCodec.object(
            "cmd", "chat",
            "message", "Hello \"world\"!\nLine 2 \\ slash",
            "count", 42,
            "ok", true,
            "tags", List.of("a", "b")
        );
        String encoded = JsonCodec.stringify(src);
        Map<String, Object> decoded = JsonCodec.parseObject(encoded);
        expect("chat", decoded.get("cmd"));
        expect("Hello \"world\"!\nLine 2 \\ slash", decoded.get("message"));
        expect(42, JsonCodec.asInt(decoded, "count", -1));
        expect(true, JsonCodec.asBoolean(decoded, "ok", false));

        expectThrows(() -> JsonCodec.parseObject("{broken json"), "malformed object");
        expectThrows(() -> JsonCodec.parseObject("[1,2,3]"), "array rejected as object");
    }

    private static void testProtocolSessionStandalone() throws IOException {
        Path tmp = Files.createTempDirectory("wordle-unit-");
        try (WordleRepository repo = new FileWordleRepository(tmp)) {
            GameCoordinator coord = new GameCoordinator(repo, ADMIN_TOKEN, "APPLE");
            List<Map<String, Object>> pushed = new ArrayList<>();
            ProtocolSession session = new ProtocolSession(coord, pushed::add);

            expect(ProtocolSession.State.CONNECTED, session.getState());
            // Before join, guess must be refused
            Map<String, Object> r1 = session.processLine("{\"cmd\":\"guess\",\"word\":\"CRANE\"}");
            expect(false, r1.get("ok"));
            expect("must join first", r1.get("error"));

            // Ping works before join
            Map<String, Object> r2 = session.processLine("{\"cmd\":\"ping\"}");
            expect(true, r2.get("ok"));
            expect("pong", r2.get("reply"));

            // Join transitions to IN_LOBBY
            Map<String, Object> r3 = session.processLine("{\"cmd\":\"join\",\"username\":\"Alice\"}");
            expect(true, r3.get("ok"));
            expect(ProtocolSession.State.IN_LOBBY, session.getState());

            // Winning guess updates stats
            Map<String, Object> r4 = session.processLine("{\"cmd\":\"guess\",\"word\":\"APPLE\"}");
            expect(true, r4.get("ok"));
            expect("GGGGG", r4.get("pattern"));
            expect("WON", r4.get("status"));

            // Bye transitions to CLOSED
            Map<String, Object> r5 = session.processLine("{\"cmd\":\"bye\"}");
            expect(true, r5.get("ok"));
            expect(ProtocolSession.State.CLOSED, session.getState());
        } finally {
            deleteDir(tmp);
        }
    }

    // ---- 2. Cross-Interface Stub Tests ----

    private static void testRepositoryContractAndReload() throws IOException {
        Path tmp = Files.createTempDirectory("wordle-repo-");
        try {
            try (WordleRepository repo = new FileWordleRepository(tmp)) {
                repo.findOrCreatePlayer("Alice");
                repo.recordRoundOutcome("Alice", 1, true, 3);
                repo.recordRoundOutcome("Alice", 2, true, 2);
                PlayerStats afterLoss = repo.recordRoundOutcome("Alice", 3, false, 6);
                expect(3, afterLoss.gamesPlayed());
                expect(2, afterLoss.wins());
                expect(0, afterLoss.currentStreak());
                expect(2, afterLoss.maxStreak());
                expect(2, afterLoss.bestGuesses());

                repo.recordRoundOutcome("Bob", 1, true, 1);
                repo.saveChatMessage(new ChatMessage(1000L, "Alice", "hello repo", false));
                repo.saveActiveRound(new wordle.common.RoundSummary(4, "CRANE", 2000L));
            }
            // Reload from disk with a brand-new repository instance
            try (WordleRepository reloaded = new FileWordleRepository(tmp)) {
                List<PlayerStats> lb = reloaded.getLeaderboard(10);
                expect(2, lb.size());
                expect("Alice", lb.get(0).username()); // 2 wins > Bob's 1 win
                expect("Bob", lb.get(1).username());
                expect(1, reloaded.getRecentChat(10).size());
                expect("hello repo", reloaded.getRecentChat(10).get(0).text());
                expect(4, reloaded.loadActiveRound().orElseThrow().roundNumber());
                expect("CRANE", reloaded.loadActiveRound().orElseThrow().secretWord());
            }
        } finally {
            deleteDir(tmp);
        }
    }

    private static void testClientAgainstStubServer() throws Exception {
        CountDownLatch chatLatch = new CountDownLatch(1);
        AtomicReference<String> receivedChat = new AtomicReference<>();

        try (StubServer stub = new StubServer(false);
             WordleClient client = new WordleClient()) {
            client.setEventListener(new ClientEventListener() {
                @Override
                public void onChatReceived(ChatMessage message) {
                    receivedChat.set(message.text());
                    chatLatch.countDown();
                }
            });

            Map<String, Object> join = client.connectAndJoin("127.0.0.1", stub.getPort(), "StubTester", false);
            expect(true, join.get("ok"));
            expect(7, JsonCodec.asInt(join, "round_number", -1));

            Map<String, Object> pong = client.ping();
            expect("pong", pong.get("reply"));
            expect("StubServer", pong.get("server"));
            expect(true, chatLatch.await(2, TimeUnit.SECONDS));
            expect("interleaved event", receivedChat.get());

            Map<String, Object> guess = client.submitGuess("CRANE");
            expect("GGGGG", guess.get("pattern"));
            expect("WON", guess.get("status"));
        }
    }

    private static void testClientDetectsStubServerDrop() throws Exception {
        CountDownLatch dropLatch = new CountDownLatch(1);
        try (StubServer stub = new StubServer(true);
             WordleClient client = new WordleClient()) {
            client.setEventListener(new ClientEventListener() {
                @Override
                public void onDisconnected(String reason, boolean willRetry) {
                    dropLatch.countDown();
                }
            });
            client.connectAndJoin("127.0.0.1", stub.getPort(), "DropTester", false);
            boolean threw = false;
            try {
                client.submitGuess("CRANE");
            } catch (IOException expected) {
                threw = true;
            }
            expect(true, threw);
            expect(true, dropLatch.await(2, TimeUnit.SECONDS));
            expect(false, client.isConnected());
        }
    }

    private static void testGuiControllerWithStub() throws Exception {
        StubClientGateway stub = new StubClientGateway("CRANE");
        RecordingView view = new RecordingView();
        WordleController controller = new WordleController(stub, view, Runnable::run);

        try {
            controller.connect("127.0.0.1", 5060, "GuiPlayer");
            waitUntil(() -> view.connected, 2000);
            expect(true, view.connected);
            expect("PLAYING", view.lastGameStatus);

            // Typing <5 letters and submitting shows validation banner
            controller.typeLetter('C');
            controller.typeLetter('R');
            controller.backspace();
            controller.submitCurrentGuess();
            expect(true, view.lastBannerError);

            // Type CRANE and submit
            controller.typeLetter('R');
            controller.typeLetter('A');
            controller.typeLetter('N');
            controller.typeLetter('E');
            controller.submitCurrentGuess();

            waitUntil(() -> "WON".equals(view.lastGameStatus), 2000);
            expect("WON", view.lastGameStatus);
            expect(true, view.newRoundEnabled);

            // Send chat
            controller.sendChatMessage("GG everyone!");
            waitUntil(() -> !stub.getSentChats().isEmpty(), 2000);
            expect("GG everyone!", stub.getSentChats().get(0));

            // Simulate server drop -> UI reflects reconnecting
            stub.simulateServerDrop();
            expect(false, view.connected);
            expect(true, view.reconnecting);
        } finally {
            controller.shutdown();
        }
    }

    private static void testServerInputValidationAndLimits() throws Exception {
        withFreshServer("CRANE", (server, port) -> {
            try (WordleClient c = new WordleClient("127.0.0.1", port)) {
                expect("malformed request", c.sendRaw("{not json").get("error"));
                expect("malformed request", c.sendRaw("[1,2,3]").get("error"));
                expect("unknown command: fly", c.sendCommand(JsonCodec.object("cmd", "fly")).get("error"));
                // Connection survives malformed/unknown commands
                expect("pong", c.ping().get("reply"));
            }
            // Oversized line (>1024 chars) is refused cleanly
            try (WordleClient c2 = new WordleClient("127.0.0.1", port)) {
                String huge = "x".repeat(2000);
                Map<String, Object> resp = c2.sendRaw(huge);
                expect(false, resp.get("ok"));
                expect("request too long", resp.get("error"));
            }
        });
    }

    private static void testGameplayAndChatBroadcast() throws Exception {
        withFreshServer("CRANE", (server, port) -> {
            CountDownLatch chatReceived = new CountDownLatch(1);
            CountDownLatch progressReceived = new CountDownLatch(1);
            AtomicReference<String> seenPattern = new AtomicReference<>();

            try (WordleClient alice = new WordleClient();
                 WordleClient bob = new WordleClient()) {
                bob.setEventListener(new ClientEventListener() {
                    @Override
                    public void onChatReceived(ChatMessage message) {
                        if ("Alice".equals(message.sender()) && "Hello Bob!".equals(message.text())) {
                            chatReceived.countDown();
                        }
                    }

                    @Override
                    public void onPlayerProgress(String username, int roundNumber, int attempt, String pattern, String status) {
                        if ("Alice".equals(username) && attempt == 1) {
                            seenPattern.set(pattern);
                            progressReceived.countDown();
                        }
                    }
                });

                alice.connectAndJoin("127.0.0.1", port, "Alice", false);
                bob.connectAndJoin("127.0.0.1", port, "Bob", false);

                // Duplicate username rejected
                try (WordleClient dup = new WordleClient()) {
                    boolean rejected = false;
                    try {
                        dup.connectAndJoin("127.0.0.1", port, "alice", false);
                    } catch (IOException expected) {
                        rejected = true;
                    }
                    expect(true, rejected);
                }

                // Chat broadcast
                expect(true, alice.sendChat("Hello Bob!").get("ok"));
                expect(true, chatReceived.await(2, TimeUnit.SECONDS));

                // Guess + non-spoiling progress broadcast
                Map<String, Object> g1 = alice.submitGuess("CRATE");
                expect("GGGBG", g1.get("pattern"));
                expect("PLAYING", g1.get("status"));
                expect(true, progressReceived.await(2, TimeUnit.SECONDS));
                expect("GGGBG", seenPattern.get());

                // New round without winning and without admin token refused
                expect(false, alice.startNewRound("wrong-token").get("ok"));

                // Admin token allows starting a new round immediately
                Map<String, Object> nr = alice.startNewRound(ADMIN_TOKEN);
                expect(true, nr.get("ok"));
                expect(2, JsonCodec.asInt(nr, "round_number", -1));
            }
        });
    }

    // ---- 3. Concurrency Tests ----

    private static void testTwentyConcurrentClients() throws Exception {
        withFreshServer("PLANT", (server, port) -> {
            ExecutorService pool = Executors.newFixedThreadPool(20);
            try {
                List<Future<Boolean>> futures = new ArrayList<>();
                for (int i = 0; i < 20; i++) {
                    final int idx = i;
                    futures.add(pool.submit(() -> {
                        try (WordleClient c = new WordleClient()) {
                            c.connectAndJoin("127.0.0.1", port, "User_" + idx, false);
                            Map<String, Object> pong = c.ping();
                            Map<String, Object> guess = c.submitGuess("PLANE");
                            Map<String, Object> chat = c.sendChat("hi from " + idx);
                            return "pong".equals(pong.get("reply"))
                                && "GGGGB".equals(guess.get("pattern"))
                                && Boolean.TRUE.equals(chat.get("ok"));
                        }
                    }));
                }
                for (Future<Boolean> f : futures) {
                    expect(true, f.get(10, TimeUnit.SECONDS));
                }
            } finally {
                pool.shutdownNow();
            }
        });
    }

    private static void testConcurrentLeaderboardUpdates() throws Exception {
        withFreshServer("TIGER", (server, port) -> {
            ExecutorService pool = Executors.newFixedThreadPool(10);
            try {
                List<Future<Boolean>> futures = new ArrayList<>();
                for (int i = 0; i < 10; i++) {
                    final int idx = i;
                    futures.add(pool.submit(() -> {
                        try (WordleClient c = new WordleClient()) {
                            c.connectAndJoin("127.0.0.1", port, "Winner_" + idx, false);
                            Map<String, Object> res = c.submitGuess("TIGER");
                            return "WON".equals(res.get("status"));
                        }
                    }));
                }
                for (Future<Boolean> f : futures) {
                    expect(true, f.get(10, TimeUnit.SECONDS));
                }
                // Verify all 10 wins persisted without lost updates
                try (WordleClient checker = new WordleClient()) {
                    checker.connectAndJoin("127.0.0.1", port, "Observer", false);
                    Map<String, Object> lbResp = checker.requestLeaderboard();
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> lb = (List<Map<String, Object>>) lbResp.get("leaderboard");
                    int totalWins = 0;
                    for (Map<String, Object> row : lb) {
                        totalWins += JsonCodec.asInt(row, "wins", 0);
                    }
                    expect(10, totalWins);
                }
            } finally {
                pool.shutdownNow();
            }
        });
    }

    // ---- 4. Failure & Persistence Tests ----

    private static void testStoppedServerRefusesConnection() throws Exception {
        Path tmp = Files.createTempDirectory("wordle-stop-");
        try {
            WordleServer server = new WordleServer("127.0.0.1", new FileWordleRepository(tmp), ADMIN_TOKEN, "CRANE", 8, false, 0);
            int port = server.start(0);
            server.stop();
            boolean gotConnectException = false;
            try (WordleClient ignored = new WordleClient("127.0.0.1", port)) {
                // should not succeed
            } catch (ConnectException expected) {
                gotConnectException = true;
            }
            expect(true, gotConnectException);
        } finally {
            deleteDir(tmp);
        }
    }

    private static void testConnectWithRetryBackoff() throws Exception {
        int port;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = probe.getLocalPort();
        }
        Path tmp = Files.createTempDirectory("wordle-retry-");
        WordleServer server = new WordleServer("127.0.0.1", new FileWordleRepository(tmp), ADMIN_TOKEN, "CRANE", 8, false, 0);
        try {
            try (WordleClient client = WordleClient.connectWithRetry("127.0.0.1", port, 5, 50, attempt -> {
                if (attempt == 3) {
                    try {
                        server.start(port);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                }
            })) {
                expect("pong", client.ping().get("reply"));
            }
        } finally {
            server.stop();
            deleteDir(tmp);
        }
    }

    private static void testAbruptClientCrashNotifiesOthers() throws Exception {
        withFreshServer("CRANE", (server, port) -> {
            CountDownLatch leftLatch = new CountDownLatch(1);
            AtomicReference<String> leftUser = new AtomicReference<>();

            try (WordleClient survivor = new WordleClient();
                 WordleClient crasher = new WordleClient()) {
                survivor.setEventListener(new ClientEventListener() {
                    @Override
                    public void onPlayerLeft(String username, String reason, List<String> onlinePlayers) {
                        leftUser.set(username);
                        leftLatch.countDown();
                    }
                });
                survivor.connectAndJoin("127.0.0.1", port, "Survivor", false);
                crasher.connectAndJoin("127.0.0.1", port, "Crasher", false);

                // Simulate abrupt client crash (socket closed without 'bye')
                crasher.abortConnectionForTest();

                expect(true, leftLatch.await(3, TimeUnit.SECONDS));
                expect("Crasher", leftUser.get());
                // Server remains healthy and serves Survivor
                expect("pong", survivor.ping().get("reply"));
                expect(1, server.getCoordinator().getOnlineCount());
            }
        });
    }

    private static void testServerRestartRecoveryAndPersistence() throws Exception {
        Path tmp = Files.createTempDirectory("wordle-persist-");
        int port;
        try (ServerSocket probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = probe.getLocalPort();
        }

        CountDownLatch droppedLatch = new CountDownLatch(1);
        CountDownLatch reconnectedLatch = new CountDownLatch(1);
        AtomicBoolean sawReconnecting = new AtomicBoolean(false);
        AtomicReference<Map<String, Object>> rejoinedSnap = new AtomicReference<>();

        WordleServer server1 = new WordleServer("127.0.0.1", new FileWordleRepository(tmp), ADMIN_TOKEN, "APPLE", 16, false, 0);
        WordleServer server2 = null;
        try (WordleClient client = new WordleClient()) {
            server1.start(port);
            client.setEventListener(new ClientEventListener() {
                private int connectCount = 0;

                @Override
                public void onConnected(String host, int p, Map<String, Object> snap) {
                    connectCount++;
                    if (connectCount >= 2) {
                        rejoinedSnap.set(snap);
                        reconnectedLatch.countDown();
                    }
                }

                @Override
                public void onDisconnected(String reason, boolean willRetry) {
                    if (willRetry) {
                        droppedLatch.countDown();
                    }
                }

                @Override
                public void onReconnecting(int attempt, int maxAttempts, long delayMs) {
                    sawReconnecting.set(true);
                }
            });

            client.connectAndJoin("127.0.0.1", port, "PersistentPlayer", true);
            expect("WON", client.submitGuess("APPLE").get("status"));
            expect(true, client.sendChat("Before restart").get("ok"));

            // Stop server mid-session!
            server1.stop();
            expect(true, droppedLatch.await(3, TimeUnit.SECONDS));

            // Restart a brand-new server instance pointing to the SAME database directory
            server2 = new WordleServer("127.0.0.1", new FileWordleRepository(tmp), ADMIN_TOKEN, null, 16, false, 0);
            server2.start(port);

            expect(true, reconnectedLatch.await(6, TimeUnit.SECONDS));
            expect(true, sawReconnecting.get());

            // Verify persisted stats & chat survived the server restart!
            @SuppressWarnings("unchecked")
            Map<String, Object> statsMap = (Map<String, Object>) rejoinedSnap.get().get("stats");
            expect(1, JsonCodec.asInt(statsMap, "wins", 0));

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> chats = (List<Map<String, Object>>) rejoinedSnap.get().get("recent_chat");
            boolean foundChat = chats.stream().anyMatch(m -> "Before restart".equals(m.get("text")));
            expect(true, foundChat);
        } finally {
            server1.stop();
            if (server2 != null) {
                server2.stop();
            }
            deleteDir(tmp);
        }
    }

    // ---- Test Harness Utilities ----

    @FunctionalInterface
    private interface ServerConsumer {
        void accept(WordleServer server, int port) throws Exception;
    }

    private static void withFreshServer(String fixedWord, ServerConsumer body) throws Exception {
        Path tmp = Files.createTempDirectory("wordle-srv-");
        WordleServer server = new WordleServer("127.0.0.1", new FileWordleRepository(tmp), ADMIN_TOKEN, fixedWord, 32, false, 0);
        try {
            int port = server.start(0);
            body.accept(server, port);
        } finally {
            server.stop();
            deleteDir(tmp);
        }
    }

    private static void runTest(String name, TestCase tc) {
        long t0 = System.nanoTime();
        try {
            tc.run();
            long ms = (System.nanoTime() - t0) / 1_000_000;
            passed++;
            System.out.printf("  PASS  %-72s (%d ms)%n", name, ms);
        } catch (Throwable t) {
            failed++;
            System.out.printf("  FAIL  %-72s -> %s%n", name, t.getMessage());
            t.printStackTrace(System.out);
        }
    }

    private static void expect(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected [" + expected + "] but got [" + actual + "]");
        }
    }

    private static void expectThrows(Runnable action, String desc) {
        try {
            action.run();
        } catch (RuntimeException expected) {
            return;
        }
        throw new AssertionError("expected exception for: " + desc);
    }

    private static void waitUntil(java.util.function.BooleanSupplier cond, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (!cond.getAsBoolean() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
    }

    private static void deleteDir(Path dir) {
        try {
            if (Files.exists(dir)) {
                try (var stream = Files.walk(dir)) {
                    stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                        }
                    });
                }
            }
        } catch (IOException ignored) {
        }
    }
}
