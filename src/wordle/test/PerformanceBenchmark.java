package wordle.test;

import wordle.client.WordleClient;
import wordle.db.FileWordleRepository;
import wordle.server.WordleServer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Performance benchmark measuring concurrency, request latency, and memory usage:
 *  - 20 simultaneous clients
 *  - Request latency target < 200 ms on loopback/LAN
 *  - JVM heap target < 256 MB
 *
 * Run: java -cp out wordle.test.PerformanceBenchmark
 */
public final class PerformanceBenchmark {
    public static void main(String[] args) throws Exception {
        int clients = 20;
        int requestsPerClient = 10;

        Path tmp = Files.createTempDirectory("wordle-bench-");
        WordleServer server = new WordleServer("127.0.0.1", new FileWordleRepository(tmp), "bench-token", "CRANE", 32, false, 0);
        ExecutorService pool = Executors.newFixedThreadPool(clients);

        try {
            int port = server.start(0);
            long startWall = System.nanoTime();
            List<Future<List<Double>>> futures = new ArrayList<>();

            for (int i = 0; i < clients; i++) {
                final int id = i;
                futures.add(pool.submit(() -> {
                    List<Double> latenciesMs = new ArrayList<>();
                    try (WordleClient c = new WordleClient()) {
                        c.connectAndJoin("127.0.0.1", port, "Bench_" + id, false);
                        for (int r = 0; r < requestsPerClient; r++) {
                            long t0 = System.nanoTime();
                            if (r % 3 == 0) {
                                c.ping();
                            } else if (r % 3 == 1) {
                                c.requestLeaderboard();
                            } else {
                                c.sendChat("bench message #" + r);
                            }
                            double ms = (System.nanoTime() - t0) / 1_000_000.0;
                            latenciesMs.add(ms);
                        }
                    }
                    return latenciesMs;
                }));
            }

            List<Double> allLatencies = new ArrayList<>();
            for (Future<List<Double>> f : futures) {
                allLatencies.addAll(f.get());
            }
            double totalWallMs = (System.nanoTime() - startWall) / 1_000_000.0;
            Collections.sort(allLatencies);

            double avg = allLatencies.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            double p50 = percentile(allLatencies, 50);
            double p95 = percentile(allLatencies, 95);
            double max = allLatencies.get(allLatencies.size() - 1);

            Runtime rt = Runtime.getRuntime();
            rt.gc();
            double usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0);

            System.out.println("============================================================");
            System.out.println("  WORDLE ARENA - PERFORMANCE BENCHMARK RESULTS");
            System.out.println("============================================================");
            System.out.printf(Locale.US, "Concurrent clients : %d%n", clients);
            System.out.printf(Locale.US, "Total requests     : %d (%d/client)%n", allLatencies.size(), requestsPerClient);
            System.out.printf(Locale.US, "Total wall time    : %.2f ms%n", totalWallMs);
            System.out.printf(Locale.US, "Throughput         : %.1f req/sec%n", allLatencies.size() / (totalWallMs / 1000.0));
            System.out.printf(Locale.US, "Latency Avg        : %.2f ms%n", avg);
            System.out.printf(Locale.US, "Latency p50        : %.2f ms%n", p50);
            System.out.printf(Locale.US, "Latency p95        : %.2f ms (target < 200 ms -> %s)%n", p95, p95 < 200 ? "PASS" : "FAIL");
            System.out.printf(Locale.US, "Latency Max        : %.2f ms (target < 200 ms -> %s)%n", max, max < 200 ? "PASS" : "FAIL");
            System.out.printf(Locale.US, "JVM Heap Used      : %.2f MB (target < 256 MB -> %s)%n", usedMb, usedMb < 256 ? "PASS" : "FAIL");
            System.out.println("============================================================");
        } finally {
            pool.shutdownNow();
            server.stop();
            try (var s = Files.walk(tmp)) {
                s.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                });
            }
        }
    }

    private static double percentile(List<Double> sorted, double p) {
        int idx = (int) Math.ceil((p / 100.0) * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(idx, sorted.size() - 1)));
    }
}
