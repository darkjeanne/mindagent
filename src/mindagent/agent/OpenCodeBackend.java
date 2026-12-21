package mindagent.agent;

import arc.func.Cons;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.serialization.Jval;
import mindagent.config.AgentConfig;

import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * {@link AgentBackend} implementation targeting OpenCode v2.4.0 REST + SSE APIs.
 * Implemented purely on {@code java.base} ({@link HttpURLConnection} + {@link Socket} for PATCH)
 * so it runs inside Mindustry's stripped jlink JRE 25.
 */
public class OpenCodeBackend implements AgentBackend{
    private static final String MCP_SERVER_NAME = "mindagent";

    private record HttpReply(int statusCode, String body){}

    private final AgentConfig config;
    private final OpenCodeProcessManager processManager;
    private final ExecutorService httpExecutor;
    private final OpenCodeSseClient sseClient;
    private final CopyOnWriteArrayList<Cons<AgentEvent>> listeners = new CopyOnWriteArrayList<>();

    private volatile ConnectionState state = ConnectionState.DISCONNECTED;
    private volatile String activeBaseUrl = "";
    private volatile String activeAuthHeader = "";
    private volatile String activeMcpUrl = "";
    private volatile String activeMcpBearerToken = "";
    private final Set<String> registeredMcpDirs = ConcurrentHashMap.newKeySet();

    public OpenCodeBackend(AgentConfig config){
        this.config = config;
        this.processManager = new OpenCodeProcessManager(config);
        AtomicInteger n = new AtomicInteger(1);
        this.httpExecutor = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "mindagent-oc-http-" + n.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
        this.sseClient = new OpenCodeSseClient(this::emit);
    }

    @Override
    public synchronized void start(String mcpUrl, String mcpBearerToken){
        setState(ConnectionState.STARTING, "Connecting to OpenCode...");
        try{
            String url;
            String password;
            if(config.autoSpawnOpenCode()){
                processManager.start(config.workspaceDir());
                url = processManager.baseUrl();
                password = processManager.password();
                this.activeBaseUrl = url;
                this.activeAuthHeader = buildBasicAuth(config.openCodeUsername(), password);
                waitForServerReady(15_000L);
            }else{
                url = normalizeUrl(config.openCodeUrl());
                password = config.openCodePassword();
                this.activeBaseUrl = url;
                this.activeAuthHeader = buildBasicAuth(config.openCodeUsername(), password);
                checkInfo();
            }

            if(mcpUrl != null && !mcpUrl.isBlank() && mcpBearerToken != null && !mcpBearerToken.isBlank()){
                registerMcpServer(mcpUrl, mcpBearerToken);
            }

            sseClient.start(activeBaseUrl, activeAuthHeader);
            setState(ConnectionState.CONNECTED, "Connected to " + activeBaseUrl);
        }catch(ConnectException ce){
            String hint = "Cannot reach OpenCode at " + activeBaseUrl
                + ". Enable Auto-spawn in Auth / Models tab or start 'opencode serve'.";
            Log.warn("[MindAgent] @", hint);
            setState(ConnectionState.ERROR, hint);
        }catch(Exception e){
            String msg = safeMsg(e);
            if(msg.toLowerCase(Locale.ROOT).contains("connection refused")){
                msg = "Cannot reach OpenCode at " + activeBaseUrl
                    + ". Enable Auto-spawn in Auth / Models tab or start 'opencode serve'.";
            }
            Log.warn("[MindAgent] OpenCode backend failed to start: @", msg);
            setState(ConnectionState.ERROR, msg);
        }
    }

    @Override
    public synchronized void stop(){
        sseClient.stop();
        if(!activeBaseUrl.isEmpty()){
            for(String dir : registeredMcpDirs){
                try{
                    executeHttp("DELETE", "/api/experimental/mcp/" + MCP_SERVER_NAME + locationQueryFor(dir), null, 1);
                }catch(Exception ignored){
                }
            }
        }
        registeredMcpDirs.clear();
        activeMcpUrl = "";
        activeMcpBearerToken = "";
        processManager.stop();
        activeBaseUrl = "";
        activeAuthHeader = "";
        setState(ConnectionState.DISCONNECTED, "Stopped");
    }

    @Override
    public ConnectionState state(){
        return state;
    }

    @Override
    public String baseUrl(){
        return activeBaseUrl;
    }

