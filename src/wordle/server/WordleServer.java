package wordle.server;

import wordle.common.ProtocolConstants;
import wordle.db.WordleRepository;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Component 1: Multithreaded TCP socket server using an acceptor thread and a bounded
 * thread pool. Supports ephemeral ports (port 0) for automated testing and clean shutdown.
 */
public final class WordleServer {
    private final String bindHost;
    private final WordleRepository repository;
    private final GameCoordinator coordinator;
    private final boolean verbose;
    private final int maxThreads;
    private final long simulatedDelayMs;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger clientSeq = new AtomicInteger(0);
    private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();

    private ServerSocket serverSocket;
    private ExecutorService workerPool;
    private Thread acceptorThread;

    public WordleServer(String bindHost, WordleRepository repository, String adminToken,
                        String fixedWord, int maxThreads, boolean verbose, long simulatedDelayMs) {
        this.bindHost = bindHost;
        this.repository = repository;
        this.coordinator = new GameCoordinator(repository, adminToken, fixedWord);
        this.maxThreads = Math.max(4, maxThreads);
        this.verbose = verbose;
        this.simulatedDelayMs = Math.max(0, simulatedDelayMs);
    }

    public int start(int port) throws IOException {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("Server already started");
        }
        InetAddress addr = InetAddress.getByName(bindHost);
        serverSocket = new ServerSocket(port, 64, addr);
        serverSocket.setSoTimeout(ProtocolConstants.SERVER_ACCEPT_TIMEOUT_MS);
        workerPool = Executors.newFixedThreadPool(maxThreads);

        acceptorThread = new Thread(this::acceptLoop, "wordle-acceptor");
        acceptorThread.start();

        int actualPort = serverSocket.getLocalPort();
        if (verbose) {
            System.out.println("[SERVER] " + ProtocolConstants.SERVER_NAME + " listening on "
                + bindHost + ":" + actualPort + " (pool=" + maxThreads
                + (simulatedDelayMs > 0 ? ", simulatedDelayMs=" + simulatedDelayMs : "") + ")");
        }
        return actualPort;
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                Socket client = serverSocket.accept();
                activeSockets.add(client);
                int id = clientSeq.incrementAndGet();
                ClientHandler handler = new ClientHandler(
                    id,
                    client,
                    coordinator,
                    () -> activeSockets.remove(client),
                    verbose,
                    simulatedDelayMs
                );
                workerPool.execute(handler);
            } catch (SocketTimeoutException ignored) {
                // Periodic wakeup so stop() terminates promptly
            } catch (IOException e) {
                if (running.get() && verbose) {
                    System.out.println("[SERVER] accept error: " + e.getMessage());
                }
            }
        }
    }

    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
        }
        for (Socket s : activeSockets) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
        activeSockets.clear();
        if (acceptorThread != null) {
            try {
                acceptorThread.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (workerPool != null) {
            workerPool.shutdownNow();
            try {
                workerPool.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        repository.close();
        if (verbose) {
            System.out.println("[SERVER] " + ProtocolConstants.SERVER_NAME + " stopped cleanly.");
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    public int getPort() {
        return serverSocket == null ? -1 : serverSocket.getLocalPort();
    }

    public GameCoordinator getCoordinator() {
        return coordinator;
    }
}
