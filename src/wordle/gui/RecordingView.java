package wordle.gui;

import wordle.common.ChatMessage;
import wordle.common.PlayerStats;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Headless WordleView implementation that records every UI call in memory
 * for automated MVC controller testing without opening a Swing window.
 */
public final class RecordingView implements WordleView {
    public final List<String> log = Collections.synchronizedList(new ArrayList<>());
    public volatile boolean connected;
    public volatile boolean reconnecting;
    public volatile int lastRoundNumber;
    public volatile String lastGameStatus = "";
    public volatile String lastBanner = "";
    public volatile boolean lastBannerError;
    public volatile boolean newRoundEnabled;
    public volatile List<String> lastOnlinePlayers = List.of();
    public volatile List<PlayerStats> lastLeaderboard = List.of();

    @Override
    public void setConnectionStatus(String statusText, boolean connected, boolean reconnecting) {
        this.connected = connected;
        this.reconnecting = reconnecting;
        log.add("STATUS:" + statusText + "|connected=" + connected + "|reconnecting=" + reconnecting);
    }

    @Override
    public void setRoundHeader(int roundNumber, String gameStatus) {
        this.lastRoundNumber = roundNumber;
        this.lastGameStatus = gameStatus;
        log.add("ROUND:" + roundNumber + ":" + gameStatus);
    }

    @Override
    public void clearBoard() {
        log.add("CLEAR_BOARD");
    }

    @Override
    public void setCommittedRow(int rowIndex, String word, String pattern) {
        log.add("COMMIT:" + rowIndex + ":" + word + ":" + pattern);
    }

    @Override
    public void setDraftRow(int rowIndex, String draftLetters) {
        log.add("DRAFT:" + rowIndex + ":" + draftLetters);
    }

    @Override
    public void setOnlinePlayers(List<String> players) {
        this.lastOnlinePlayers = List.copyOf(players);
        log.add("ONLINE:" + String.join(",", players));
    }

    @Override
    public void clearChat() {
        log.add("CLEAR_CHAT");
    }

    @Override
    public void appendChat(ChatMessage message) {
        log.add("CHAT:" + message.sender() + ":" + message.text());
    }

    @Override
    public void appendOpponentProgress(String username, int roundNumber, int attempt, String pattern, String status) {
        log.add("PROGRESS:" + username + ":" + attempt + ":" + pattern + ":" + status);
    }

    @Override
    public void setLeaderboard(List<PlayerStats> entries) {
        this.lastLeaderboard = List.copyOf(entries);
        log.add("LEADERBOARD:" + entries.size());
    }

    @Override
    public void setBannerMessage(String message, boolean isError) {
        this.lastBanner = message;
        this.lastBannerError = isError;
        log.add("BANNER:" + (isError ? "ERR:" : "OK:") + message);
    }

    @Override
    public void setNewRoundEnabled(boolean enabled) {
        this.newRoundEnabled = enabled;
        log.add("NEW_ROUND_ENABLED:" + enabled);
    }
}