    @Override
    public CompletableFuture<AgentSession> createSession(
        String workspaceDir, String title, String agentId, String modelProvider, String modelId
    ){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            String absDir = Path.of((workspaceDir == null || workspaceDir.isBlank()) ? config.workspaceDir() : workspaceDir)
                .toAbsolutePath().normalize().toString();

            registerMcpForDirectory(absDir);

            Jval body = Jval.newObject();
            if(title != null && !title.isBlank()){
                body.put("title", title.trim());
            }
            String effAgent = (agentId != null && !agentId.isBlank()) ? agentId.trim() : config.defaultAgentId();
            if(!effAgent.isEmpty()){
                body.put("agent", effAgent);
            }
            String effProv = (modelProvider != null && !modelProvider.isBlank()) ? modelProvider.trim() : config.defaultModelProvider();
            String effMod = (modelId != null && !modelId.isBlank()) ? modelId.trim() : config.defaultModelId();
            if(!effProv.isEmpty() && !effMod.isEmpty()){
                body.put("model", Jval.newObject().put("providerID", effProv).put("id", effMod));
            }
            body.put("location", Jval.newObject().put("directory", absDir));

            Jval resp = sendJson("POST", "/api/session", body, 15);
            Jval info = unwrapObject(resp);
            AgentSession session = parseSession(info, title == null ? "" : title, absDir);
            if(session.id().isEmpty()){
                throw new IllegalStateException("OpenCode /api/session response did not include session id: "
                    + truncate(resp.toString(Jval.Jformat.plain), 200));
            }

            try{
                Jval instrBody = Jval.newObject().put("value", MindAgentPrompt.SYSTEM_INSTRUCTIONS);
                sendJson("PUT", "/api/experimental/session/" + encodeSegment(session.id()) + "/instructions/entries/mindagent", instrBody, 10);
            }catch(Exception e){
                Log.warn("[MindAgent] Failed to set session instructions on @: @", session.id(), safeMsg(e));
            }

            return session;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Seq<AgentSession>> listSessions(){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            Jval parsed = sendJson("GET", "/api/session", null, 10);
            Seq<AgentSession> out = new Seq<>();
            Jval arr = unwrapArray(parsed, "sessions");
            if(arr != null){
                List<Jval> rawItems = new ArrayList<>();
                for(Jval item : arr.asArray()){
                    if(item != null && item.isObject()){
                        rawItems.add(item);
                    }
                }
                rawItems.sort(Comparator.comparingLong(OpenCodeBackend::sessionUpdatedAt).reversed());
                for(Jval item : rawItems){
                    AgentSession s = parseSession(item, "", "");
                    if(!s.id().isEmpty()) out.add(s);
                }
            }
            return out;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Seq<AgentMessage>> getSessionMessages(String sessionId){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank()) return new Seq<>();
            Jval parsed = sendJson("GET", "/api/session/" + encodeSegment(sessionId) + "/message", null, 15);
            Jval arr = unwrapArray(parsed, "messages");
            Seq<AgentMessage> out = new Seq<>();
            if(arr == null) return out;

            List<Jval> rawItems = new ArrayList<>();
            for(Jval item : arr.asArray()){
                if(item != null && item.isObject()){
                    rawItems.add(item);
                }
            }
            if(rawItems.size() >= 2){
                Jval first = rawItems.get(0);
                Jval last = rawItems.get(rawItems.size() - 1);
                long firstTs = messageCreatedAt(first);
                long lastTs = messageCreatedAt(last);
                String firstId = first.getString("id", "");
                String lastId = last.getString("id", "");
                if(firstTs > lastTs || (firstTs == lastTs && firstId.compareTo(lastId) > 0)){
                    Collections.reverse(rawItems);
                }
            }
            rawItems.sort(Comparator.comparingLong(OpenCodeBackend::messageCreatedAt));

            for(Jval item : rawItems){
                String id = item.getString("id", "");
                String type = item.getString("type", "");
                long ts = messageCreatedAt(item);

                if("user".equals(type)){
                    String text = item.getString("text", "");
                    if(!text.isEmpty()){
                        out.add(new AgentMessage(id, AgentMessage.Role.USER, text, ts));
                    }
                }else if("assistant".equals(type)){
                    if(item.has("content") && item.get("content").isArray()){
                        for(Jval part : item.get("content").asArray()){
                            if(part == null || !part.isObject()) continue;
                            String pType = part.getString("type", "");
                            if("text".equals(pType)){
                                String t = part.getString("text", "");
                                if(!t.isEmpty()) out.add(new AgentMessage(id, AgentMessage.Role.ASSISTANT, t, ts));
                            }else if("reasoning".equals(pType)){
                                String t = part.getString("text", "");
                                if(!t.isEmpty()) out.add(new AgentMessage(id, AgentMessage.Role.THINKING, t, ts));
                            }else if("tool".equals(pType)){
                                String name = part.getString("name", part.getString("toolName", "tool"));
                                String status = part.getString("status", "completed");
                                out.add(new AgentMessage(id, AgentMessage.Role.TOOL, name + " [" + status + "]", ts));
                            }
                        }
                    }
                    if(item.has("error") && !item.get("error").isNull()){
                        String errMsg = extractErrorMessage(item.get("error"));
                        if(!errMsg.isEmpty()){
                            out.add(new AgentMessage(id, AgentMessage.Role.ERROR, errMsg, ts));
                        }
                    }
                }else if("shell".equals(type)){
                    String cmd = item.getString("command", "");
                    if(!cmd.isEmpty()){
                        out.add(new AgentMessage(id, AgentMessage.Role.SYSTEM, "$ " + cmd, ts));
                    }
                }
            }
            return out;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> renameSession(String sessionId, String title){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank()) throw new IllegalArgumentException("sessionId is required");
            Jval body = Jval.newObject().put("title", title == null ? "" : title.trim());
            sendVoid("PATCH", "/api/session/" + encodeSegment(sessionId), body, 10);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> deleteSession(String sessionId){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank()) return;
            sendVoid("DELETE", "/api/session/" + encodeSegment(sessionId), null, 10);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<AgentSession> forkSession(String sessionId, String beforeMessageId){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank()) throw new IllegalArgumentException("sessionId is required");
            Jval body = Jval.newObject();
            if(beforeMessageId != null && !beforeMessageId.isBlank()){
                body.put("before", beforeMessageId.trim());
            }
            Jval resp = sendJson("POST", "/api/session/" + encodeSegment(sessionId) + "/fork", body, 15);
            return parseSession(unwrapObject(resp), "Forked session", config.workspaceDir());
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> compactSession(String sessionId){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank()) throw new IllegalArgumentException("sessionId is required");
            sendVoid("POST", "/api/session/" + encodeSegment(sessionId) + "/compact", Jval.newObject(), 30);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Seq<FileDiffInfo>> getSessionDiff(String sessionId){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            Seq<FileDiffInfo> out = new Seq<>();
            if(sessionId == null || sessionId.isBlank()) return out;
            Jval parsed = sendJson("GET", "/api/session/" + encodeSegment(sessionId) + "/diff", null, 15);
            Jval arr = unwrapArray(parsed, "diffs");
            if(arr == null) return out;
            for(Jval item : arr.asArray()){
                if(item == null || !item.isObject()) continue;
                out.add(new FileDiffInfo(
                    item.getString("file", ""),
                    item.getString("status", "modified"),
                    item.getInt("additions", 0),
                    item.getInt("deletions", 0),
                    item.getString("patch", "")
                ));
            }
            return out;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> revertSession(String sessionId, String messageId, boolean revertFiles){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank() || messageId == null || messageId.isBlank()){
                throw new IllegalArgumentException("sessionId and messageId are required");
            }
            String encSession = encodeSegment(sessionId);
            Jval body = Jval.newObject().put("messageID", messageId).put("files", revertFiles);
            sendVoid("POST", "/api/session/" + encSession + "/revert/stage", body, 15);
            sendVoid("POST", "/api/session/" + encSession + "/revert/commit", Jval.newObject(), 15);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> sendPrompt(String sessionId, String text, String contextHeader, List<String> fileUris){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank()){
                throw new IllegalArgumentException("sessionId is required");
            }
            String finalText = (contextHeader == null || contextHeader.isBlank())
                ? (text == null ? "" : text)
                : contextHeader.trim() + "\n\n" + (text == null ? "" : text);
            Jval body = Jval.newObject().put("text", finalText);
            if(fileUris != null && !fileUris.isEmpty()){
                Jval files = Jval.newArray();
                for(String uri : fileUris){
                    if(uri != null && !uri.isBlank()){
                        files.add(Jval.newObject().put("uri", uri));
                    }
                }
                if(files.asArray().size > 0){
                    body.put("files", files);
                }
            }
            sendVoid("POST", "/api/session/" + encodeSegment(sessionId) + "/prompt", body, 30);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> runShell(String sessionId, String command){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank()){
                throw new IllegalArgumentException("sessionId is required");
            }
            Jval body = Jval.newObject().put("command", command == null ? "" : command);
            sendVoid("POST", "/api/session/" + encodeSegment(sessionId) + "/shell", body, 30);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> abort(String sessionId){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank()) return;
            sendVoid("POST", "/api/session/" + encodeSegment(sessionId) + "/interrupt", null, 10);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> replyPermission(String sessionId, String requestId, String decision){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank() || requestId == null || requestId.isBlank()){
                throw new IllegalArgumentException("sessionId and requestId are required");
            }
            String normalized = normalizeDecision(decision);
            Jval body = Jval.newObject().put("decision", normalized);
            sendVoid("POST", "/api/session/" + encodeSegment(sessionId) + "/permission/" + encodeSegment(requestId) + "/reply", body, 10);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> replyForm(String sessionId, String formId, Jval answer){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank() || formId == null || formId.isBlank()){
                throw new IllegalArgumentException("sessionId and formId are required");
            }
            Jval body = Jval.newObject().put("answer", answer == null ? Jval.newObject() : answer);
            sendVoid("POST", "/api/session/" + encodeSegment(sessionId) + "/form/" + encodeSegment(formId) + "/reply", body, 15);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Seq<ModelInfo>> listModels(){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            Jval parsed = sendJson("GET", "/api/model" + locationQuery(), null, 15);
            Jval arr = unwrapArray(parsed, "models");
            Seq<ModelInfo> out = new Seq<>();
            if(arr == null) return out;
            for(Jval item : arr.asArray()){
                if(item == null || !item.isObject()) continue;
                ModelInfo info = parseModel(item);
                if(!info.id().isEmpty()) out.add(info);
            }
            return out;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<ModelInfo> getDefaultModel(){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            Jval parsed = sendJson("GET", "/api/model/default" + locationQuery(), null, 10);
            Jval data = parsed.has("data") ? parsed.get("data") : parsed;
            if(data == null || data.isNull() || !data.isObject()) return null;
            ModelInfo info = parseModel(data);
            return info.id().isEmpty() ? null : info;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> setSessionModel(String sessionId, String providerId, String modelId){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank() || providerId == null || modelId == null){
                throw new IllegalArgumentException("sessionId, providerId, and modelId are required");
            }
            Jval body = Jval.newObject().put("model",
                Jval.newObject().put("providerID", providerId.trim()).put("id", modelId.trim()));
            sendVoid("POST", "/api/session/" + encodeSegment(sessionId) + "/model", body, 10);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Seq<AgentInfo>> listAgents(){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            Jval parsed = sendJson("GET", "/api/agent" + locationQuery(), null, 10);
            Jval arr = unwrapArray(parsed, "agents");
            Seq<AgentInfo> out = new Seq<>();
            if(arr == null) return out;
            for(Jval item : arr.asArray()){
                if(item == null || !item.isObject()) continue;
                String id = item.getString("id", "");
                if(id.isEmpty()) continue;
                out.add(new AgentInfo(
                    id,
                    item.getString("name", id),
                    item.getString("description", ""),
                    item.getString("mode", "all"),
                    item.getBool("hidden", false)
                ));
            }
            return out;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> setSessionAgent(String sessionId, String agentId){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank() || agentId == null || agentId.isBlank()){
                throw new IllegalArgumentException("sessionId and agentId are required");
            }
            sendVoid("POST", "/api/session/" + encodeSegment(sessionId) + "/agent",
                Jval.newObject().put("agent", agentId.trim()), 10);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Seq<CommandInfo>> listCommands(){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            Jval parsed = sendJson("GET", "/api/command" + locationQuery(), null, 10);
            Jval arr = unwrapArray(parsed, "commands");
            Seq<CommandInfo> out = new Seq<>();
            if(arr == null) return out;
            for(Jval item : arr.asArray()){
                if(item == null || !item.isObject()) continue;
                String name = item.getString("name", "");
                if(name.isEmpty()) continue;
                out.add(new CommandInfo(name, item.getString("description", "")));
            }
            return out;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> runCommand(String sessionId, String commandName, String text){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(sessionId == null || sessionId.isBlank() || commandName == null || commandName.isBlank()){
                throw new IllegalArgumentException("sessionId and commandName are required");
            }
            Jval body = Jval.newObject()
                .put("name", commandName.trim())
                .put("text", text == null ? "" : text);
            sendVoid("POST", "/api/session/" + encodeSegment(sessionId) + "/command", body, 30);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Seq<SkillInfo>> listSkills(){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            Jval parsed = sendJson("GET", "/api/skill" + locationQuery(), null, 10);
            Jval arr = unwrapArray(parsed, "skills");
            Seq<SkillInfo> out = new Seq<>();
            if(arr == null) return out;
            for(Jval item : arr.asArray()){
                if(item == null || !item.isObject()) continue;
                String name = item.getString("name", item.getString("id", ""));
                if(name.isEmpty()) continue;
                out.add(new SkillInfo(name, item.getString("description", "")));
            }
            return out;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Seq<IntegrationInfo>> listIntegrations(){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            Jval parsed = sendJson("GET", "/api/integration" + locationQuery(), null, 15);
            Jval arr = unwrapArray(parsed, "integrations");
            Seq<IntegrationInfo> out = new Seq<>();
            if(arr == null) return out;
            for(Jval item : arr.asArray()){
                if(item == null || !item.isObject()) continue;
                String id = item.getString("id", "");
                if(id.isEmpty()) continue;
                String name = item.getString("name", id);
                int connCount = (item.has("connections") && item.get("connections").isArray())
                    ? item.get("connections").asArray().size : 0;
                List<IntegrationInfo.AuthMethodInfo> methods = new ArrayList<>();
                if(item.has("methods") && item.get("methods").isArray()){
                    for(Jval m : item.get("methods").asArray()){
                        if(m == null || !m.isObject()) continue;
                        String mId = m.getString("id", "");
                        String mType = m.getString("type", "");
                        String mLabel = m.getString("label", m.getString("name", mType));
                        methods.add(new IntegrationInfo.AuthMethodInfo(mId, mType, mLabel));
                    }
                }
                out.add(new IntegrationInfo(id, name, connCount > 0, connCount, methods));
            }
            return out;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> connectApiKey(String integrationId, String apiKey, String label){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(integrationId == null || integrationId.isBlank() || apiKey == null || apiKey.isBlank()){
                throw new IllegalArgumentException("integrationId and apiKey are required");
            }
            Jval body = Jval.newObject().put("key", apiKey.trim());
            if(label != null && !label.isBlank()) body.put("label", label.trim());
            sendVoid("POST", "/api/integration/" + encodeSegment(integrationId.trim()) + "/connect/key", body, 15);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<OAuthAttempt> startOAuth(String integrationId, String methodId, String label){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            if(integrationId == null || integrationId.isBlank() || methodId == null || methodId.isBlank()){
                throw new IllegalArgumentException("integrationId and methodId are required");
            }
            Jval body = Jval.newObject().put("methodID", methodId.trim());
            if(label != null && !label.isBlank()) body.put("label", label.trim());
            Jval resp = sendJson("POST", "/api/integration/" + encodeSegment(integrationId.trim()) + "/connect/oauth", body, 15);
            Jval data = unwrapObject(resp);
            return new OAuthAttempt(
                integrationId.trim(),
                data.getString("attemptID", ""),
                data.getString("url", ""),
                data.getString("instructions", ""),
                data.getString("mode", "code")
            );
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> completeOAuth(String integrationId, String attemptId, String code){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(integrationId == null || integrationId.isBlank() || attemptId == null || attemptId.isBlank()){
                throw new IllegalArgumentException("integrationId and attemptId are required");
            }
            Jval body = Jval.newObject();
            if(code != null && !code.isBlank()) body.put("code", code.trim());
            sendVoid("POST", "/api/integration/" + encodeSegment(integrationId.trim()) + "/connect/oauth/" + encodeSegment(attemptId.trim()) + "/complete", body, 30);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Seq<CredentialInfo>> listCredentials(){
        return CompletableFuture.supplyAsync(() -> {
            ensureConnected();
            Jval parsed = sendJson("GET", "/api/credential", null, 10);
            Jval arr = unwrapArray(parsed, "credentials");
            Seq<CredentialInfo> out = new Seq<>();
            if(arr == null) return out;
            for(Jval item : arr.asArray()){
                if(item == null || !item.isObject()) continue;
                String id = item.getString("id", "");
                if(id.isEmpty()) continue;
                out.add(new CredentialInfo(
                    id,
                    item.getString("integrationID", ""),
                    item.getString("label", id),
                    item.getBool("active", false)
                ));
            }
            return out;
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> activateCredential(String credentialId){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(credentialId == null || credentialId.isBlank()) throw new IllegalArgumentException("credentialId is required");
            sendVoid("POST", "/api/credential/" + encodeSegment(credentialId.trim()) + "/activate", null, 10);
        }, httpExecutor);
    }

    @Override
    public CompletableFuture<Void> deleteCredential(String credentialId){
        return CompletableFuture.runAsync(() -> {
            ensureConnected();
            if(credentialId == null || credentialId.isBlank()) return;
            sendVoid("DELETE", "/api/credential/" + encodeSegment(credentialId.trim()), null, 10);
        }, httpExecutor);
    }

    @Override
    public void addListener(Cons<AgentEvent> listener){
        if(listener != null) listeners.addIfAbsent(listener);
    }

    @Override
    public void removeListener(Cons<AgentEvent> listener){
        if(listener != null) listeners.remove(listener);
    }

    @Override
    public CompletableFuture<Void> ensureMcpForDirectory(String workspaceDir){
        return CompletableFuture.runAsync(() -> registerMcpForDirectory(workspaceDir), httpExecutor);
    }

    private void registerMcpServer(String mcpUrl, String mcpBearerToken){
        this.activeMcpUrl = mcpUrl;
        this.activeMcpBearerToken = mcpBearerToken;
        registerMcpForDirectory(config.workspaceDir());
    }

    private void registerMcpForDirectory(String directory){
        String mcpUrl = this.activeMcpUrl;
        String mcpToken = this.activeMcpBearerToken;
        if(mcpUrl.isEmpty() || mcpToken.isEmpty() || activeBaseUrl.isEmpty()) return;

        String resolved = directory;
        if(resolved == null || resolved.isBlank()){
            resolved = config.workspaceDir();
        }else{
            try{
                if(!Files.isDirectory(Path.of(resolved))){
                    resolved = config.workspaceDir();
                }
            }catch(Exception ignored){
                resolved = config.workspaceDir();
            }
        }
        if(resolved == null || resolved.isBlank()) return;
        String absDir = Path.of(resolved).toAbsolutePath().normalize().toString();
        if(!registeredMcpDirs.add(absDir)) return;

        String q = locationQueryFor(absDir);
        try{
            Jval headers = Jval.newObject();
            headers.put("Authorization", "Bearer " + mcpToken);

            Jval mcpCfg = Jval.newObject();
            mcpCfg.put("type", "remote");
            mcpCfg.put("url", mcpUrl);
            mcpCfg.put("headers", headers);
            mcpCfg.put("oauth", false);

            Jval body = Jval.newObject();
            body.put("config", mcpCfg);

            sendVoid("PUT", "/api/experimental/mcp/" + MCP_SERVER_NAME + q, body, 10);

            try{
                sendVoid("POST", "/api/experimental/mcp/" + MCP_SERVER_NAME + "/connect" + q, null, 10);
            }catch(Exception connectErr){
                Log.warn("[MindAgent] MCP connect call returned warning for @ (will retry on tool use): @", absDir, safeMsg(connectErr));
            }
        }catch(Exception e){
            registeredMcpDirs.remove(absDir);
            Log.warn("[MindAgent] Failed to register MCP server with OpenCode for @: @", absDir, safeMsg(e));
        }
    }

    private void waitForServerReady(long timeoutMs) throws Exception{
        long deadline = System.currentTimeMillis() + timeoutMs;
        Exception lastErr = null;
        while(System.currentTimeMillis() < deadline){
            if(!processManager.isAlive()){
                throw new IllegalStateException("opencode serve process exited prematurely");
            }
            try{
                checkInfo();
                return;
            }catch(Exception e){
                lastErr = e;
                Thread.sleep(300L);
            }
        }
        throw new IllegalStateException("Timed out waiting for opencode serve /api/info", lastErr);
    }

    private void checkInfo() throws IOException{
        HttpReply reply = executeHttp("GET", "/api/info", null, 3);
        if(reply.statusCode() < 200 || reply.statusCode() >= 300){
            throw new IllegalStateException("GET /api/info returned HTTP " + reply.statusCode());
        }
    }

    private Jval sendJson(String method, String path, Jval body, int timeoutSec){
        String payload = body == null ? null : body.toString(Jval.Jformat.plain);
        try{
            HttpReply reply = executeHttp(method, path, payload, timeoutSec);
            if(reply.statusCode() < 200 || reply.statusCode() >= 300){
                throw new IllegalStateException(method + " " + path + " returned HTTP " + reply.statusCode() + ": " + truncate(reply.body(), 240));
            }
            if(reply.body() == null || reply.body().isBlank()) return Jval.newObject();
            return Jval.read(reply.body());
        }catch(IOException e){
            throw new RuntimeException(e);
        }
    }

    private void sendVoid(String method, String path, Jval body, int timeoutSec){
        String payload = body == null ? null : body.toString(Jval.Jformat.plain);
        try{
            HttpReply reply = executeHttp(method, path, payload, timeoutSec);
            if(reply.statusCode() < 200 || reply.statusCode() >= 300){
                throw new IllegalStateException(method + " " + path + " returned HTTP " + reply.statusCode() + ": " + truncate(reply.body(), 240));
            }
        }catch(IOException e){
            throw new RuntimeException(e);
        }
    }

    private HttpReply executeHttp(String method, String path, String jsonBody, int timeoutSec) throws IOException{
        // HttpURLConnection rejects PATCH; use a pure java.base Socket HTTP/1.1 request instead.
        if("PATCH".equalsIgnoreCase(method)){
            return executePatchRawSocket(path, jsonBody == null ? "" : jsonBody, timeoutSec);
        }

        HttpURLConnection conn = (HttpURLConnection)URI.create(activeBaseUrl + path).toURL().openConnection();
        try{
            conn.setRequestMethod(method);
            int timeoutMs = Math.max(500, timeoutSec * 1000);
            conn.setConnectTimeout(Math.min(5000, timeoutMs));
            conn.setReadTimeout(timeoutMs);
            if(!activeAuthHeader.isEmpty()){
                conn.setRequestProperty("Authorization", activeAuthHeader);
            }

            if(jsonBody != null){
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(bytes.length);
                conn.setDoOutput(true);
                try(OutputStream os = conn.getOutputStream()){
                    os.write(bytes);
                }
            }else if("POST".equals(method) || "PUT".equals(method)){
                conn.setFixedLengthStreamingMode(0);
                conn.setDoOutput(true);
                conn.getOutputStream().close();
            }

            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 400) ? conn.getInputStream() : conn.getErrorStream();
            String body = "";
            if(stream != null){
                try(InputStream in = stream){
                    body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
            return new HttpReply(status, body);
        }finally{
            conn.disconnect();
        }
    }

    private HttpReply executePatchRawSocket(String path, String jsonBody, int timeoutSec) throws IOException{
        URI uri = URI.create(activeBaseUrl + path);
        String scheme = uri.getScheme() == null ? "http" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean tls = "https".equals(scheme);
        String host = uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : (tls ? 443 : 80);
        String rawPath = (uri.getRawPath() == null || uri.getRawPath().isEmpty()) ? "/" : uri.getRawPath();
        String target = rawPath + (uri.getRawQuery() != null ? "?" + uri.getRawQuery() : "");

        int timeoutMs = Math.max(500, timeoutSec * 1000);
        byte[] payload = jsonBody.getBytes(StandardCharsets.UTF_8);
        Socket plain = new Socket();
        plain.connect(new InetSocketAddress(host, port), Math.min(5000, timeoutMs));
        Socket raw;
        if(tls){
            try{
                raw = ((SSLSocketFactory)SSLSocketFactory.getDefault()).createSocket(plain, host, port, true);
            }catch(IOException | RuntimeException e){
                try{ plain.close(); }catch(IOException ignored){}
                throw e;
            }
        }else{
            raw = plain;
        }

        try(Socket socket = raw;
            OutputStream out = socket.getOutputStream();
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream())){
            socket.setSoTimeout(timeoutMs);

            StringBuilder req = new StringBuilder();
            req.append("PATCH ").append(target).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(host).append(':').append(port).append("\r\n");
            if(!activeAuthHeader.isEmpty()){
                req.append("Authorization: ").append(activeAuthHeader).append("\r\n");
            }
            req.append("Content-Type: application/json; charset=utf-8\r\n");
            req.append("Content-Length: ").append(payload.length).append("\r\n");
            req.append("Connection: close\r\n\r\n");

            out.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.write(payload);
            out.flush();

            String statusLine = readAsciiLine(in);
            int status = 500;
            if(statusLine != null){
                String[] parts = statusLine.split(" ");
                if(parts.length >= 2){
                    try{
                        status = Integer.parseInt(parts[1].trim());
                    }catch(NumberFormatException ignored){
                        status = 500;
                    }
                }
            }
            boolean chunked = false;
            int contentLength = -1;
            String line;
            while((line = readAsciiLine(in)) != null && !line.isEmpty()){
                String lower = line.toLowerCase(Locale.ROOT);
                if(lower.startsWith("transfer-encoding:") && lower.contains("chunked")){
                    chunked = true;
                }else if(lower.startsWith("content-length:")){
                    try{
                        contentLength = Integer.parseInt(line.substring(line.indexOf(':') + 1).trim());
                    }catch(NumberFormatException ignored){
                    }
                }
            }

            byte[] respBytes;
            if(chunked){
                respBytes = readChunked(in);
            }else if(contentLength >= 0){
                respBytes = in.readNBytes(contentLength);
            }else{
                respBytes = in.readAllBytes();
            }
            return new HttpReply(status, new String(respBytes, StandardCharsets.UTF_8));
        }
    }

    private static byte[] readChunked(InputStream in) throws IOException{
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while(true){
            String lenLine = readAsciiLine(in);
            if(lenLine == null) break;
            int semi = lenLine.indexOf(';');
            String hex = (semi >= 0 ? lenLine.substring(0, semi) : lenLine).trim();
            int len;
            try{
                len = hex.isEmpty() ? 0 : Integer.parseInt(hex, 16);
            }catch(NumberFormatException ignored){
                break;
            }
            if(len <= 0){
                String trailer;
                for(int i = 0; i < 64 && (trailer = readAsciiLine(in)) != null && !trailer.isEmpty(); i++){
                    // drain trailing headers
                }
                break;
            }
            out.write(in.readNBytes(len));
            readAsciiLine(in);
        }
        return out.toByteArray();
    }

    private static String readAsciiLine(InputStream in) throws IOException{
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        boolean seen = false;
        while((b = in.read()) != -1){
            seen = true;
            if(b == '\n') break;
            if(b != '\r') buf.write(b);
        }
        if(!seen && b == -1) return null;
        return buf.toString(StandardCharsets.ISO_8859_1);
    }

    private static Jval unwrapObject(Jval resp){
        return (resp != null && resp.has("data") && resp.get("data").isObject()) ? resp.get("data") : (resp == null ? Jval.newObject() : resp);
    }

    private static Jval unwrapArray(Jval resp, String fallbackKey){
        if(resp == null) return null;
        if(resp.isArray()) return resp;
        if(resp.has("data") && resp.get("data").isArray()) return resp.get("data");
        if(fallbackKey != null && resp.has(fallbackKey) && resp.get(fallbackKey).isArray()) return resp.get(fallbackKey);
        return null;
    }

    private static AgentSession parseSession(Jval info, String fallbackTitle, String fallbackDir){
        String id = info.getString("id", "");
        String title = info.getString("title", fallbackTitle);
        String dir = fallbackDir;
        if(info.has("location") && info.get("location").isObject()){
            dir = info.get("location").getString("directory", fallbackDir);
        }else if(info.has("directory")){
            dir = info.getString("directory", fallbackDir);
        }
        String model = "";
        if(info.has("model") && info.get("model").isObject()){
            Jval m = info.get("model");
            String prov = m.getString("providerID", "");
            String mid = m.getString("id", m.getString("modelID", ""));
            model = prov.isEmpty() ? mid : (prov + "/" + mid);
        }else if(info.has("model") && info.get("model").isString()){
            model = info.getString("model", "");
        }
        String agent = info.getString("agent", "");
        long inTok = 0L, outTok = 0L, reasTok = 0L;
        if(info.has("tokens") && info.get("tokens").isObject()){
            Jval t = info.get("tokens");
            inTok = t.getLong("input", 0L);
            outTok = t.getLong("output", 0L);
            reasTok = t.getLong("reasoning", 0L);
        }
        double cost = info.getDouble("cost", 0d);
        return new AgentSession(id, title, dir, model, agent, inTok, outTok, reasTok, cost);
    }

    private static ModelInfo parseModel(Jval item){
        String id = item.getString("id", item.getString("modelID", ""));
        String prov = item.getString("providerID", "");
        String name = item.getString("name", id);
        String status = item.getString("status", "active");
        boolean enabled = item.getBool("enabled", true);
        int ctx = 0, out = 0;
        if(item.has("limit") && item.get("limit").isObject()){
            Jval lim = item.get("limit");
            ctx = lim.getInt("context", 0);
            out = lim.getInt("output", 0);
        }
        return new ModelInfo(prov, id, name, status, enabled, ctx, out);
    }

    private static String encodeSegment(String s){
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static long messageCreatedAt(Jval item){
        if(item != null && item.has("time") && item.get("time").isObject()){
            return item.get("time").getLong("created", 0L);
        }
        return 0L;
    }

    private static long sessionUpdatedAt(Jval item){
        if(item != null && item.has("time") && item.get("time").isObject()){
            Jval time = item.get("time");
            long updated = time.getLong("updated", 0L);
            if(updated > 0L) return updated;
            return time.getLong("created", 0L);
        }
        return 0L;
    }

    private static String extractErrorMessage(Jval err){
        if(err == null || err.isNull()) return "";
        if(err.isString()) return err.asString();
        if(err.isObject()){
            String msg = err.getString("message", "");
            if(!msg.isEmpty()) return msg;
            String code = err.getString("code", "");
            if(!code.isEmpty()) return code;
        }
        return truncate(err.toString(Jval.Jformat.plain), 300);
    }

    private String locationQuery(){
        return locationQueryFor(config.workspaceDir());
    }

    private String locationQueryFor(String dir){
        String effective = (dir == null || dir.isBlank()) ? config.workspaceDir() : dir;
        if(effective == null || effective.isBlank()) return "";
        String abs = Path.of(effective).toAbsolutePath().normalize().toString();
        return "?location%5Bdirectory%5D=" + URLEncoder.encode(abs, StandardCharsets.UTF_8);
    }

    private void ensureConnected(){
        if(activeBaseUrl.isEmpty()){
            throw new IllegalStateException("OpenCode backend is not started.");
        }
    }

    private void setState(ConnectionState next, String detail){
        this.state = next;
        emit(new AgentEvent.StateChanged(next, detail));
    }

    private void emit(AgentEvent event){
        if(event == null) return;
        if(event instanceof AgentEvent.StateChanged sc){
            this.state = sc.state();
        }
        for(Cons<AgentEvent> listener : listeners){
            try{
                listener.get(event);
            }catch(Exception e){
                Log.warn("[MindAgent] AgentEvent listener error: @", safeMsg(e));
            }
        }
    }

    private static String normalizeUrl(String raw){
        String u = (raw == null || raw.isBlank()) ? "http://127.0.0.1:4096" : raw.trim();
        return u.replaceAll("/+$", "");
    }

    private static String buildBasicAuth(String username, String password){
        if(password == null || password.isEmpty()) return "";
        String user = (username == null || username.isBlank()) ? "opencode" : username;
        String token = Base64.getEncoder().encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8));
        return "Basic " + token;
    }

    private static String normalizeDecision(String decision){
        if(decision == null) return "reject";
        return switch(decision.trim().toLowerCase()){
            case "once", "allow", "allow_once", "approve" -> "once";
            case "always", "allow_always" -> "always";
            default -> "reject";
        };
    }

    private static String truncate(String s, int max){
        if(s == null) return "";
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }

    private static String safeMsg(Throwable t){
        String m = t.getMessage();
        return (m == null || m.isBlank()) ? t.getClass().getSimpleName() : m;
    }
}
