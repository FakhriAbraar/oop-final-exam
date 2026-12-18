# Wordle Arena

A Java Swing and TCP socket-based multiplayer Wordle and live chat client-server application.

## Features
- Real-time multiplayer Wordle rounds with shared secret 5-letter words
- Non-spoiling live progress feed and Arena Chat
- Persistent player stats, leaderboard, chat history, and active round storage (`data/` or optional SQLite JDBC)
- Automatic client reconnection with exponential backoff on server outage
- Clean server-side session cleanup and peer notifications on client disconnect

## Requirements
- Java 21 or later (no external libraries required)

## Build
```bat
build.bat
```
Or manually:
```bash
mkdir -p out
javac -encoding UTF-8 -d out $(find src -name "*.java")
```

## Run
Start the server:
```bat
run_server.bat
```
Or manually:
```bash
java -cp out wordle.server.WordleServerMain --host 127.0.0.1 --port 5060
```

Start one or more GUI clients:
```bat
run_client.bat
```
Or manually:
```bash
java -cp out wordle.gui.WordleClientMain --host 127.0.0.1 --port 5060 --user Player1
```

## Automated Tests & Benchmark
```bat
run_tests.bat
```
Or manually:
```bash
java -cp out wordle.test.WordleTestSuite
java -cp out wordle.test.PerformanceBenchmark
```
