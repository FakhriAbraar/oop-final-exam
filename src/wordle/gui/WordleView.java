package wordle.gui;

import wordle.common.ChatMessage;
import wordle.common.PlayerStats;

import java.util.List;

/**
 * MVC View interface implemented by WordleFrame (Swing) and RecordingView (headless tests).
 */
public interface WordleView {
    void setConnectionStatus(String statusText, boolean connected, boolean reconnecting);

    void setRoundHeader(int roundNumber, String gameStatus);

    void clearBoard();

    void setCommittedRow(int rowIndex, String word, String pattern);

    void setDraftRow(int rowIndex, String draftLetters);

    void setOnlinePlayers(List<String> players);

    void clearChat();

    void appendChat(ChatMessage message);

    void appendOpponentProgress(String username, int roundNumber, int attempt, String pattern, String status);

    void setLeaderboard(List<PlayerStats> entries);

    void setBannerMessage(String message, boolean isError);

    void setNewRoundEnabled(boolean enabled);
}
