package mindagent;

import arc.util.CommandHandler;
import arc.util.serialization.Jval;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import mindagent.agent.AgentBackend;
import mindagent.agent.AgentEvent;
import mindagent.agent.AgentSession;
import mindagent.agent.OpenCodeBackend;
import mindagent.bridge.ActionRateLimiter;
import mindagent.bridge.ArcMainThreadBridge;
import mindagent.bridge.ChatHistoryBuffer;
import mindagent.bridge.GameContextProvider;
import mindagent.bridge.LogicUndoStack;
import mindagent.config.AgentConfig;
import mindagent.mcp.McpHttpServer;
import mindagent.mcp.ToolContext;
import mindagent.mcp.ToolRegistry;
import mindagent.mcp.tools.InspectTools;
import mindagent.server.ClientAdminCommands;
import mindagent.server.ServerAgentCommands;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public class Phase03VerificationTest{
    public static void main(String[] args) throws Exception{
        Path tempDir = Files.createTempDirectory("mindagent-phase3-test-");
        try{
            testMockOpenCodeAndCommands(tempDir);
            testLiveOpenCodeProcessAndMcpWiring(tempDir);
            System.out.println("ALL PHASE 3 CHECKS PASSED");
        }finally{
            try{ Files.deleteIfExists(tempDir); }catch(Exception ignored){}
        }
    }

    private static void testMockOpenCodeAndCommands(Path tempDir) throws Exception{
        String expectedUser = "opencode";
        String expectedPass = "secret-pass";
        String expectedAuth = "Basic " + Base64.getEncoder().encodeToString((expectedUser + ":" + expectedPass).getBytes(StandardCharsets.UTF_8));

        AtomicBoolean mcpPutSeen = new AtomicBoolean(false);
        AtomicBoolean mcpConnectSeen = new AtomicBoolean(false);
        AtomicBoolean mcpDeletedSeen = new AtomicBoolean(false);
        AtomicBoolean instrPutSeen = new AtomicBoolean(false);
        AtomicBoolean promptSeen = new AtomicBoolean(false);
        AtomicBoolean shellSeen = new AtomicBoolean(false);
        AtomicBoolean abortSeen = new AtomicBoolean(false);
        AtomicReference<String> permDecision = new AtomicReference<>("");
        AtomicReference<String> authMismatch = new AtomicReference<>("");
        CountDownLatch sseConnected = new CountDownLatch(1);

        HttpServer mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mock.createContext("/", ex -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if(!expectedAuth.equals(auth)){
                authMismatch.set("Expected auth on " + ex.getRequestMethod() + " " + ex.getRequestURI().getPath());
                send(ex, 401, "{}");
                return;
            }
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

            if("GET".equals(method) && "/api/info".equals(path)){
                send(ex, 200, "{\"version\":\"2.4.0\"}");
            }else if("PUT".equals(method) && "/api/experimental/mcp/mindagent".equals(path)){
                mcpPutSeen.set(body.contains("\"type\":\"remote\"") && body.contains("Bearer test-mcp-token"));
                send(ex, 200, "{}");
            }else if("POST".equals(method) && "/api/experimental/mcp/mindagent/connect".equals(path)){
                mcpConnectSeen.set(true);
                send(ex, 200, "{}");
            }else if("DELETE".equals(method) && "/api/experimental/mcp/mindagent".equals(path)){
                mcpDeletedSeen.set(true);
                send(ex, 200, "{}");
            }else if("GET".equals(method) && "/api/event".equals(path)){
                ex.getResponseHeaders().set("Content-Type", "text/event-stream");
                ex.sendResponseHeaders(200, 0);
                sseConnected.countDown();
                try(OutputStream os = ex.getResponseBody()){
                    writeSse(os, "{\"id\":\"e1\",\"created\":1,\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"s1\",\"assistantMessageID\":\"m1\",\"ordinal\":0,\"delta\":\"Hello \"}}");
                    writeSse(os, "{\"id\":\"e2\",\"created\":2,\"type\":\"session.text.delta\",\"data\":{\"sessionID\":\"s1\",\"assistantMessageID\":\"m1\",\"ordinal\":1,\"delta\":\"Mindustry!\"}}");
                    writeSse(os, "{\"id\":\"e3\",\"created\":3,\"type\":\"session.reasoning.delta\",\"data\":{\"sessionID\":\"s1\",\"assistantMessageID\":\"m1\",\"ordinal\":0,\"delta\":\"thinking...\"}}");
                    writeSse(os, "{\"id\":\"e4\",\"created\":4,\"type\":\"session.tool.called\",\"data\":{\"sessionID\":\"s1\",\"assistantMessageID\":\"m1\",\"id\":\"c1\",\"input\":{\"x\":10},\"executed\":false,\"native\":{\"toolName\":\"get_game_context\"}}}");
                    writeSse(os, "{\"id\":\"e5\",\"created\":5,\"type\":\"session.tool.success\",\"data\":{\"sessionID\":\"s1\",\"assistantMessageID\":\"m1\",\"id\":\"c1\",\"content\":[{\"type\":\"text\",\"text\":\"ok-ctx\"}],\"executed\":true}}");
                    writeSse(os, "{\"id\":\"e6\",\"created\":6,\"type\":\"permission.asked\",\"data\":{\"id\":\"p1\",\"sessionID\":\"s1\",\"action\":\"bash\",\"resources\":[\"dir\"],\"message\":\"Run dir?\"}}");
                    writeSse(os, "{\"id\":\"e7\",\"created\":7,\"type\":\"session.execution.succeeded\",\"data\":{\"sessionID\":\"s1\"}}");
                    Thread.sleep(300);
                }catch(Exception ignored){}
            }else if("POST".equals(method) && "/api/session".equals(path)){
                send(ex, 200, "{\"data\":{\"id\":\"s1\",\"title\":\"Test\"}}");
            }else if("GET".equals(method) && "/api/session".equals(path)){
                send(ex, 200, "{\"data\":[{\"id\":\"s1\",\"title\":\"Test\",\"location\":{\"directory\":\"D:/work\"}}],\"cursor\":{}}");
            }else if("PUT".equals(method) && "/api/experimental/session/s1/instructions/entries/mindagent".equals(path)){
                instrPutSeen.set(body.contains("MindAgent"));
                send(ex, 200, "{}");
            }else if("POST".equals(method) && "/api/session/s1/prompt".equals(path)){
                promptSeen.set(body.contains("[Context:") && body.contains("hi"));
                send(ex, 200, "{}");
            }else if("POST".equals(method) && "/api/session/s1/shell".equals(path)){
                shellSeen.set(body.contains("echo ok"));
                send(ex, 200, "{}");
            }else if("POST".equals(method) && "/api/session/s1/interrupt".equals(path)){
                abortSeen.set(true);
                send(ex, 200, "{}");
            }else if("POST".equals(method) && "/api/session/s1/permission/p1/reply".equals(path)){
                Jval j = Jval.read(body);
                permDecision.set(j.getString("decision", ""));
                send(ex, 200, "{}");
            }else{
                send(ex, 404, "{}");
            }
        });
        mock.start();

        AgentConfig cfg = new AgentConfig();
        cfg.setAutoSpawnOpenCode(false);
        cfg.setOpenCodeUrl("http://127.0.0.1:" + mock.getAddress().getPort());
        cfg.setOpenCodeUsername(expectedUser);
        cfg.setOpenCodePassword(expectedPass);
        cfg.setWorkspaceDir(tempDir.toString());

        OpenCodeBackend backend = new OpenCodeBackend(cfg);
        List<AgentEvent> events = new CopyOnWriteArrayList<>();
        CountDownLatch finishedLatch = new CountDownLatch(1);
        backend.addListener(ev -> {
            events.add(ev);
            if(ev instanceof AgentEvent.TurnFinished){
                finishedLatch.countDown();
            }
        });

        try{
            backend.start("http://127.0.0.1:19999/mcp", "test-mcp-token");
            assertEq(AgentBackend.ConnectionState.CONNECTED, backend.state(), "backend CONNECTED");
            assertTrue(mcpPutSeen.get(), "MCP PUT registered");
            assertTrue(mcpConnectSeen.get(), "MCP connect called");
            assertTrue(sseConnected.await(3, TimeUnit.SECONDS), "SSE connected");
            assertTrue(finishedLatch.await(3, TimeUnit.SECONDS), "SSE TurnFinished received");

            AgentSession session = backend.createSession(tempDir.toString(), "Test").get(5, TimeUnit.SECONDS);
            assertEq("s1", session.id(), "session id s1");
            assertTrue(instrPutSeen.get(), "instructions PUT sent");
            assertEq(1, backend.listSessions().get(5, TimeUnit.SECONDS).size, "listSessions returns 1");

            backend.sendPrompt("s1", "hi", "[Context: menu]").get(5, TimeUnit.SECONDS);
            assertTrue(promptSeen.get(), "prompt with context header sent");
            backend.runShell("s1", "echo ok").get(5, TimeUnit.SECONDS);
            assertTrue(shellSeen.get(), "shell command sent");
            backend.replyPermission("s1", "p1", "allow_once").get(5, TimeUnit.SECONDS);
            assertEq("once", permDecision.get(), "permission normalized to once");
            backend.abort("s1").get(5, TimeUnit.SECONDS);
            assertTrue(abortSeen.get(), "abort sent");

            boolean sawText = events.stream().anyMatch(e -> e instanceof AgentEvent.TextDelta td && "Mindustry!".equals(td.delta()));
            boolean sawThink = events.stream().anyMatch(e -> e instanceof AgentEvent.ThinkingDelta);
            boolean sawToolDone = events.stream().anyMatch(e -> e instanceof AgentEvent.ToolCallUpdated tc
                && "get_game_context".equals(tc.toolName()) && "completed".equals(tc.status()) && "ok-ctx".equals(tc.output()));
            boolean sawPerm = events.stream().anyMatch(e -> e instanceof AgentEvent.PermissionRequested pr
                && "p1".equals(pr.request().id()) && "bash".equals(pr.request().action()));
            assertTrue(sawText, "saw TextDelta");
            assertTrue(sawThink, "saw ThinkingDelta");
            assertTrue(sawToolDone, "saw ToolCallUpdated completed with tracked toolName");
            assertTrue(sawPerm, "saw PermissionRequested");
            assertEq("", authMismatch.get(), "no auth mismatches");

            // Test ServerAgentCommands & ClientAdminCommands registration/execution
            ArcMainThreadBridge bridge = new ArcMainThreadBridge();
            bridge.markMainThread();
            GameContextProvider ctxProv = new GameContextProvider(cfg);
            ToolRegistry reg = new ToolRegistry(cfg);
            McpHttpServer mcp = new McpHttpServer(cfg, reg, new ToolContext(bridge, cfg, ctxProv, new ChatHistoryBuffer(), new ActionRateLimiter(), new LogicUndoStack()));
            ServerAgentCommands serverCmds = new ServerAgentCommands(backend, cfg, mcp, reg, ctxProv);
            CommandHandler serverHandler = new CommandHandler("");
            serverCmds.register(serverHandler);
            assertTrue(serverHandler.getCommandList().size == 8, "8 server commands registered");
            assertEq(CommandHandler.ResponseType.valid, serverHandler.handleMessage("ai-status").type, "ai-status valid");
            assertEq(CommandHandler.ResponseType.valid, serverHandler.handleMessage("ai-mcp-info").type, "ai-mcp-info valid");
            assertEq(CommandHandler.ResponseType.valid, serverHandler.handleMessage("ai-reset").type, "ai-reset valid");

            ClientAdminCommands clientCmds = new ClientAdminCommands(backend, cfg, ctxProv);
            CommandHandler clientHandler = new CommandHandler("/");
            clientCmds.register(clientHandler);
            assertTrue(clientHandler.getCommandList().size == 1, "1 client admin command registered");
            assertEq(CommandHandler.ResponseType.valid, clientHandler.handleMessage("/ai hello", null).type, "non-admin /ai safely ignored");

            System.out.println("PART A (Mock OpenCode v2.4.0 + SSE + Commands) PASSED");
        }finally{
            backend.stop();
            mock.stop(0);
        }
        assertTrue(mcpDeletedSeen.get(), "MCP DELETE called on stop()");
    }

    private static void testLiveOpenCodeProcessAndMcpWiring(Path tempDir) throws Exception{
        AgentConfig cfg = new AgentConfig();
        cfg.setMcpPort(0);
        cfg.setAutoSpawnOpenCode(true);
        cfg.setWorkspaceDir(tempDir.toString());

        ArcMainThreadBridge bridge = new ArcMainThreadBridge();
        bridge.markMainThread();
        GameContextProvider ctxProv = new GameContextProvider(cfg);
        ToolRegistry reg = new ToolRegistry(cfg);
        InspectTools.registerAll(reg);
        McpHttpServer mcp = new McpHttpServer(cfg, reg,
            new ToolContext(bridge, cfg, ctxProv, new ChatHistoryBuffer(), new ActionRateLimiter(), new LogicUndoStack()));

        OpenCodeBackend backend = new OpenCodeBackend(cfg);
        String createdSessionId = null;
        try{
            mcp.start();
            backend.start(mcp.mcpUrl(), cfg.sessionToken());
            assertEq(AgentBackend.ConnectionState.CONNECTED, backend.state(),
                "Live opencode serve reached CONNECTED (url=" + backend.baseUrl() + ")");

            AgentSession session = backend.createSession(tempDir.toString(), "MindAgent Smoke").get(10, TimeUnit.SECONDS);
            createdSessionId = session.id();
            assertTrue(createdSessionId != null && !createdSessionId.isBlank(), "Live session created: " + createdSessionId);
            System.out.println("PART B (Live OpenCode v2.4.0 + MCP Wiring) PASSED (session=" + createdSessionId + ")");
        }finally{
            if(createdSessionId != null && !createdSessionId.isBlank()){
                try{
                    backend.deleteSession(createdSessionId).get(5, TimeUnit.SECONDS);
                }catch(Exception ignored){
                }
            }
            backend.stop();
            mcp.stop();
        }
        assertEq(AgentBackend.ConnectionState.DISCONNECTED, backend.state(), "Live backend stopped cleanly");
    }

    private static void writeSse(OutputStream os, String data) throws IOException{
        os.write(("data: " + data + "\n\n").getBytes(StandardCharsets.UTF_8));
        os.flush();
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
}
