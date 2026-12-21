package mindagent;

import arc.func.Cons;
import arc.struct.Seq;
import arc.util.CommandHandler;
import arc.util.serialization.Jval;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import mindagent.agent.AgentBackend;
import mindagent.agent.AgentEvent;
import mindagent.agent.AgentInfo;
import mindagent.agent.AgentMessage;
import mindagent.agent.AgentSession;
import mindagent.agent.CommandInfo;
import mindagent.agent.CredentialInfo;
import mindagent.agent.FileDiffInfo;
import mindagent.agent.IntegrationInfo;
import mindagent.agent.ModelInfo;
import mindagent.agent.OAuthAttempt;
import mindagent.agent.OpenCodeBackend;
import mindagent.agent.OpenCodeSseClient;
import mindagent.agent.SkillInfo;
import mindagent.bridge.ActionRateLimiter;
import mindagent.bridge.ChatHistoryBuffer;
import mindagent.bridge.GameContextProvider;
import mindagent.bridge.LogicUndoStack;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.AgentConfig;
import mindagent.mcp.McpHttpServer;
import mindagent.mcp.McpTool;
import mindagent.mcp.ToolContext;
import mindagent.mcp.ToolRegistry;
import mindagent.mcp.ToolResult;
import mindagent.mcp.tools.GameplayTools;
import mindagent.server.ClientAdminCommands;
import mindustry.gen.Player;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public class AuditRegressionTest{
    public static void main(String[] args) throws Exception{
        testBackendMessageOrderingAndSessionsSortingAndEncoding();
        testMcpPerDirectoryRegistrationAndDedup();
        testSseCleanEofReconnectAndStateSync();
        testSseRapidRestartNoDuplicateEvents();
        testMcpCaseInsensitiveBearerAndChunkedOverflow();
        testCommandUnitsRequiresAction();
        testClientAdminCommandsMarshalsReplies();
        System.out.println("ALL AUDIT REGRESSION CHECKS PASSED");
    }

    private static void testBackendMessageOrderingAndSessionsSortingAndEncoding() throws Exception{
        AtomicReference<String> lastEncodedPath = new AtomicReference<>("");
        HttpServer mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mock.createContext("/", ex -> {
            String m = ex.getRequestMethod();
            String rawPath = ex.getRequestURI().getRawPath();
            if("GET".equals(m) && "/api/info".equals(rawPath)){
                send(ex, 200, "{\"version\":\"2.4.0\"}");
            }else if("GET".equals(m) && "/api/event".equals(rawPath)){
                ex.getResponseHeaders().set("Content-Type", "text/event-stream");
                ex.sendResponseHeaders(200, 0);
                try(OutputStream os = ex.getResponseBody()){
                    Thread.sleep(300);
                }catch(Exception ignored){}
            }else if("GET".equals(m) && "/api/session".equals(rawPath)){
                // Deliberately unsorted by time.updated
                send(ex, 200, "{\"data\":["
                    + "{\"id\":\"s_old\",\"title\":\"Old\",\"time\":{\"created\":100,\"updated\":150}},"
                    + "{\"id\":\"s_new\",\"title\":\"New\",\"time\":{\"created\":200,\"updated\":500}},"
                    + "{\"id\":\"s_mid\",\"title\":\"Mid\",\"time\":{\"created\":300,\"updated\":300}}"
                    + "]}");
            }else if("GET".equals(m) && "/api/session/newest/message".equals(rawPath)){
                // Newest-first (OpenCode v2.4.0 real order) with multi-part assistant + error
                send(ex, 200, "{\"data\":["
                    + "{\"id\":\"m3\",\"type\":\"assistant\",\"time\":{\"created\":300},"
                    + "\"content\":[{\"type\":\"reasoning\",\"text\":\"think2\"},{\"type\":\"tool\",\"name\":\"inspect_region\",\"status\":\"completed\"},{\"type\":\"text\",\"text\":\"ans2\"}],"
                    + "\"error\":{\"message\":\"rate limited\"}},"
                    + "{\"id\":\"m2\",\"type\":\"user\",\"time\":{\"created\":200},\"text\":\"q2\"},"
                    + "{\"id\":\"m1\",\"type\":\"assistant\",\"time\":{\"created\":150},"
                    + "\"content\":[{\"type\":\"text\",\"text\":\"ans1\"}]},"
                    + "{\"id\":\"m0\",\"type\":\"user\",\"time\":{\"created\":100},\"text\":\"q1\"}"
                    + "]}");
            }else if("GET".equals(m) && "/api/session/oldest/message".equals(rawPath)){
                // Already oldest-first
                send(ex, 200, "{\"data\":["
                    + "{\"id\":\"u1\",\"type\":\"user\",\"time\":{\"created\":10},\"text\":\"first\"},"
                    + "{\"id\":\"a1\",\"type\":\"assistant\",\"time\":{\"created\":20},\"content\":[{\"type\":\"text\",\"text\":\"second\"}]}"
                    + "]}");
            }else if("PATCH".equals(m) && rawPath.startsWith("/api/session/")){
                lastEncodedPath.set(rawPath);
                send(ex, 200, "{\"data\":{\"id\":\"ok\"}}");
            }else{
                send(ex, 404, "{}");
            }
        });
        mock.start();

        AgentConfig cfg = new AgentConfig();
        cfg.setAutoSpawnOpenCode(false);
        cfg.setOpenCodeUrl("http://127.0.0.1:" + mock.getAddress().getPort());
        OpenCodeBackend backend = new OpenCodeBackend(cfg);
        try{
            backend.start("", "");
            assertEq(AgentBackend.ConnectionState.CONNECTED, backend.state(), "backend connected");

            // 1. Sessions sorted newest time.updated first
            Seq<AgentSession> sessions = backend.listSessions().get(5, TimeUnit.SECONDS);
            assertEq(3, sessions.size, "3 sessions");
            assertEq("s_new", sessions.get(0).id(), "newest updated first");
            assertEq("s_mid", sessions.get(1).id(), "mid updated second");
            assertEq("s_old", sessions.get(2).id(), "oldest updated last");

            // 2. Newest-first messages normalized to oldest-first + intra-message part order + assistant error
            Seq<AgentMessage> msgs = backend.getSessionMessages("newest").get(5, TimeUnit.SECONDS);
            assertEq(7, msgs.size, "7 expanded messages (q1, ans1, q2, think2, tool, ans2, err)");
            assertEq("q1", msgs.get(0).text(), "msg 0 q1");
            assertEq(AgentMessage.Role.USER, msgs.get(0).role(), "msg 0 USER");
            assertEq("ans1", msgs.get(1).text(), "msg 1 ans1");
            assertEq("q2", msgs.get(2).text(), "msg 2 q2");
            assertEq(AgentMessage.Role.THINKING, msgs.get(3).role(), "msg 3 THINKING");
            assertEq("think2", msgs.get(3).text(), "msg 3 think2");
            assertEq(AgentMessage.Role.TOOL, msgs.get(4).role(), "msg 4 TOOL");
            assertTrue(msgs.get(4).text().contains("inspect_region"), "msg 4 tool name");
            assertEq(AgentMessage.Role.ASSISTANT, msgs.get(5).role(), "msg 5 ASSISTANT");
            assertEq("ans2", msgs.get(5).text(), "msg 5 ans2");
            assertEq(AgentMessage.Role.ERROR, msgs.get(6).role(), "msg 6 ERROR");
            assertEq("rate limited", msgs.get(6).text(), "msg 6 error text");

            // 3. Oldest-first messages stay oldest-first
            Seq<AgentMessage> ordered = backend.getSessionMessages("oldest").get(5, TimeUnit.SECONDS);
            assertEq(2, ordered.size, "2 ordered messages");
            assertEq("first", ordered.get(0).text(), "ordered[0] first");
            assertEq("second", ordered.get(1).text(), "ordered[1] second");

            // 4. URL path segment encoding for spaces, slashes, special chars
            backend.renameSession("id with/slash?x=1", "New Title").get(5, TimeUnit.SECONDS);
            assertEq("/api/session/id%20with%2Fslash%3Fx%3D1", lastEncodedPath.get(), "path segment encoded cleanly");
        }finally{
            backend.stop();
            mock.stop(0);
        }
    }

    private static void testMcpPerDirectoryRegistrationAndDedup() throws Exception{
        Path dir1 = Files.createTempDirectory("mindagent-mcp-dir1-");
        Path dir2 = Files.createTempDirectory("mindagent-mcp-dir2-");
        List<String> putQueries = Collections.synchronizedList(new ArrayList<>());
        List<String> deleteQueries = Collections.synchronizedList(new ArrayList<>());

        HttpServer mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mock.createContext("/", ex -> {
            String m = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            String q = ex.getRequestURI().getRawQuery();
            if("GET".equals(m) && "/api/info".equals(path)){
                send(ex, 200, "{\"version\":\"2.4.0\"}");
            }else if("GET".equals(m) && "/api/event".equals(path)){
                ex.getResponseHeaders().set("Content-Type", "text/event-stream");
                ex.sendResponseHeaders(200, 0);
                try(OutputStream os = ex.getResponseBody()){
                    Thread.sleep(300);
                }catch(Exception ignored){}
            }else if("PUT".equals(m) && "/api/experimental/mcp/mindagent".equals(path)){
                putQueries.add(q == null ? "" : q);
                send(ex, 204, "");
            }else if("POST".equals(m) && "/api/experimental/mcp/mindagent/connect".equals(path)){
                send(ex, 204, "");
            }else if("DELETE".equals(m) && "/api/experimental/mcp/mindagent".equals(path)){
                deleteQueries.add(q == null ? "" : q);
                send(ex, 204, "");
            }else{
                send(ex, 404, "{}");
            }
        });
        mock.start();

        AgentConfig cfg = new AgentConfig();
        cfg.setAutoSpawnOpenCode(false);
        cfg.setOpenCodeUrl("http://127.0.0.1:" + mock.getAddress().getPort());
        cfg.setWorkspaceDir(dir1.toString());
        OpenCodeBackend backend = new OpenCodeBackend(cfg);
        try{
            backend.start("http://127.0.0.1:9999/mcp", "tok-123");
            assertEq(1, putQueries.size(), "initial MCP PUT for workspace dir1");
            assertTrue(putQueries.get(0).contains("location%5Bdirectory%5D="), "MCP PUT includes location[directory]");

            // Repeated call for dir1 is deduped
            backend.ensureMcpForDirectory(dir1.toString()).get(5, TimeUnit.SECONDS);
            assertEq(1, putQueries.size(), "repeat dir1 MCP PUT deduped");

            // Switching to dir2 triggers a new MCP PUT scoped to dir2
            backend.ensureMcpForDirectory(dir2.toString()).get(5, TimeUnit.SECONDS);
            assertEq(2, putQueries.size(), "second MCP PUT sent for dir2");
            assertTrue(putQueries.get(1).contains(dir2.getFileName().toString()), "dir2 encoded in query string");
        }finally{
            backend.stop();
            mock.stop(0);
            Files.deleteIfExists(dir1);
            Files.deleteIfExists(dir2);
        }
        assertEq(2, deleteQueries.size(), "MCP DELETE called for both registered directories on stop()");
    }

    private static void testSseCleanEofReconnectAndStateSync() throws Exception{
        AtomicInteger sseHits = new AtomicInteger(0);
        CountDownLatch reconnectedLatch = new CountDownLatch(1);
        CountDownLatch reconnectingLatch = new CountDownLatch(1);
        List<AgentBackend.ConnectionState> states = Collections.synchronizedList(new ArrayList<>());

        HttpServer mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mock.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            if("/api/info".equals(path)){
                send(ex, 200, "{\"version\":\"2.4.0\"}");
            }else if("/api/event".equals(path)){
                int hit = sseHits.incrementAndGet();
                ex.getResponseHeaders().set("Content-Type", "text/event-stream");
                ex.sendResponseHeaders(200, 0);
                try(OutputStream os = ex.getResponseBody()){
                    if(hit == 1){
                        // Clean EOF immediately on first connection
                        os.flush();
                    }else{
                        os.write(": ok\n\n".getBytes(StandardCharsets.UTF_8));
                        os.flush();
                        Thread.sleep(2000);
                    }
                }catch(Exception ignored){}
            }else{
                send(ex, 404, "{}");
            }
        });
        mock.start();

        AgentConfig cfg = new AgentConfig();
        cfg.setAutoSpawnOpenCode(false);
        cfg.setOpenCodeUrl("http://127.0.0.1:" + mock.getAddress().getPort());
        OpenCodeBackend backend = new OpenCodeBackend(cfg);
        backend.addListener(ev -> {
            if(ev instanceof AgentEvent.StateChanged sc){
                states.add(sc.state());
                if(sc.state() == AgentBackend.ConnectionState.RECONNECTING){
                    reconnectingLatch.countDown();
                }else if(sc.state() == AgentBackend.ConnectionState.CONNECTED && reconnectingLatch.getCount() == 0){
                    reconnectedLatch.countDown();
                }
            }
        });
        try{
            backend.start("", "");
            assertTrue(reconnectingLatch.await(4, TimeUnit.SECONDS), "clean EOF triggered RECONNECTING state");
            assertTrue(reconnectedLatch.await(5, TimeUnit.SECONDS), "second SSE connect emitted CONNECTED");
            assertEq(AgentBackend.ConnectionState.CONNECTED, backend.state(), "backend.state() synced back to CONNECTED");
            assertTrue(sseHits.get() >= 2, "SSE reconnected at least once");
        }finally{
            backend.stop();
            mock.stop(0);
        }
    }

    private static void testSseRapidRestartNoDuplicateEvents() throws Exception{
        AtomicInteger eventCount = new AtomicInteger(0);
        CountDownLatch delivered = new CountDownLatch(1);
        HttpServer mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mock.createContext("/api/event", ex -> {
            ex.getResponseHeaders().set("Content-Type", "text/event-stream");
            ex.sendResponseHeaders(200, 0);
            try(OutputStream os = ex.getResponseBody()){
                Thread.sleep(250);
                os.write("data: {\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"s1\",\"assistantMessageID\":\"a1\",\"delta\":\"ping\"}}\n\n"
                    .getBytes(StandardCharsets.UTF_8));
                os.flush();
                Thread.sleep(400);
            }catch(Exception ignored){}
        });
        mock.start();

        String url = "http://127.0.0.1:" + mock.getAddress().getPort();
        OpenCodeSseClient sse = new OpenCodeSseClient(ev -> {
            if(ev instanceof AgentEvent.TextDelta){
                eventCount.incrementAndGet();
                delivered.countDown();
            }
        });
        try{
            // Rapidly restart multiple times; only the final runFlag should emit.
            for(int i = 0; i < 5; i++){
                sse.start(url, "");
                Thread.sleep(15);
            }
            assertTrue(delivered.await(3, TimeUnit.SECONDS), "at least one event received after rapid restart");
            Thread.sleep(300);
            assertEq(1, eventCount.get(), "exactly 1 TextDelta delivered (no duplicate reader threads)");
        }finally{
            sse.stop();
            mock.stop(0);
        }
    }

    private static void testMcpCaseInsensitiveBearerAndChunkedOverflow() throws Exception{
        AgentConfig cfg = new AgentConfig();
        cfg.setMcpPort(0);
        ToolRegistry registry = new ToolRegistry(cfg);
        MainThreadBridge syncBridge = new MainThreadBridge(){
            @Override public <T> T call(Callable<T> task, long timeoutMs) throws Exception{ return task.call(); }
            @Override public void post(Runnable task){ task.run(); }
        };
        ToolContext ctx = new ToolContext(syncBridge, cfg, new GameContextProvider(cfg), new ChatHistoryBuffer(), new ActionRateLimiter(), new LogicUndoStack());
        McpHttpServer server = new McpHttpServer(cfg, registry, ctx);
        server.start();
        try{
            int port = server.actualPort();
            String token = cfg.sessionToken();

            // 1. Lowercase "bearer " prefix accepted
            String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
            String req1 = "POST /mcp HTTP/1.1\r\n"
                + "Host: 127.0.0.1:" + port + "\r\n"
                + "Authorization: bearer " + token + "\r\n"
                + "Content-Type: application/json\r\n"
                + "Content-Length: " + body.getBytes(StandardCharsets.UTF_8).length + "\r\n"
                + "Connection: close\r\n\r\n"
                + body;
            String resp1 = rawHttp(port, req1);
            assertTrue(resp1.startsWith("HTTP/1.1 200"), "lowercase bearer accepted: " + firstLine(resp1));

            // 2. Chunked overflow size 7fffffff rejected with 413 without OOM
            String req2 = "POST /mcp HTTP/1.1\r\n"
                + "Host: 127.0.0.1:" + port + "\r\n"
                + "Authorization: Bearer " + token + "\r\n"
                + "Transfer-Encoding: chunked\r\n"
                + "Connection: close\r\n\r\n"
                + "7fffffff\r\n";
            String resp2 = rawHttp(port, req2);
            assertTrue(resp2.startsWith("HTTP/1.1 413"), "chunked overflow rejected with 413: " + firstLine(resp2));
        }finally{
            server.stop();
        }
    }

    private static void testCommandUnitsRequiresAction(){
        AgentConfig cfg = new AgentConfig();
        ToolRegistry registry = new ToolRegistry(cfg);
        GameplayTools.registerAll(registry);
        McpTool cmdUnits = registry.findEnabled("command_units");
        assertTrue(cmdUnits != null, "command_units registered");

        MainThreadBridge syncBridge = new MainThreadBridge(){
            @Override public <T> T call(Callable<T> task, long timeoutMs) throws Exception{ return task.call(); }
            @Override public void post(Runnable task){ task.run(); }
        };
        ToolContext ctx = new ToolContext(syncBridge, cfg, new GameContextProvider(cfg), new ChatHistoryBuffer(), new ActionRateLimiter(), new LogicUndoStack());
        Jval args = Jval.newObject().put("unitIds", Jval.newArray().add(1));
        ToolResult res = cmdUnits.execute(args, ctx);
        assertTrue(res.isError(), "command_units without target/command/stance returns error");
        assertTrue(res.text().contains("INVALID_ARGS"), "error code is INVALID_ARGS: " + res.text());
    }

    private static void testClientAdminCommandsMarshalsReplies(){
        AtomicInteger postCalls = new AtomicInteger(0);
        AtomicBoolean ranInsidePost = new AtomicBoolean(false);
        ThreadLocal<Boolean> onBridgeThread = ThreadLocal.withInitial(() -> false);
        AtomicInteger unmarshaledCalls = new AtomicInteger(0);

        MainThreadBridge recordingBridge = new MainThreadBridge(){
            @Override public <T> T call(Callable<T> task, long timeoutMs) throws Exception{ return task.call(); }
            @Override public void post(Runnable task){
                postCalls.incrementAndGet();
                onBridgeThread.set(true);
                try{
                    task.run();
                }finally{
                    onBridgeThread.set(false);
                }
            }
        };

        StubBackend stub = new StubBackend();
        AgentConfig cfg = new AgentConfig();
        ClientAdminCommands cmds = new ClientAdminCommands(stub, cfg, new GameContextProvider(cfg), recordingBridge);
        CommandHandler handler = new CommandHandler("/");
        cmds.register(handler);

        Player admin = new Player(){
            @Override public void sendMessage(String message){
                if(onBridgeThread.get()){
                    ranInsidePost.set(true);
                }else{
                    unmarshaledCalls.incrementAndGet();
                }
            }
        };
        admin.admin = true;
        admin.name = "Admin";

        CommandHandler.CommandResponse resp = handler.handleMessage("/ai hello", admin);
        assertEq(CommandHandler.ResponseType.valid, resp.type, "/ai handled");

        // Fire events from a separate thread
        Thread emitter = new Thread(() -> {
            stub.emit(new AgentEvent.TextDelta("s_admin", "m1", "hi there"));
            stub.emit(new AgentEvent.TurnFinished("s_admin", "m1", false));
            stub.emit(new AgentEvent.ErrorOccurred("s_admin", "m2", "boom"));
        }, "test-sse-emitter");
        emitter.start();
        try{
            emitter.join(3000);
        }catch(InterruptedException e){
            throw new RuntimeException(e);
        }

        assertEq(2, postCalls.get(), "TurnFinished and ErrorOccurred both posted via MainThreadBridge");
        assertTrue(ranInsidePost.get(), "sendMessage ran inside bridge.post");
        assertEq(0, unmarshaledCalls.get(), "zero unmarshaled sendMessage calls");
    }

    private static String rawHttp(int port, String request) throws IOException{
        try(Socket s = new Socket("127.0.0.1", port);
            OutputStream out = s.getOutputStream();
            BufferedInputStream in = new BufferedInputStream(s.getInputStream())){
            s.setSoTimeout(3000);
            out.write(request.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] tmp = new byte[1024];
            int n;
            while((n = in.read(tmp)) != -1){
                buf.write(tmp, 0, n);
            }
            return buf.toString(StandardCharsets.UTF_8);
        }
    }

    private static String firstLine(String s){
        int idx = s.indexOf('\n');
        return (idx >= 0 ? s.substring(0, idx) : s).trim();
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException{
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try(OutputStream os = ex.getResponseBody()){
            os.write(bytes);
        }
    }

    private static void assertTrue(boolean cond, String msg){
        if(!cond) throw new AssertionError("FAIL: " + msg);
    }

    private static void assertEq(Object expected, Object actual, String msg){
        if(expected == null ? actual != null : !expected.equals(actual)){
            throw new AssertionError("FAIL: " + msg + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static final class StubBackend implements AgentBackend{
        private final CopyOnWriteArrayList<Cons<AgentEvent>> listeners = new CopyOnWriteArrayList<>();

        void emit(AgentEvent ev){
            for(Cons<AgentEvent> l : listeners) l.get(ev);
        }

        @Override public void start(String mcpUrl, String mcpBearerToken){}
        @Override public void stop(){}
        @Override public ConnectionState state(){ return ConnectionState.CONNECTED; }
        @Override public String baseUrl(){ return "http://127.0.0.1:0"; }
        @Override public CompletableFuture<AgentSession> createSession(String w, String t, String a, String mp, String mi){
            return CompletableFuture.completedFuture(new AgentSession("s_admin", t, w, ""));
        }
        @Override public CompletableFuture<Seq<AgentSession>> listSessions(){ return CompletableFuture.completedFuture(new Seq<>()); }
        @Override public CompletableFuture<Seq<AgentMessage>> getSessionMessages(String id){ return CompletableFuture.completedFuture(new Seq<>()); }
        @Override public CompletableFuture<Void> renameSession(String id, String title){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> deleteSession(String id){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<AgentSession> forkSession(String id, String before){ return CompletableFuture.completedFuture(new AgentSession("s2", "", "", "")); }
        @Override public CompletableFuture<Void> compactSession(String id){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Seq<FileDiffInfo>> getSessionDiff(String id){ return CompletableFuture.completedFuture(new Seq<>()); }
        @Override public CompletableFuture<Void> revertSession(String id, String mid, boolean files){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> sendPrompt(String id, String text, String ctx, List<String> files){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> runShell(String id, String cmd){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> abort(String id){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> replyPermission(String id, String reqId, String dec){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> replyForm(String id, String fid, Jval ans){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Seq<ModelInfo>> listModels(){ return CompletableFuture.completedFuture(new Seq<>()); }
        @Override public CompletableFuture<ModelInfo> getDefaultModel(){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> setSessionModel(String id, String p, String m){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Seq<AgentInfo>> listAgents(){ return CompletableFuture.completedFuture(new Seq<>()); }
        @Override public CompletableFuture<Void> setSessionAgent(String id, String a){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Seq<CommandInfo>> listCommands(){ return CompletableFuture.completedFuture(new Seq<>()); }
        @Override public CompletableFuture<Void> runCommand(String id, String c, String t){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Seq<SkillInfo>> listSkills(){ return CompletableFuture.completedFuture(new Seq<>()); }
        @Override public CompletableFuture<Seq<IntegrationInfo>> listIntegrations(){ return CompletableFuture.completedFuture(new Seq<>()); }
        @Override public CompletableFuture<Void> connectApiKey(String id, String k, String l){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<OAuthAttempt> startOAuth(String id, String m, String l){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> completeOAuth(String id, String a, String c){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Seq<CredentialInfo>> listCredentials(){ return CompletableFuture.completedFuture(new Seq<>()); }
        @Override public CompletableFuture<Void> activateCredential(String id){ return CompletableFuture.completedFuture(null); }
        @Override public CompletableFuture<Void> deleteCredential(String id){ return CompletableFuture.completedFuture(null); }
        @Override public void addListener(Cons<AgentEvent> listener){ listeners.addIfAbsent(listener); }
        @Override public void removeListener(Cons<AgentEvent> listener){ listeners.remove(listener); }
    }
}
