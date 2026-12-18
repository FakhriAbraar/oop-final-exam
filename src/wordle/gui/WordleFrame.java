package wordle.gui;

import wordle.client.WordleClient;
import wordle.common.ChatMessage;
import wordle.common.PlayerStats;
import wordle.common.ProtocolConstants;
import wordle.common.WordleEngine;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Component 4: Swing Desktop GUI implementing WordleView.
 * All network I/O is delegated to WordleController on a background thread; all UI
 * updates arrive via SwingUtilities.invokeLater.
 */
public final class WordleFrame extends JFrame implements WordleView {
    private static final Color DARK_BG = new Color(18, 18, 19);
    private static final Color PANEL_BG = new Color(28, 28, 32);
    private static final Color TEXT_LIGHT = new Color(238, 238, 240);
    private static final Color MUTED_TEXT = new Color(165, 168, 175);
    private static final Color GREEN_ACCENT = new Color(83, 141, 78);
    private static final Color AMBER_ACCENT = new Color(204, 153, 51);
    private static final Color RED_ACCENT = new Color(190, 75, 75);

    private static final DateTimeFormatter TIME_FMT =
        DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final WordleController controller;

    // Connection bar
    private final JTextField hostField;
    private final JTextField portField;
    private final JTextField userField;
    private final JButton connectBtn;
    private final JButton disconnectBtn;
    private final JLabel statusBadge;

    // Game panel
    private final JLabel roundLabel;
    private final JLabel bannerLabel;
    private final JButton newRoundBtn;
    private final WordleBoardPanel boardPanel;
    private final KeyboardPanel keyboardPanel;

    // Chat & live feed
    private final JLabel onlineLabel;
    private final JTextArea chatArea;
    private final JTextField chatInput;
    private final JButton chatSendBtn;
    private final JTextArea progressArea;

    // Leaderboard
    private final DefaultTableModel leaderboardModel;

