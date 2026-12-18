package wordle.common;

/**
 * Pure Wordle rules engine (stateless, zero I/O, easily unit-tested).
 *
 * Pattern codes:
 *  - 'G' = Green (exact letter in exact position)
 *  - 'Y' = Yellow (letter exists in secret at a different position, respecting letter counts)
 *  - 'B' = Gray/Black (letter not present, or all occurrences already accounted for)
 */
public final class WordleEngine {
    private WordleEngine() {}

    /**
     * Validates that a guess is exactly 5 ASCII alphabetic letters.
     */
    public static String normalizeAndValidate(String rawGuess) {
        if (rawGuess == null) {
            throw new IllegalArgumentException("guess must not be null");
        }
        String word = rawGuess.trim().toUpperCase();
        if (word.length() != ProtocolConstants.WORD_LENGTH) {
            throw new IllegalArgumentException("guess must be exactly " + ProtocolConstants.WORD_LENGTH + " letters");
        }
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (c < 'A' || c > 'Z') {
                throw new IllegalArgumentException("guess must contain only A-Z letters");
            }
        }
        return word;
    }

    /**
     * Evaluates a 5-letter guess against a 5-letter secret using official Wordle duplicate-letter rules.
     * Pass 1 marks exact matches ('G') and decrements remaining counts.
     * Pass 2 marks misplaced matches ('Y') only while remaining count > 0, else 'B'.
     */
    public static String evaluate(String secret, String guess) {
        String s = normalizeAndValidate(secret);
        String g = normalizeAndValidate(guess);

        char[] result = new char[ProtocolConstants.WORD_LENGTH];
        int[] remaining = new int[26];

        // Pass 1: exact matches
        for (int i = 0; i < ProtocolConstants.WORD_LENGTH; i++) {
            if (g.charAt(i) == s.charAt(i)) {
                result[i] = 'G';
            } else {
                remaining[s.charAt(i) - 'A']++;
            }
        }

        // Pass 2: present elsewhere vs absent
        for (int i = 0; i < ProtocolConstants.WORD_LENGTH; i++) {
            if (result[i] == 'G') {
                continue;
            }
            int idx = g.charAt(i) - 'A';
            if (remaining[idx] > 0) {
                result[i] = 'Y';
                remaining[idx]--;
            } else {
                result[i] = 'B';
            }
        }
        return new String(result);
    }

    public static boolean isWinPattern(String pattern) {
        return "GGGGG".equals(pattern);
    }

    /**
     * Converts a pattern like "GYBGB" into emoji tiles for chat/progress display without leaking letters.
     */
    public static String patternToEmoji(String pattern) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            switch (pattern.charAt(i)) {
                case 'G' -> sb.append("[G]");
                case 'Y' -> sb.append("[Y]");
                default -> sb.append("[_]");
            }
        }
        return sb.toString();
    }
}
