package wordle.client;

import java.io.IOException;

/**
 * Typed exception raised when the server refuses a request or a network failure occurs.
 */
public final class ClientException extends IOException {
    public ClientException(String message) {
        super(message);
    }

    public ClientException(String message, Throwable cause) {
        super(message, cause);
    }
}