    public WordleFrame(String defaultHost, int defaultPort, String defaultUser) {
        super("Wordle Arena — Multiplayer Wordle & Live Chat");
        this.controller = new WordleController(new WordleClient(), this, SwingUtilities::invokeLater);

        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setMinimumSize(new Dimension(920, 660));
        setPreferredSize(new Dimension(980, 700));
        getContentPane().setBackground(DARK_BG);
        setLayout(new BorderLayout(8, 8));

        // --- TOP CONNECTION BAR ---
        JPanel topBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 8));
        topBar.setBackground(PANEL_BG);
        topBar.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(55, 55, 62)));

        hostField = styledField(defaultHost, 10);
        portField = styledField(String.valueOf(defaultPort), 5);
        userField = styledField(defaultUser, 10);
        connectBtn = styledButton("Connect", GREEN_ACCENT);
        disconnectBtn = styledButton("Disconnect", new Color(90, 90, 96));
        disconnectBtn.setEnabled(false);

        statusBadge = new JLabel(" Offline ");
        statusBadge.setOpaque(true);
        statusBadge.setBackground(RED_ACCENT);
        statusBadge.setForeground(Color.WHITE);
        statusBadge.setFont(new Font("SansSerif", Font.BOLD, 12));
        statusBadge.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));

        topBar.add(lightLabel("Host:"));
        topBar.add(hostField);
        topBar.add(lightLabel("Port:"));
        topBar.add(portField);
        topBar.add(lightLabel("Player:"));
        topBar.add(userField);
        topBar.add(connectBtn);
        topBar.add(disconnectBtn);
        topBar.add(Box.createHorizontalStrut(8));
        topBar.add(statusBadge);
        add(topBar, BorderLayout.NORTH);

        // --- LEFT GAME PANEL ---
        JPanel leftPanel = new JPanel(new BorderLayout(6, 6));
        leftPanel.setBackground(DARK_BG);
        leftPanel.setBorder(BorderFactory.createEmptyBorder(8, 12, 10, 8));

        JPanel gameHeader = new JPanel(new BorderLayout());
        gameHeader.setBackground(DARK_BG);
        roundLabel = new JLabel("WORDLE ARENA  |  Not Connected");
        roundLabel.setForeground(TEXT_LIGHT);
        roundLabel.setFont(new Font("SansSerif", Font.BOLD, 16));

        newRoundBtn = styledButton("New Round", new Color(65, 115, 175));
        newRoundBtn.setEnabled(false);
        gameHeader.add(roundLabel, BorderLayout.WEST);
        gameHeader.add(newRoundBtn, BorderLayout.EAST);

        bannerLabel = new JLabel("Enter Host, Port, and Username, then click Connect.");
        bannerLabel.setForeground(MUTED_TEXT);
        bannerLabel.setFont(new Font("SansSerif", Font.PLAIN, 13));
        bannerLabel.setBorder(BorderFactory.createEmptyBorder(4, 2, 4, 2));

        JPanel leftNorth = new JPanel();
        leftNorth.setLayout(new BoxLayout(leftNorth, BoxLayout.Y_AXIS));
        leftNorth.setBackground(DARK_BG);
        gameHeader.setAlignmentX(Component.LEFT_ALIGNMENT);
        bannerLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        leftNorth.add(gameHeader);
        leftNorth.add(bannerLabel);

        boardPanel = new WordleBoardPanel();
        keyboardPanel = new KeyboardPanel(
            controller::typeLetter,
            controller::submitCurrentGuess,
            controller::backspace
        );

        leftPanel.add(leftNorth, BorderLayout.NORTH);
        leftPanel.add(boardPanel, BorderLayout.CENTER);
        leftPanel.add(keyboardPanel, BorderLayout.SOUTH);

        // --- RIGHT SOCIAL PANEL (Chat + Opponent Feed + Leaderboard) ---
        JTabbedPane rightTabs = new JTabbedPane();
        rightTabs.setBackground(new Color(220, 224, 230));
        rightTabs.setForeground(Color.BLACK);

        // Tab 1: Live Chat + Opponent Progress
        JPanel chatTab = new JPanel(new BorderLayout(6, 6));
        chatTab.setBackground(PANEL_BG);
        chatTab.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        onlineLabel = new JLabel("Online (0): -");
        onlineLabel.setForeground(new Color(140, 215, 145));
        onlineLabel.setFont(new Font("SansSerif", Font.BOLD, 12));
        chatTab.add(onlineLabel, BorderLayout.NORTH);

        progressArea = new JTextArea(5, 28);
        progressArea.setEditable(false);
        progressArea.setBackground(new Color(22, 22, 26));
        progressArea.setForeground(new Color(210, 215, 225));
        progressArea.setFont(new Font("Monospaced", Font.PLAIN, 12));
        progressArea.setLineWrap(true);
        JScrollPane progScroll = new JScrollPane(progressArea);
        progScroll.setBorder(BorderFactory.createTitledBorder("Live Player Progress (No Spoilers)"));

        chatArea = new JTextArea(16, 28);
        chatArea.setEditable(false);
        chatArea.setBackground(new Color(20, 20, 24));
        chatArea.setForeground(TEXT_LIGHT);
        chatArea.setFont(new Font("SansSerif", Font.PLAIN, 13));
        chatArea.setLineWrap(true);
        chatArea.setWrapStyleWord(true);
        JScrollPane chatScroll = new JScrollPane(chatArea);
        chatScroll.setBorder(BorderFactory.createTitledBorder("Arena Chat"));

        JSplitPane rightSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, progScroll, chatScroll);
        rightSplit.setResizeWeight(0.30);
        rightSplit.setBorder(null);
        chatTab.add(rightSplit, BorderLayout.CENTER);

        JPanel chatInputRow = new JPanel(new BorderLayout(6, 0));
        chatInputRow.setBackground(PANEL_BG);
        chatInput = styledField("", 20);
        chatSendBtn = styledButton("Send", GREEN_ACCENT);
        chatInputRow.add(chatInput, BorderLayout.CENTER);
        chatInputRow.add(chatSendBtn, BorderLayout.EAST);
        chatTab.add(chatInputRow, BorderLayout.SOUTH);

        // Tab 2: Persistent Leaderboard
        leaderboardModel = new DefaultTableModel(
            new Object[]{"#", "Player", "Wins", "Played", "Win %", "Streak", "Best"}, 0
        ) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable lbTable = new JTable(leaderboardModel);
        lbTable.setFillsViewportHeight(true);
        lbTable.setRowHeight(24);
        lbTable.setFont(new Font("SansSerif", Font.PLAIN, 13));
        JScrollPane lbScroll = new JScrollPane(lbTable);

        rightTabs.addTab("Chat & Live Feed", chatTab);
        rightTabs.addTab("Leaderboard", lbScroll);

        JSplitPane mainSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPanel, rightTabs);
        mainSplit.setResizeWeight(0.55);
        mainSplit.setBorder(null);
        add(mainSplit, BorderLayout.CENTER);

        // --- WIRE ACTIONS ---
        connectBtn.addActionListener(e -> triggerConnect());
        disconnectBtn.addActionListener(e -> controller.disconnect());
        newRoundBtn.addActionListener(e -> controller.requestNewRound(System.getenv(ProtocolConstants.ADMIN_TOKEN_ENV)));
        chatSendBtn.addActionListener(e -> triggerSendChat());
        chatInput.addActionListener(e -> triggerSendChat());

        // Physical keyboard handler for Wordle board when text fields are not focused
        KeyEventDispatcher keyDispatcher = e -> {
            if (!isActive() || e.getID() != KeyEvent.KEY_PRESSED) {
                return false;
            }
            Component focusOwner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            if (focusOwner instanceof JTextField) {
                return false;
            }
            int code = e.getKeyCode();
            if (code == KeyEvent.VK_ENTER) {
                controller.submitCurrentGuess();
                return true;
            } else if (code == KeyEvent.VK_BACK_SPACE) {
                controller.backspace();
                return true;
            } else if (code >= KeyEvent.VK_A && code <= KeyEvent.VK_Z) {
                controller.typeLetter((char) code);
                return true;
            }
            return false;
        };
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyDispatcher);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keyDispatcher);
                controller.shutdown();
            }
        });

        pack();
        setLocationRelativeTo(null);
    }

    public void triggerConnect() {
        String host = hostField.getText().trim();
        String user = userField.getText().trim();
        int port;
        try {
            port = Integer.parseInt(portField.getText().trim());
        } catch (NumberFormatException ex) {
            setBannerMessage("Port must be a valid integer.", true);
            return;
        }
        controller.connect(host, port, user);
    }

    private void triggerSendChat() {
        String text = chatInput.getText().trim();
        if (!text.isEmpty()) {
            controller.sendChatMessage(text);
            chatInput.setText("");
        }
    }

    private JLabel lightLabel(String text) {
        JLabel l = new JLabel(text);
        l.setForeground(TEXT_LIGHT);
        l.setFont(new Font("SansSerif", Font.BOLD, 12));
        return l;
    }

    private JTextField styledField(String initial, int cols) {
        JTextField tf = new JTextField(initial, cols);
        tf.setFont(new Font("SansSerif", Font.PLAIN, 13));
        return tf;
    }

    private JButton styledButton(String text, Color bg) {
        JButton b = new JButton(text);
        b.setBackground(bg);
        b.setForeground(Color.WHITE);
        b.setOpaque(true);
        b.setBorderPainted(false);
        b.setFocusable(false);
        b.setFont(new Font("SansSerif", Font.BOLD, 12));
        return b;
    }

    // ---- WordleView implementation ----

    @Override
    public void setConnectionStatus(String statusText, boolean connected, boolean reconnecting) {
        statusBadge.setText(" " + statusText + " ");
        if (connected) {
            statusBadge.setBackground(GREEN_ACCENT);
        } else if (reconnecting) {
            statusBadge.setBackground(AMBER_ACCENT);
        } else {
            statusBadge.setBackground(RED_ACCENT);
        }
        connectBtn.setEnabled(!connected);
        disconnectBtn.setEnabled(connected || reconnecting);
        hostField.setEnabled(!connected);
        portField.setEnabled(!connected);
        userField.setEnabled(!connected);
        chatSendBtn.setEnabled(connected);
        chatInput.setEnabled(connected);
    }

    @Override
    public void setRoundHeader(int roundNumber, String gameStatus) {
        roundLabel.setText("ROUND #" + roundNumber + "  |  " + gameStatus);
    }

    @Override
    public void clearBoard() {
        boardPanel.clear();
        keyboardPanel.resetColors();
    }

    @Override
    public void setCommittedRow(int rowIndex, String word, String pattern) {
        boardPanel.setCommittedRow(rowIndex, word, pattern);
        keyboardPanel.applyFeedback(word, pattern);
    }

    @Override
    public void setDraftRow(int rowIndex, String draftLetters) {
        boardPanel.setDraftRow(rowIndex, draftLetters);
    }

    @Override
    public void setOnlinePlayers(List<String> players) {
        onlineLabel.setText("Online (" + players.size() + "): "
            + (players.isEmpty() ? "-" : String.join(", ", players)));
    }

    @Override
    public void clearChat() {
        chatArea.setText("");
    }

    @Override
    public void appendChat(ChatMessage message) {
        String ts = TIME_FMT.format(Instant.ofEpochMilli(message.timestampMs()));
        String line = message.system()
            ? "[" + ts + "] " + message.text() + "\n"
            : "[" + ts + "] " + message.sender() + ": " + message.text() + "\n";
        chatArea.append(line);
        chatArea.setCaretPosition(chatArea.getDocument().getLength());
    }

    @Override
    public void appendOpponentProgress(String username, int roundNumber, int attempt, String pattern, String status) {
        String line = "R#" + roundNumber + " " + username + " (" + attempt + "/6) "
            + WordleEngine.patternToEmoji(pattern) + " [" + status + "]\n";
        progressArea.append(line);
        progressArea.setCaretPosition(progressArea.getDocument().getLength());
    }

    @Override
    public void setLeaderboard(List<PlayerStats> entries) {
        leaderboardModel.setRowCount(0);
        for (int i = 0; i < entries.size(); i++) {
            PlayerStats p = entries.get(i);
            leaderboardModel.addRow(new Object[]{
                i + 1,
                p.username(),
                p.wins(),
                p.gamesPlayed(),
                p.winRatePercent() + "%",
                p.currentStreak(),
                p.bestGuesses() == 0 ? "-" : p.bestGuesses() + "/6"
            });
        }
    }

    @Override
    public void setBannerMessage(String message, boolean isError) {
        bannerLabel.setText(message);
        bannerLabel.setForeground(isError ? new Color(245, 130, 130) : new Color(165, 225, 165));
    }

    @Override
    public void setNewRoundEnabled(boolean enabled) {
        newRoundBtn.setEnabled(enabled);
    }
}
