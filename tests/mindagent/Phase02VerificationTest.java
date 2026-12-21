package mindagent;

import arc.util.Log;
import arc.util.serialization.Jval;
import mindagent.bridge.ActionRateLimiter;
import mindagent.bridge.ArcMainThreadBridge;
import mindagent.bridge.ChatHistoryBuffer;
import mindagent.bridge.GameContextProvider;
import mindagent.bridge.LogicUndoStack;
import mindagent.config.AgentConfig;
import mindagent.mcp.McpHttpServer;
import mindagent.mcp.ToolContext;
import mindagent.mcp.ToolRegistry;
import mindagent.mcp.tools.GameplayTools;
import mindagent.mcp.tools.InspectTools;
import mindagent.mcp.tools.LogicTools;
import mindagent.mcp.tools.MemoryTools;
import mindagent.mcp.tools.ServerAdminTools;
import mindagent.server.ScopedLogCapture;
import mindustry.Vars;
import mindustry.logic.GlobalVars;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

public class Phase02VerificationTest{
    public static void main(String[] args) throws Exception{
        Path tempDir = Files.createTempDirectory("mindagent-phase2-test-");
        try{
            runChecks(tempDir);
        }finally{
            deleteRecursive(tempDir);
        }
    }

    private static void runChecks(Path tempDir) throws Exception{
        AgentConfig config = new AgentConfig();
        config.setMcpPort(0);
        config.setWorkspaceDir(tempDir.toString());

        ArcMainThreadBridge bridge = new ArcMainThreadBridge();
        bridge.markMainThread();
        ChatHistoryBuffer chatHistory = new ChatHistoryBuffer();
        ActionRateLimiter limiter = new ActionRateLimiter();
        LogicUndoStack undo = new LogicUndoStack();
        GameContextProvider contextProvider = new GameContextProvider(config);

        ToolRegistry registry = new ToolRegistry(config);
        InspectTools.registerAll(registry);
        LogicTools.registerAll(registry);
        GameplayTools.registerAll(registry);
        ServerAdminTools.registerAll(registry);
        MemoryTools.registerAll(registry);

        ToolContext toolCtx = new ToolContext(bridge, config, contextProvider, chatHistory, limiter, undo);
        McpHttpServer server = new McpHttpServer(config, registry, toolCtx);

        // 1. ScopedLogCapture captures, strips colors, and restores previous logger
        Log.LogHandler prevLogger = Log.logger;
        String[] forwarded = new String[1];
        Log.logger = (level, text) -> forwarded[0] = text;
        try{
            ScopedLogCapture.CaptureResult cap = ScopedLogCapture.capture(() -> {
                Log.info("[green]Line 1[]");
                Log.warn("[scarlet]Line 2[]");
            });
            assertEq(2, cap.lineCount(), "capture line count");
            assertTrue(!cap.truncated(), "capture not truncated");
            assertTrue(cap.output().contains("Line 1") && cap.output().contains("Line 2"), "capture text present");
            assertTrue(!cap.output().contains("[green]") && !cap.output().contains("[scarlet]"), "colors stripped");
            assertTrue(forwarded[0] != null && forwarded[0].contains("Line 2"), "forwarded to previous logger");
            assertTrue(Log.logger != null, "logger restored");
            Log.info("after");
            assertTrue(forwarded[0].contains("after"), "original logger restored cleanly");
        }finally{
            Log.logger = prevLogger;
        }

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        try{
            server.start();
            String baseUrl = "http://127.0.0.1:" + server.actualPort();
            String token = config.sessionToken();

            // 2. All 5 packs registered -> 26 tools
            HttpResponse<String> listResp = postMcp(client, baseUrl, token,
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}");
            assertEq(200, listResp.statusCode(), "tools/list 200");
            Jval toolsArr = Jval.read(listResp.body()).get("result").get("tools");
            assertEq(26, toolsArr.asArray().size, "tools/list returns 26 tools (7+5+6+4+4)");

            // 3. validate_logic accepts valid pure mlog (initialize Vars.logicVars for standalone test)
            if(Vars.logicVars == null){
                Vars.logicVars = new GlobalVars();
            }
            Jval validCall = callTool(client, baseUrl, token, 2, "validate_logic",
                Jval.newObject().put("code", "set a 1\nop add a a 1\nend"));
            assertTrue(!validCall.getBool("isError", true), "validate_logic isError=false");
            Jval validJson = Jval.read(firstText(validCall));
            assertTrue(validJson.getBool("valid", false), "mlog valid=true: " + validJson.toString(Jval.Jformat.plain));
            assertTrue(validJson.getInt("instructionCount", 0) == 3, "instructionCount == 3");
            assertTrue(validJson.getInt("compressedLength", 999999) <= LogicTools.MAX_COMPRESSED_LEN, "compressed <= 16000");

            // 4. validate_logic rejects >100 KiB uncompressed source
            String hugeCode = "set a 1\n".repeat(15_000); // > 102,400 bytes
            Jval hugeCall = callTool(client, baseUrl, token, 3, "validate_logic",
                Jval.newObject().put("code", hugeCode));
            assertTrue(!hugeCall.getBool("isError", true), "validate_logic huge returns structured ok");
            assertTrue(!Jval.read(firstText(hugeCall)).getBool("valid", true), "huge mlog valid=false");

            // 5. MemoryTools full CRUD cycle
            Jval writeResp = callTool(client, baseUrl, token, 4, "memory_write",
                Jval.newObject().put("scope", "map").put("key", "ground_zero").put("content", "# Ground Zero\nBuild copper first."));
            assertTrue(!writeResp.getBool("isError", true), "memory_write ok");

            Jval listMemResp = callTool(client, baseUrl, token, 5, "memory_list", Jval.newObject());
            assertTrue(!listMemResp.getBool("isError", true), "memory_list ok");
            assertEq(1, Jval.read(firstText(listMemResp)).getInt("count", 0), "memory_list count == 1");

            Jval readResp = callTool(client, baseUrl, token, 6, "memory_read",
                Jval.newObject().put("scope", "map").put("key", "ground_zero"));
            assertTrue(!readResp.getBool("isError", true), "memory_read ok");
            assertTrue(firstText(readResp).contains("Build copper first."), "memory_read content");

            Jval appendResp = callTool(client, baseUrl, token, 7, "memory_write",
                Jval.newObject().put("scope", "map").put("key", "ground_zero").put("content", "Add Duo turrets.").put("append", true));
            assertTrue(!appendResp.getBool("isError", true), "memory_write append ok");

            Jval readResp2 = callTool(client, baseUrl, token, 8, "memory_read",
                Jval.newObject().put("scope", "map").put("key", "ground_zero"));
            String readText2 = Jval.read(firstText(readResp2)).getString("content", "");
            assertTrue(readText2.contains("Build copper first.") && readText2.contains("Add Duo turrets."), "append preserved both lines");

            Jval deleteResp = callTool(client, baseUrl, token, 9, "memory_delete",
                Jval.newObject().put("scope", "map").put("key", "ground_zero"));
            assertTrue(!deleteResp.getBool("isError", true), "memory_delete ok");
            assertTrue(Jval.read(firstText(deleteResp)).getBool("deleted", false), "deleted=true");

            // 6. MemoryTools path traversal rejection
            Jval traversal = callTool(client, baseUrl, token, 10, "memory_write",
                Jval.newObject().put("scope", "map").put("key", "../../evil").put("content", "nope"));
            assertTrue(traversal.getBool("isError", false), "path traversal rejected");
            assertTrue(firstText(traversal).contains("INVALID_MEMORY_PATH"), "INVALID_MEMORY_PATH error code");

            // 7. Authority checks: moderate_player & run_server_command return FORBIDDEN
            Jval modResp = callTool(client, baseUrl, token, 11, "moderate_player",
                Jval.newObject().put("action", "kick").put("target", "someone"));
            assertTrue(modResp.getBool("isError", false), "moderate_player returns isError=true");
            assertTrue(firstText(modResp).contains("FORBIDDEN"), "moderate_player FORBIDDEN");

            Jval cmdResp = callTool(client, baseUrl, token, 12, "run_server_command",
                Jval.newObject().put("command", "status"));
            assertTrue(cmdResp.getBool("isError", false), "run_server_command returns isError=true");
            assertTrue(firstText(cmdResp).contains("FORBIDDEN"), "run_server_command FORBIDDEN");

            System.out.println("ALL PHASE 2 CHECKS PASSED (tools=26, port=" + server.actualPort() + ")");
        }finally{
            server.stop();
        }
    }

    private static Jval callTool(HttpClient client, String baseUrl, String token, int id, String name, Jval arguments) throws Exception{
        Jval params = Jval.newObject();
        params.put("name", name);
        params.put("arguments", arguments);
        Jval req = Jval.newObject();
        req.put("jsonrpc", "2.0");
        req.put("id", id);
        req.put("method", "tools/call");
        req.put("params", params);
        HttpResponse<String> resp = postMcp(client, baseUrl, token, req.toString(Jval.Jformat.plain));
        assertEq(200, resp.statusCode(), name + " HTTP 200");
        return Jval.read(resp.body()).get("result");
    }

    private static String firstText(Jval toolCallResult){
        return toolCallResult.get("content").asArray().first().getString("text", "");
    }

    private static HttpResponse<String> postMcp(HttpClient client, String baseUrl, String token, String body) throws Exception{
        return client.send(
            HttpRequest.newBuilder(URI.create(baseUrl + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + token)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        );
    }

    private static void deleteRecursive(Path path) throws Exception{
        if(!Files.exists(path)) return;
        try(var stream = Files.walk(path)){
            stream.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try{ Files.deleteIfExists(p); }catch(Exception ignored){}
            });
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
