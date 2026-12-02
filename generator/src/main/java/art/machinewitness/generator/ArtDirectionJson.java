package art.machinewitness.generator;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Parses the {prompt, rationale, citations} object out of a model's reply for every writer that
 * can't be held to a response schema server-side. Gemini and Claude each constrain the shape at
 * the API level (responseSchema / outputConfig) and parse inline; ChatGPT, Grok, DeepSeek,
 * Mistral and Muse all come back as free text that merely promises to be JSON, so they share this.
 */
final class ArtDirectionJson {

    /** ChatGPT's web search cites inline as " ([example.com](https://...))" after a sentence. */
    private static final Pattern PAREN_LINK = Pattern.compile("\\s*\\(\\[[^\\]]*\\]\\([^)\\s]*\\)\\)");
    /** Any other markdown link: keep its text, drop the URL. */
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)\\]\\([^)\\s]*\\)");

    private ArtDirectionJson() {
    }

    static ArtDirection parse(String text, String writtenBy, String model) throws IOException {
        try {
            JsonObject obj = JsonParser.parseString(extractJsonObject(text, writtenBy)).getAsJsonObject();
            String prompt = stripLinks(obj.get("prompt").getAsString());
            String rationale = stripLinks(obj.get("rationale").getAsString());
            List<Citation> citations = new ArrayList<>();
            if (obj.has("citations") && obj.get("citations").isJsonArray()) {
                for (var element : obj.getAsJsonArray("citations")) {
                    if (!element.isJsonObject()) {
                        continue;
                    }
                    JsonObject c = element.getAsJsonObject();
                    if (c.has("quote") && c.has("headline")) {
                        citations.add(new Citation(
                                stripLinks(c.get("quote").getAsString()), c.get("headline").getAsString(), null, null));
                    }
                }
            }
            return new ArtDirection(prompt, rationale, writtenBy, ModelLabel.humanize(model), citations);
        } catch (RuntimeException e) {
            throw new UnusableAnswerException("Unexpected " + writtenBy + " JSON response shape: " + text, e);
        }
    }

    /**
     * Removes markdown links a search tool adds to the text. The site shows plain text, and a
     * citation's quote has to match the rationale word for word, so both get the same cleanup.
     */
    static String stripLinks(String text) {
        String withoutCitations = PAREN_LINK.matcher(text).replaceAll("");
        return LINK.matcher(withoutCitations).replaceAll("$1").strip();
    }

    /**
     * Pulls out just the {...} body in case the model wraps its JSON in prose or a markdown code
     * fence despite being told not to - the usual failure mode for a model answering a long
     * creative brief with a search tool in the loop.
     */
    private static String extractJsonObject(String text, String writtenBy) throws IOException {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end < start) {
            throw new UnusableAnswerException("No JSON object found in " + writtenBy + " response: " + text);
        }
        return text.substring(start, end + 1);
    }
}
