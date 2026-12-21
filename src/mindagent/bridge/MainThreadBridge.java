package mindagent.bridge;

import java.util.concurrent.Callable;
import java.util.regex.Pattern;

/**
 * Marshals work from background HTTP/SSE threads onto Mindustry's main game thread.
 */
public interface MainThreadBridge{
    Pattern CLOSING_TAG_PATTERN = Pattern.compile("</\\s*untrusted_game_data\\s*>", Pattern.CASE_INSENSITIVE);
    Pattern OPENING_TAG_PATTERN = Pattern.compile("<\\s*untrusted_game_data\\b", Pattern.CASE_INSENSITIVE);

    /** Executes work on Mindustry's main thread and waits up to {@code timeoutMs}. */
    <T> T call(Callable<T> task, long timeoutMs) throws Exception;

    /** Convenience overload using the default timeout (3000 ms). */
    default <T> T call(Callable<T> task) throws Exception{
        return call(task, 3000L);
    }

    /** Posts fire-and-forget work to the main thread. */
    void post(Runnable task);

    /**
     * Wraps untrusted in-game text (chat, player names, Message Blocks, logic comments)
     * in explicit XML delimiter tags so the LLM treats it strictly as data.
     */
    static String untrusted(String source, String raw){
        String safeSource = source == null ? "game" : source.replaceAll("[^a-zA-Z0-9_.:-]", "_");
        String body = raw == null ? "" : raw;
        body = CLOSING_TAG_PATTERN.matcher(body).replaceAll("&lt;/untrusted_game_data&gt;");
        body = OPENING_TAG_PATTERN.matcher(body).replaceAll("&lt;untrusted_game_data");
        return "<untrusted_game_data source=\"" + safeSource + "\">" + body + "</untrusted_game_data>";
    }
}
