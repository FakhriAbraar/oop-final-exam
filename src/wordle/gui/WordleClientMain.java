package wordle.gui;

import wordle.common.ProtocolConstants;

import javax.swing.SwingUtilities;

/**
 * Entry point for launching the Wordle Arena Swing GUI client.
 *
 * Usage:
 *   java -cp out wordle.gui.WordleClientMain [--host 127.0.0.1] [--port 5060] [--user Player1] [--autoconnect]
 */
public final class WordleClientMain {
    public static void main(String[] args) {
        String host = ProtocolConstants.DEFAULT_HOST;
        int port = ProtocolConstants.DEFAULT_PORT;
        String user = "Player" + (10 + (int) (Math.random() * 90));
        boolean autoConnect = false;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--host" -> host = args[++i];
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--user" -> user = args[++i];
                case "--autoconnect" -> autoConnect = true;
                default -> {
                    if (args[i].matches("\\d+")) {
                        port = Integer.parseInt(args[i]);
                    }
                }
            }
        }

        final String fHost = host;
        final int fPort = port;
        final String fUser = user;
        final boolean fAuto = autoConnect;

        SwingUtilities.invokeLater(() -> {
            WordleFrame frame = new WordleFrame(fHost, fPort, fUser);
            frame.setVisible(true);
            if (fAuto) {
                frame.triggerConnect();
            }
        });
    }
}
