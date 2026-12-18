package wordle.gui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JPanel;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Insets;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Interactive on-screen QWERTY keyboard with dynamic Wordle color tracking (G > Y > B).
 */
public final class KeyboardPanel extends JPanel {
    private static final Color BG_COLOR = new Color(18, 18, 19);
    private static final Color DEFAULT_KEY = new Color(129, 131, 132);
    private static final Color GREEN_KEY = new Color(83, 141, 78);
    private static final Color YELLOW_KEY = new Color(181, 159, 59);
    private static final Color GRAY_KEY = new Color(58, 58, 60);

    private final Map<Character, JButton> letterButtons = new HashMap<>();
    private final Map<Character, Integer> letterRank = new HashMap<>();

    public KeyboardPanel(Consumer<Character> onLetter, Runnable onEnter, Runnable onBackspace) {
        setBackground(BG_COLOR);
        setLayout(new GridLayout(3, 1, 4, 4));

        add(buildRow("QWERTYUIOP", false, false, onLetter, onEnter, onBackspace));
        add(buildRow("ASDFGHJKL", false, false, onLetter, onEnter, onBackspace));
        add(buildRow("ZXCVBNM", true, true, onLetter, onEnter, onBackspace));
    }

    private JPanel buildRow(String keys, boolean includeEnter, boolean includeBack,
                            Consumer<Character> onLetter, Runnable onEnter, Runnable onBackspace) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 2));
        row.setBackground(BG_COLOR);

        if (includeEnter) {
            JButton enterBtn = makeKeyButton("ENTER", 66);
            enterBtn.addActionListener(e -> onEnter.run());
            row.add(enterBtn);
        }
        for (char c : keys.toCharArray()) {
            JButton btn = makeKeyButton(String.valueOf(c), 38);
            btn.addActionListener(e -> onLetter.accept(c));
            letterButtons.put(c, btn);
            row.add(btn);
        }
        if (includeBack) {
            JButton backBtn = makeKeyButton("DEL", 56);
            backBtn.addActionListener(e -> onBackspace.run());
            row.add(backBtn);
        }
        return row;
    }

    private JButton makeKeyButton(String label, int width) {
        JButton btn = new JButton(label);
        btn.setFocusable(false);
        btn.setPreferredSize(new Dimension(width, 40));
        btn.setMargin(new Insets(0, 0, 0, 0));
        btn.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
        btn.setBackground(DEFAULT_KEY);
        btn.setForeground(Color.WHITE);
        btn.setOpaque(true);
        btn.setBorderPainted(false);
        btn.setFont(new Font("SansSerif", Font.BOLD, 13));
        return btn;
    }

    public void resetColors() {
        letterRank.clear();
        for (JButton btn : letterButtons.values()) {
            btn.setBackground(DEFAULT_KEY);
        }
    }

    public void applyFeedback(String word, String pattern) {
        for (int i = 0; i < Math.min(word.length(), pattern.length()); i++) {
            char ch = Character.toUpperCase(word.charAt(i));
            char st = pattern.charAt(i);
            int rank = switch (st) {
                case 'G' -> 3;
                case 'Y' -> 2;
                default -> 1;
            };
            int prev = letterRank.getOrDefault(ch, 0);
            if (rank > prev) {
                letterRank.put(ch, rank);
                JButton btn = letterButtons.get(ch);
                if (btn != null) {
                    btn.setBackground(switch (rank) {
                        case 3 -> GREEN_KEY;
                        case 2 -> YELLOW_KEY;
                        default -> GRAY_KEY;
                    });
                }
            }
        }
    }
}
