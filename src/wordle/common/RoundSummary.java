package wordle.common;

import java.util.Map;

/**
 * Persistent active round summary stored in the database so server restarts preserve the ongoing round.
 */
public record RoundSummary(
    int roundNumber,
    String secretWord,
    long startedAtMs
) {
    public Map<String, Object> toMap() {
        return JsonCodec.object(
            "round_number", roundNumber,
            "secret_word", secretWord,
            "started_at", startedAtMs
        );
    }

    public static RoundSummary fromMap(Map<String, Object> map) {
        return new RoundSummary(
            JsonCodec.asInt(map, "round_number", 1),
            JsonCodec.asString(map, "secret_word", "CRANE"),
            JsonCodec.asLong(map, "started_at", System.currentTimeMillis())
        );
    }
}
