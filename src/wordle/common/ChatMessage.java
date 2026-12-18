package wordle.common;

import java.util.Map;

/**
 * Persistent chat message DTO.
 */
public record ChatMessage(
    long timestampMs,
    String sender,
    String text,
    boolean system
) {
    public Map<String, Object> toMap() {
        return JsonCodec.object(
            "timestamp", timestampMs,
            "sender", sender,
            "text", text,
            "system", system
        );
    }

    public static ChatMessage fromMap(Map<String, Object> map) {
        return new ChatMessage(
            JsonCodec.asLong(map, "timestamp", System.currentTimeMillis()),
            JsonCodec.asString(map, "sender", "SYSTEM"),
            JsonCodec.asString(map, "text", ""),
            JsonCodec.asBoolean(map, "system", false)
        );
    }
}
