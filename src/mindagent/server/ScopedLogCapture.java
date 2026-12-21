package mindagent.server;

import arc.util.Log;
import arc.util.Strings;

/**
 * Temporarily wraps {@link Log#logger} to capture formatted log lines emitted during
 * a synchronous command execution, while still forwarding every message to the original logger.
 */
public final class ScopedLogCapture{
    public static final int MAX_LINES = 200;
    public static final int MAX_CHARS = 16_000;

    public record CaptureResult(String output, int lineCount, boolean truncated){}

    private ScopedLogCapture(){}

    public static CaptureResult capture(Runnable action){
        Log.LogHandler previous = Log.logger;
        StringBuilder buffer = new StringBuilder();
        int[] lineCount = {0};
        boolean[] truncated = {false};

        Log.logger = (level, text) -> {
            if(previous != null){
                previous.log(level, text);
            }
            String clean = text == null ? "" : Strings.stripColors(Log.removeColors(text));
            synchronized(buffer){
                if(lineCount[0] >= MAX_LINES || buffer.length() >= MAX_CHARS){
                    truncated[0] = true;
                    return;
                }
                if(buffer.length() > 0){
                    buffer.append('\n');
                }
                int remaining = MAX_CHARS - buffer.length();
                if(clean.length() > remaining){
                    buffer.append(clean, 0, Math.max(0, remaining));
                    truncated[0] = true;
                }else{
                    buffer.append(clean);
                }
                lineCount[0]++;
            }
        };

        try{
            if(action != null){
                action.run();
            }
        }finally{
            Log.logger = previous;
        }

        return new CaptureResult(buffer.toString(), lineCount[0], truncated[0]);
    }
}
