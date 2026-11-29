package art.machinewitness.generator;

import java.io.IOException;

/**
 * Asks a writer for its piece, and asks once more if the answer comes back unusable. The same
 * brief usually works the second time, and the scheduled job never revisits a published week, so
 * without this one garbled answer costs a model its place. Anything else (HTTP, billing, network)
 * is thrown straight through: asking again wouldn't fix it.
 */
public final class AnswerRetry {

    private static final int MIN_PROMPT_CHARS = 40;
    private static final int MIN_RATIONALE_CHARS = 20;

    private AnswerRetry() {
    }

    public static ArtDirection write(ArtDirectionWriter writer, WeeklyDigest digest, String slug)
            throws IOException, InterruptedException {
        try {
            return attempt(writer, digest);
        } catch (UnusableAnswerException e) {
            System.out.println("Unusable answer from " + slug + ", asking once more - " + e.getMessage());
            return attempt(writer, digest);
        }
    }

    private static ArtDirection attempt(ArtDirectionWriter writer, WeeklyDigest digest)
            throws IOException, InterruptedException {
        ArtDirection direction = writer.write(digest);
        // A model that hits its token ceiling mid-response can come back with a technically-valid
        // but garbage object (seen in testing: a cut-off prompt and a rationale of just ",")
        // rather than throwing - catch that here too, not just exceptions.
        if (direction.prompt().length() < MIN_PROMPT_CHARS
                || direction.rationale().length() < MIN_RATIONALE_CHARS) {
            throw new UnusableAnswerException("response looks truncated (prompt="
                    + direction.prompt().length() + " chars, rationale="
                    + direction.rationale().length() + " chars)");
        }
        return direction;
    }
}
