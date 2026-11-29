package art.machinewitness.generator;

import java.io.IOException;

/** The API call succeeded, but the model's answer was malformed, cut off or missing. */
public final class UnusableAnswerException extends IOException {

    public UnusableAnswerException(String message) {
        super(message);
    }

    public UnusableAnswerException(String message, Throwable cause) {
        super(message, cause);
    }
}
