package mindagent.agent;

import arc.func.Cons;
import arc.util.serialization.Jval;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dedicated daemon SSE reader for OpenCode v2.4.0 {@code GET /api/event}.
 * Implemented purely on {@code java.base} ({@link HttpURLConnection}) for Mindustry's jlink JRE.
 */
public class OpenCodeSseClient{
    private static final class ToolTracker{
        private final String toolName;
        private final long startNanos;
        private final String argsSummary;

        private ToolTracker(String toolName, long startNanos, String argsSummary){
            this.toolName = toolName;
            this.startNanos = startNanos;
            this.argsSummary = argsSummary;
        }

        private String toolName(){ return toolName; }
        private long startNanos(){ return startNanos; }
        private String argsSummary(){ return argsSummary; }
    }

    private static final long[] BACKOFF_MS = {1000L, 2000L, 5000L};

    private final Cons<AgentEvent> emitter;
    private final Map<String, ToolTracker> activeTools = new ConcurrentHashMap<>();
    private final Map<String, String> lastMessageBySession = new ConcurrentHashMap<>();

    private volatile AtomicBoolean currentRun = null;
    private volatile String baseUrl = "";
    private volatile String authHeader = "";
    private volatile Thread readerThread;
    private volatile HttpURLConnection activeConn;

    public OpenCodeSseClient(Cons<AgentEvent> emitter){
        this.emitter = emitter;
    }

    public synchronized void start(String baseUrl, String authHeader){
        stop();
        String normalizedUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        String effectiveAuth = authHeader == null ? "" : authHeader;
        this.baseUrl = normalizedUrl;
        this.authHeader = effectiveAuth;

        AtomicBoolean runFlag = new AtomicBoolean(true);
        this.currentRun = runFlag;

        Thread t = new Thread(() -> runLoop(runFlag, normalizedUrl, effectiveAuth), "mindagent-opencode-sse");
        t.setDaemon(true);
        this.readerThread = t;
        t.start();
    }

    public synchronized void stop(){
        AtomicBoolean prev = this.currentRun;
        this.currentRun = null;
        if(prev != null){
            prev.set(false);
        }
        HttpURLConnection conn = this.activeConn;
        this.activeConn = null;
        if(conn != null){
            try{
                conn.disconnect();
            }catch(Exception ignored){
            }
        }
        Thread t = this.readerThread;
        this.readerThread = null;
        if(t != null){
            t.interrupt();
        }
        activeTools.clear();
        lastMessageBySession.clear();
    }

    public boolean isRunning(){
        AtomicBoolean run = this.currentRun;
        return run != null && run.get();
    }

