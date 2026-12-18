package wordle.gui;

import wordle.common.ProtocolConstants;

import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/**
 * Custom Swing panel drawing the 6x5 Wordle board with smooth rounded tiles.
 */
public final class WordleBoardPanel extends JPanel {
    private static final Color BG_COLOR = new Color(18, 18, 19);
    private static final Color EMPTY_BORDER = new Color(58, 58, 60);
    private static final Color DRAFT_BORDER = new Color(135, 138, 140);
    private static final Color GREEN_TILE = new Color(83, 141, 78);
    private static final Color YELLOW_TILE = new Color(181, 159, 59);
    private static final Color GRAY_TILE = new Color(58, 58, 60);
    private static final Color TEXT_COLOR = Color.WHITE;

    private final char[][] letters = new char[ProtocolConstants.MAX_ATTEMPTS][ProtocolConstants.WORD_LENGTH];
    private final char[][] states = new char[ProtocolConstants.MAX_ATTEMPTS][ProtocolConstants.WORD_LENGTH];

    public WordleBoardPanel() {
        setBackground(BG_COLOR);
        setPreferredSize(new Dimension(340, 400));
        clear();
    }

    public void clear() {
        for (int r = 0; r < ProtocolConstants.MAX_ATTEMPTS; r++) {
            for (int c = 0; c < ProtocolConstants.WORD_LENGTH; c++) {
                letters[r][c] = ' ';
                states[r][c] = ' ';
            }
        }
        repaint();
    }

    public void setCommittedRow(int row, String word, String pattern) {
        if (row < 0 || row >= ProtocolConstants.MAX_ATTEMPTS) {
            return;
        }
        for (int c = 0; c < ProtocolConstants.WORD_LENGTH; c++) {
            letters[row][c] = c < word.length() ? Character.toUpperCase(word.charAt(c)) : ' ';
            states[row][c] = c < pattern.length() ? pattern.charAt(c) : 'B';
        }
        repaint();
    }

    public void setDraftRow(int row, String draft) {
        if (row < 0 || row >= ProtocolConstants.MAX_ATTEMPTS) {
            return;
        }
        for (int c = 0; c < ProtocolConstants.WORD_LENGTH; c++) {
            letters[row][c] = c < draft.length() ? Character.toUpperCase(draft.charAt(c)) : ' ';
            states[row][c] = ' ';
        }
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int rows = ProtocolConstants.MAX_ATTEMPTS;
        int cols = ProtocolConstants.WORD_LENGTH;
        int gap = 8;
        int pad = 12;

        int availW = getWidth() - 2 * pad - (cols - 1) * gap;
        int availH = getHeight() - 2 * pad - (rows - 1) * gap;
        int tileSize = Math.max(36, Math.min(availW / cols, availH / rows));

        int totalW = cols * tileSize + (cols - 1) * gap;
        int totalH = rows * tileSize + (rows - 1) * gap;
        int startX = (getWidth() - totalW) / 2;
        int startY = (getHeight() - totalH) / 2;

        g2.setFont(new Font("SansSerif", Font.BOLD, Math.max(20, tileSize / 2)));
        FontMetrics fm = g2.getFontMetrics();

        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int x = startX + c * (tileSize + gap);
                int y = startY + r * (tileSize + gap);
                char st = states[r][c];
                char ch = letters[r][c];

                if (st == 'G' || st == 'Y' || st == 'B') {
                    g2.setColor(switch (st) {
                        case 'G' -> GREEN_TILE;
                        case 'Y' -> YELLOW_TILE;
                        default -> GRAY_TILE;
                    });
                    g2.fillRoundRect(x, y, tileSize, tileSize, 8, 8);
                } else {
                    g2.setColor(BG_COLOR);
                    g2.fillRoundRect(x, y, tileSize, tileSize, 8, 8);
                    g2.setColor(ch == ' ' ? EMPTY_BORDER : DRAFT_BORDER);
                    g2.setStroke(new BasicStroke(2f));
                    g2.drawRoundRect(x + 1, y + 1, tileSize - 2, tileSize - 2, 8, 8);
                }

                if (ch != ' ') {
                    String s = String.valueOf(ch);
                    int tx = x + (tileSize - fm.stringWidth(s)) / 2;
                    int ty = y + (tileSize - fm.getHeight()) / 2 + fm.getAscent();
                    g2.setColor(TEXT_COLOR);
                    g2.drawString(s, tx, ty);
                }
            }
        }
        g2.dispose();
    }
}