    private void runLoop(AtomicBoolean runFlag, String url, String auth){
        int attempt = 0;
        boolean wasReconnecting = false;
        while(runFlag.get()){
            HttpURLConnection conn = null;
            try{
                conn = (HttpURLConnection)URI.create(url + "/api/event").toURL().openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(0);
                conn.setRequestProperty("Accept", "text/event-stream");
                if(!auth.isEmpty()){
                    conn.setRequestProperty("Authorization", auth);
                }
                if(!runFlag.get()) break;
                this.activeConn = conn;

                int status = conn.getResponseCode();
                if(status < 200 || status >= 300){
                    throw new IllegalStateException("SSE endpoint returned HTTP " + status);
                }

                if(wasReconnecting && runFlag.get()){
                    wasReconnecting = false;
                    emitter.get(new AgentEvent.StateChanged(
                        AgentBackend.ConnectionState.CONNECTED,
                        "Reconnected to " + url
                    ));
                }
                attempt = 0;

                try(InputStream is = conn.getInputStream();
                    BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))){
                    StringBuilder dataBuf = new StringBuilder();
                    String line;
                    while(runFlag.get() && (line = reader.readLine()) != null){
                        if(line.isEmpty()){
                            if(dataBuf.length() > 0){
                                processEventJson(dataBuf.toString());
                                dataBuf.setLength(0);
                            }
                            continue;
                        }
                        if(line.startsWith(":")){
                            continue;
                        }
                        if(line.startsWith("data:")){
                            String part = line.substring(5);
                            if(part.startsWith(" ")) part = part.substring(1);
                            if(dataBuf.length() > 0) dataBuf.append('\n');
                            dataBuf.append(part);
                        }
                    }
                    if(runFlag.get() && dataBuf.length() > 0){
                        processEventJson(dataBuf.toString());
                    }
                }
                if(runFlag.get()){
                    throw new IOException("SSE stream closed by server");
                }
            }catch(Exception e){
                if(!runFlag.get()) break;
                long waitMs = BACKOFF_MS[Math.min(attempt, BACKOFF_MS.length - 1)];
                attempt++;
                wasReconnecting = true;
                emitter.get(new AgentEvent.StateChanged(
                    AgentBackend.ConnectionState.RECONNECTING,
                    "SSE stream disconnected (" + safeMsg(e) + "), retrying in " + waitMs + "ms"
                ));
                try{
                    Thread.sleep(waitMs);
                }catch(InterruptedException ie){
                    if(!runFlag.get()) break;
                }
            }finally{
                if(conn != null){
                    try{
                        conn.disconnect();
                    }catch(Exception ignored){
                    }
                }
                if(this.activeConn == conn){
                    this.activeConn = null;
                }
            }
        }
    }

    /** Parses a single OpenCode {@code V2Event} JSON payload and emits mapped {@link AgentEvent}s. */
    public void processEventJson(String rawJson){
        if(rawJson == null || rawJson.trim().isEmpty()) return;
        Jval root;
        try{
            root = Jval.read(rawJson);
        }catch(Exception ignored){
            return;
        }
        if(root == null || !root.isObject()) return;

        String type = root.getString("type", "");
        Jval data = root.has("data") && root.get("data").isObject() ? root.get("data") : Jval.newObject();
        String sessionId = data.getString("sessionID", "");
        String msgId = data.getString("assistantMessageID", "");
        if(!sessionId.isEmpty() && !msgId.isEmpty()){
            lastMessageBySession.put(sessionId, msgId);
        }

        switch(type){
            case "session.text.delta" -> {
                String delta = data.getString("delta", "");
                if(!delta.isEmpty()){
                    emitter.get(new AgentEvent.TextDelta(sessionId, msgId, delta));
                }
            }
            case "session.reasoning.delta" -> {
                String delta = data.getString("delta", "");
                if(!delta.isEmpty()){
                    emitter.get(new AgentEvent.ThinkingDelta(sessionId, msgId, delta));
                }
            }
            case "session.tool.input.started" -> {
                String callId = data.getString("id", "");
                String toolName = extractToolName(data);
                activeTools.put(callId, new ToolTracker(toolName, System.nanoTime(), ""));
                emitter.get(new AgentEvent.ToolCallUpdated(sessionId, callId, toolName, "pending", "", "", 0L));
            }
            case "session.tool.called" -> {
                String callId = data.getString("id", "");
                String toolName = extractToolName(data);
                String argsSummary = summarize(data.get("input"), 240);
                ToolTracker existing = activeTools.get(callId);
                long startNanos = existing != null ? existing.startNanos : System.nanoTime();
                if("tool".equals(toolName) && existing != null){
                    toolName = existing.toolName;
                }
                activeTools.put(callId, new ToolTracker(toolName, startNanos, argsSummary));
                emitter.get(new AgentEvent.ToolCallUpdated(sessionId, callId, toolName, "running", argsSummary, "", 0L));
            }
            case "session.tool.success" -> {
                String callId = data.getString("id", "");
                ToolTracker tracker = activeTools.remove(callId);
                String toolName = tracker != null ? tracker.toolName : extractToolName(data);
                String argsSummary = tracker != null ? tracker.argsSummary : "";
                long durationMs = tracker != null ? Math.max(0L, (System.nanoTime() - tracker.startNanos) / 1_000_000L) : 0L;
                String output = extractToolContent(data.get("content"));
                emitter.get(new AgentEvent.ToolCallUpdated(sessionId, callId, toolName, "completed", argsSummary, output, durationMs));
            }
            case "session.tool.failed" -> {
                String callId = data.getString("id", "");
                ToolTracker tracker = activeTools.remove(callId);
                String toolName = tracker != null ? tracker.toolName : extractToolName(data);
                String argsSummary = tracker != null ? tracker.argsSummary : "";
                long durationMs = tracker != null ? Math.max(0L, (System.nanoTime() - tracker.startNanos) / 1_000_000L) : 0L;
                String err = extractError(data.get("error"));
                emitter.get(new AgentEvent.ToolCallUpdated(sessionId, callId, toolName, "error", argsSummary, err, durationMs));
            }
            case "permission.asked" -> {
                String reqId = data.getString("id", "");
                String action = data.getString("action", "permission");
                String resources = summarizeResources(data.get("resources"));
                String message = data.getString("message", "");
                emitter.get(new AgentEvent.PermissionRequested(
                    new PermissionRequest(reqId, sessionId, action, resources, message)
                ));
            }
            case "form.created" -> {
                Jval formObj = data.has("form") && data.get("form").isObject() ? data.get("form") : data;
                FormPrompt form = parseForm(formObj);
                if(form != null){
                    emitter.get(new AgentEvent.FormRequested(form));
                }
            }
            case "session.usage.updated" -> {
                Jval tokens = data.has("tokens") && data.get("tokens").isObject() ? data.get("tokens") : Jval.newObject();
                long input = tokens.getLong("input", 0L);
                long output = tokens.getLong("output", 0L);
                long reasoning = tokens.getLong("reasoning", 0L);
                double cost = data.getDouble("cost", 0d);
                emitter.get(new AgentEvent.UsageUpdated(sessionId, input, output, reasoning, cost));
            }
            case "session.execution.succeeded" -> {
                String lastMsg = lastMessageBySession.getOrDefault(sessionId, msgId);
                emitter.get(new AgentEvent.TurnFinished(sessionId, lastMsg, false));
            }
            case "session.execution.interrupted" -> {
                String lastMsg = lastMessageBySession.getOrDefault(sessionId, msgId);
                emitter.get(new AgentEvent.TurnFinished(sessionId, lastMsg, true));
            }
            case "session.execution.failed" -> {
                String lastMsg = lastMessageBySession.getOrDefault(sessionId, msgId);
                String err = extractError(data.get("error"));
                emitter.get(new AgentEvent.ErrorOccurred(sessionId, lastMsg, err));
            }
            default -> {
                // Ignore unrelated OpenCode event types
            }
        }
    }

    private static FormPrompt parseForm(Jval obj){
        String id = obj.getString("id", "");
        String sessionId = obj.getString("sessionID", "");
        String title = obj.getString("title", "Input requested");
        if(id.isEmpty()) return null;

        List<FormPrompt.FormField> fields = new ArrayList<>();
        if(obj.has("fields") && obj.get("fields").isArray()){
            for(Jval f : obj.get("fields").asArray()){
                if(f == null || !f.isObject()) continue;
                String name = f.getString("name", f.getString("id", "field_" + fields.size()));
                String label = f.getString("label", f.getString("title", name));
                String ftype = f.getString("type", "text");
                boolean required = f.getBool("required", false);
                List<String> options = new ArrayList<>();
                if(f.has("options") && f.get("options").isArray()){
                    for(Jval opt : f.get("options").asArray()){
                        if(opt == null || opt.isNull()) continue;
                        if(opt.isString()){
                            options.add(opt.asString());
                        }else if(opt.isObject()){
                            String val = opt.getString("value", opt.getString("label", ""));
                            if(!val.isEmpty()) options.add(val);
                        }
                    }
                }
                fields.add(new FormPrompt.FormField(name, label, ftype, options, required));
            }
        }
        return new FormPrompt(id, sessionId, title, fields);
    }

    private static String extractToolName(Jval data){
        if(data.has("native") && data.get("native").isObject()){
            Jval n = data.get("native");
            String name = n.getString("toolName", "");
            if(!name.isEmpty()) return name;
            name = n.getString("name", "");
            if(!name.isEmpty()) return name;
        }
        String direct = data.getString("toolName", "");
        if(!direct.isEmpty()) return direct;
        direct = data.getString("name", "");
        if(!direct.isEmpty()) return direct;
        return "tool";
    }

    private static String extractToolContent(Jval content){
        if(content == null || content.isNull()) return "";
        if(content.isString()) return content.asString();
        if(content.isArray()){
            StringBuilder sb = new StringBuilder();
            for(Jval item : content.asArray()){
                if(item == null || item.isNull()) continue;
                if(item.isObject() && item.has("text") && item.get("text").isString()){
                    if(sb.length() > 0) sb.append('\n');
                    sb.append(item.getString("text", ""));
                }else{
                    if(sb.length() > 0) sb.append('\n');
                    sb.append(summarize(item, 400));
                }
            }
            return sb.toString();
        }
        return summarize(content, 400);
    }

    private static String extractError(Jval err){
        if(err == null || err.isNull()) return "Unknown error";
        if(err.isString()) return err.asString();
        if(err.isObject()){
            String msg = err.getString("message", "");
            if(!msg.isEmpty()) return msg;
            String code = err.getString("code", "");
            if(!code.isEmpty()) return code;
        }
        return summarize(err, 300);
    }

    private static String summarizeResources(Jval res){
        if(res == null || !res.isArray() || res.asArray().size == 0) return "";
        StringBuilder sb = new StringBuilder();
        for(Jval item : res.asArray()){
            if(item == null || item.isNull()) continue;
            if(sb.length() > 0) sb.append(", ");
            sb.append(item.isString() ? item.asString() : item.toString(Jval.Jformat.plain));
        }
        String s = sb.toString();
        return s.length() > 240 ? s.substring(0, 240) + "..." : s;
    }

    private static String summarize(Jval val, int maxLen){
        if(val == null || val.isNull()) return "";
        String s = val.isString() ? val.asString() : val.toString(Jval.Jformat.plain);
        return s.length() > maxLen ? s.substring(0, maxLen) + "..." : s;
    }

    private static String safeMsg(Throwable t){
        String m = t.getMessage();
        return (m == null || m.trim().isEmpty()) ? t.getClass().getSimpleName() : m;
    }
}
