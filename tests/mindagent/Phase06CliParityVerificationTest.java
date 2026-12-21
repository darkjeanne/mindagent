package mindagent;

import arc.struct.Seq;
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
import mindagent.config.AgentConfig;
import mindagent.ui.AgentChatTab;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public class Phase06CliParityVerificationTest{
    public static void main(String[] args) throws Exception{
        Path tempDir = Files.createTempDirectory("mindagent-phase6-test-");
        try{
            testConfigAndFileMentions(tempDir);
            testSseFormAndUsageEvents();
            testMockParityEndpoints(tempDir);
            testLiveOpenCodeParity(tempDir);
            System.out.println("ALL PHASE 6 CLI PARITY CHECKS PASSED");
        }finally{
            deleteRecursive(tempDir);
        }
    }

    private static void testConfigAndFileMentions(Path tempDir) throws Exception{
        AgentConfig cfg = new AgentConfig();
        assertTrue(cfg.autoSpawnOpenCode(), "autoSpawnOpenCode defaults to true");
        cfg.setDefaultModelFull("google/gemini-3-flash-preview");
        assertEq("google", cfg.defaultModelProvider(), "model provider parsed");
        assertEq("gemini-3-flash-preview", cfg.defaultModelId(), "model id parsed");
        assertEq("google/gemini-3-flash-preview", cfg.defaultModelFull(), "model full round-trip");

        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        Path f1 = src.resolve("Main.java");
        Files.writeString(f1, "class Main {}");

        List<String> mentions = AgentChatTab.extractFileMentions(
            "Check @src/Main.java and @src/Missing.java and @../../etc/passwd and user@example.com",
            tempDir.toString()
        );
        assertEq(1, mentions.size(), "only existing in-workspace file attached");
        assertTrue(mentions.get(0).startsWith("file:///"), "file URI returned");
    }

    private static void testSseFormAndUsageEvents(){
        List<AgentEvent> seen = new ArrayList<>();
        OpenCodeSseClient sse = new OpenCodeSseClient(seen::add);

        sse.processEventJson("{\"type\":\"session.usage.updated\",\"data\":{\"sessionID\":\"s1\",\"tokens\":{\"input\":1200,\"output\":350,\"reasoning\":80},\"cost\":0.0123}}");
        sse.processEventJson("{\"type\":\"form.created\",\"data\":{\"form\":{\"id\":\"f1\",\"sessionID\":\"s1\",\"title\":\"Pick mode\",\"fields\":[{\"name\":\"mode\",\"label\":\"Mode\",\"type\":\"select\",\"options\":[\"fast\",\"safe\"],\"required\":true}]}}}");

        assertTrue(seen.stream().anyMatch(e -> e instanceof AgentEvent.UsageUpdated u
            && "s1".equals(u.sessionId()) && u.inputTokens() == 1200L && u.outputTokens() == 350L),
            "UsageUpdated parsed");
        assertTrue(seen.stream().anyMatch(e -> e instanceof AgentEvent.FormRequested fr
            && "f1".equals(fr.form().id()) && fr.form().fields().size() == 1 && fr.form().fields().get(0).options().size() == 2),
            "FormRequested parsed");
    }

    private static void testMockParityEndpoints(Path tempDir) throws Exception{
        AtomicBoolean patchSeen = new AtomicBoolean(false);
        AtomicBoolean deleteSeen = new AtomicBoolean(false);
        AtomicBoolean compactSeen = new AtomicBoolean(false);
        AtomicBoolean revertStageSeen = new AtomicBoolean(false);
        AtomicBoolean revertCommitSeen = new AtomicBoolean(false);
        AtomicBoolean apiKeySeen = new AtomicBoolean(false);
        AtomicBoolean oauthCompleteSeen = new AtomicBoolean(false);
        AtomicBoolean credActivateSeen = new AtomicBoolean(false);
        AtomicBoolean formReplySeen = new AtomicBoolean(false);
        AtomicReference<String> setModelBody = new AtomicReference<>("");
        AtomicReference<String> promptBody = new AtomicReference<>("");

        HttpServer mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mock.createContext("/", ex -> {
            String m = ex.getRequestMethod();
            String p = ex.getRequestURI().getPath();
            String b = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

            if("GET".equals(m) && "/api/info".equals(p)){
                send(ex, 200, "{\"version\":\"2.4.0\"}");
            }else if("GET".equals(m) && "/api/event".equals(p)){
                ex.getResponseHeaders().set("Content-Type", "text/event-stream");
                ex.sendResponseHeaders(200, 0);
                try(OutputStream os = ex.getResponseBody()){ Thread.sleep(200); }catch(Exception ignored){}
            }else if("GET".equals(m) && "/api/model".equals(p)){
                send(ex, 200, "{\"location\":{\"directory\":\".\"},\"data\":[{\"providerID\":\"google\",\"id\":\"gemini-3-flash-preview\",\"name\":\"Gemini 3 Flash\",\"status\":\"active\",\"enabled\":true,\"limit\":{\"context\":1000000,\"output\":65536}}]}");
            }else if("GET".equals(m) && "/api/model/default".equals(p)){
                send(ex, 200, "{\"location\":{\"directory\":\".\"},\"data\":{\"providerID\":\"google\",\"id\":\"gemini-3-flash-preview\",\"name\":\"Gemini 3 Flash\",\"enabled\":true}}");
            }else if("GET".equals(m) && "/api/agent".equals(p)){
                send(ex, 200, "{\"location\":{\"directory\":\".\"},\"data\":[{\"id\":\"build\",\"name\":\"Build\",\"description\":\"Default\",\"mode\":\"primary\",\"hidden\":false}]}");
            }else if("GET".equals(m) && "/api/command".equals(p)){
                send(ex, 200, "{\"location\":{\"directory\":\".\"},\"data\":[{\"name\":\"review\",\"description\":\"Review changes\"}]}");
            }else if("GET".equals(m) && "/api/skill".equals(p)){
                send(ex, 200, "{\"location\":{\"directory\":\".\"},\"data\":[{\"name\":\"debug\",\"description\":\"Debugging skill\"}]}");
            }else if("POST".equals(m) && "/api/session".equals(p)){
                send(ex, 200, "{\"data\":{\"id\":\"s1\",\"title\":\"New\",\"location\":{\"directory\":\"D:/work\"},\"model\":{\"providerID\":\"google\",\"id\":\"gemini-3-flash-preview\"},\"agent\":\"build\",\"tokens\":{\"input\":10,\"output\":5,\"reasoning\":0},\"cost\":0.0}}");
            }else if("PUT".equals(m) && "/api/experimental/session/s1/instructions/entries/mindagent".equals(p)){
                send(ex, 200, "{}");
            }else if("POST".equals(m) && "/api/session/s1/model".equals(p)){
                setModelBody.set(b);
                send(ex, 200, "{}");
            }else if("POST".equals(m) && "/api/session/s1/agent".equals(p)){
                send(ex, 200, "{}");
            }else if("GET".equals(m) && "/api/session/s1/message".equals(p)){
                send(ex, 200, "{\"data\":[{\"id\":\"u1\",\"type\":\"user\",\"time\":{\"created\":1},\"text\":\"hi\"},{\"id\":\"a1\",\"type\":\"assistant\",\"time\":{\"created\":2},\"content\":[{\"type\":\"text\",\"text\":\"hello\"}]}],\"cursor\":{}}");
            }else if("PATCH".equals(m) && "/api/session/s1".equals(p)){
                patchSeen.set(b.contains("Renamed Title"));
                send(ex, 200, "{\"data\":{\"id\":\"s1\",\"title\":\"Renamed Title\"}}");
            }else if("POST".equals(m) && "/api/session/s1/fork".equals(p)){
                send(ex, 200, "{\"data\":{\"id\":\"s2\",\"title\":\"Fork\"}}");
            }else if("POST".equals(m) && "/api/session/s1/compact".equals(p)){
                compactSeen.set(true);
                send(ex, 200, "{\"data\":{}}");
            }else if("GET".equals(m) && "/api/session/s1/diff".equals(p)){
                send(ex, 200, "{\"data\":[{\"file\":\"src/A.java\",\"status\":\"modified\",\"additions\":3,\"deletions\":1,\"patch\":\"@@\"}]}");
            }else if("POST".equals(m) && "/api/session/s1/revert/stage".equals(p)){
                revertStageSeen.set(b.contains("\"u1\""));
                send(ex, 200, "{\"data\":{}}");
            }else if("POST".equals(m) && "/api/session/s1/revert/commit".equals(p)){
                revertCommitSeen.set(true);
                send(ex, 200, "{}");
            }else if("POST".equals(m) && "/api/session/s1/prompt".equals(p)){
                promptBody.set(b);
                send(ex, 200, "{}");
            }else if("POST".equals(m) && "/api/session/s1/command".equals(p)){
                send(ex, 200, "{}");
            }else if("POST".equals(m) && "/api/session/s1/form/f1/reply".equals(p)){
                formReplySeen.set(b.contains("\"fast\""));
                send(ex, 200, "{}");
            }else if("DELETE".equals(m) && "/api/session/s1".equals(p)){
                deleteSeen.set(true);
                send(ex, 200, "{}");
            }else if("GET".equals(m) && "/api/integration".equals(p)){
                send(ex, 200, "{\"location\":{\"directory\":\".\"},\"data\":[{\"id\":\"google\",\"name\":\"Google\",\"methods\":[{\"id\":\"k1\",\"type\":\"key\",\"label\":\"API Key\"},{\"id\":\"o1\",\"type\":\"oauth\",\"label\":\"Google OAuth\"}],\"connections\":[{\"id\":\"c1\"}]}]}");
            }else if("POST".equals(m) && "/api/integration/google/connect/key".equals(p)){
                apiKeySeen.set(b.contains("sk-test"));
                send(ex, 200, "{}");
            }else if("POST".equals(m) && "/api/integration/google/connect/oauth".equals(p)){
                send(ex, 200, "{\"location\":{\"directory\":\".\"},\"data\":{\"attemptID\":\"att1\",\"url\":\"https://example.com/auth\",\"instructions\":\"Visit URL\",\"mode\":\"code\"}}");
            }else if("POST".equals(m) && "/api/integration/google/connect/oauth/att1/complete".equals(p)){
                oauthCompleteSeen.set(b.contains("123456"));
                send(ex, 200, "{}");
            }else if("GET".equals(m) && "/api/credential".equals(p)){
                send(ex, 200, "{\"data\":[{\"id\":\"cred1\",\"integrationID\":\"google\",\"label\":\"Work\",\"active\":false}]}");
            }else if("POST".equals(m) && "/api/credential/cred1/activate".equals(p)){
                credActivateSeen.set(true);
                send(ex, 200, "{}");
            }else if("DELETE".equals(m) && "/api/credential/cred1".equals(p)){
                send(ex, 200, "{}");
            }else{
                send(ex, 404, "{}");
            }
        });
        mock.start();

        AgentConfig cfg = new AgentConfig();
        cfg.setAutoSpawnOpenCode(false);
        cfg.setOpenCodeUrl("http://127.0.0.1:" + mock.getAddress().getPort());
        cfg.setWorkspaceDir(tempDir.toString());

        OpenCodeBackend backend = new OpenCodeBackend(cfg);
        try{
            backend.start("", "");
            assertEq(AgentBackend.ConnectionState.CONNECTED, backend.state(), "mock connected");

            Seq<ModelInfo> models = backend.listModels().get(5, TimeUnit.SECONDS);
            assertEq(1, models.size, "1 model");
            assertEq("google/gemini-3-flash-preview", models.first().fullId(), "model fullId");
            assertTrue(backend.getDefaultModel().get(5, TimeUnit.SECONDS) != null, "default model non-null");

            Seq<AgentInfo> agents = backend.listAgents().get(5, TimeUnit.SECONDS);
            assertEq("build", agents.first().id(), "agent id");
            Seq<CommandInfo> cmds = backend.listCommands().get(5, TimeUnit.SECONDS);
            assertEq("review", cmds.first().name(), "command name");
            Seq<SkillInfo> skills = backend.listSkills().get(5, TimeUnit.SECONDS);
            assertEq("debug", skills.first().name(), "skill name");

            AgentSession s = backend.createSession(tempDir.toString(), "New", "build", "google", "gemini-3-flash-preview").get(5, TimeUnit.SECONDS);
            assertEq("s1", s.id(), "created s1");
            backend.setSessionModel("s1", "google", "gemini-3-flash-preview").get(5, TimeUnit.SECONDS);
            assertTrue(setModelBody.get().contains("\"id\":\"gemini-3-flash-preview\""), "Model.Ref uses id");
            backend.setSessionAgent("s1", "build").get(5, TimeUnit.SECONDS);

            Seq<AgentMessage> msgs = backend.getSessionMessages("s1").get(5, TimeUnit.SECONDS);
            assertEq(2, msgs.size, "2 hydrated messages");
            assertEq(AgentMessage.Role.USER, msgs.get(0).role(), "msg 0 user");
            assertEq(AgentMessage.Role.ASSISTANT, msgs.get(1).role(), "msg 1 assistant");

            backend.renameSession("s1", "Renamed Title").get(5, TimeUnit.SECONDS);
            assertTrue(patchSeen.get(), "PATCH renameSession succeeded via raw Socket");
            assertEq("s2", backend.forkSession("s1", null).get(5, TimeUnit.SECONDS).id(), "fork returned s2");
            backend.compactSession("s1").get(5, TimeUnit.SECONDS);
            assertTrue(compactSeen.get(), "compactSession hit");
            Seq<FileDiffInfo> diffs = backend.getSessionDiff("s1").get(5, TimeUnit.SECONDS);
            assertEq("src/A.java", diffs.first().file(), "diff file");
            backend.revertSession("s1", "u1", true).get(5, TimeUnit.SECONDS);
            assertTrue(revertStageSeen.get() && revertCommitSeen.get(), "revert stage + commit hit");
            backend.sendPrompt("s1", "check", "", List.of("file:///tmp/a.java")).get(5, TimeUnit.SECONDS);
            assertTrue(promptBody.get().contains("file:///tmp/a.java"), "prompt attached file URI");
            backend.runCommand("s1", "review", "all").get(5, TimeUnit.SECONDS);
            backend.replyForm("s1", "f1", Jval.newObject().put("mode", "fast")).get(5, TimeUnit.SECONDS);
            assertTrue(formReplySeen.get(), "form reply hit");

            Seq<IntegrationInfo> ints = backend.listIntegrations().get(5, TimeUnit.SECONDS);
            assertEq("google", ints.first().id(), "integration google");
            assertTrue(ints.first().connected(), "integration connected");
            backend.connectApiKey("google", "sk-test", "Main").get(5, TimeUnit.SECONDS);
            assertTrue(apiKeySeen.get(), "API key connect hit");
            OAuthAttempt att = backend.startOAuth("google", "o1", "").get(5, TimeUnit.SECONDS);
            assertEq("att1", att.attemptId(), "oauth attempt id");
            backend.completeOAuth("google", "att1", "123456").get(5, TimeUnit.SECONDS);
            assertTrue(oauthCompleteSeen.get(), "oauth complete hit");

            Seq<CredentialInfo> creds = backend.listCredentials().get(5, TimeUnit.SECONDS);
            assertEq("cred1", creds.first().id(), "credential id");
            backend.activateCredential("cred1").get(5, TimeUnit.SECONDS);
            assertTrue(credActivateSeen.get(), "credential activate hit");
            backend.deleteCredential("cred1").get(5, TimeUnit.SECONDS);

            backend.deleteSession("s1").get(5, TimeUnit.SECONDS);
            assertTrue(deleteSeen.get(), "deleteSession hit");

            System.out.println("PART A (Mock OpenCode v2.4.0 Full Parity) PASSED");
        }finally{
            backend.stop();
            mock.stop(0);
        }
    }

    private static void testLiveOpenCodeParity(Path tempDir) throws Exception{
        AgentConfig cfg = new AgentConfig();
        cfg.setWorkspaceDir(tempDir.toString());
        assertTrue(cfg.autoSpawnOpenCode(), "autoSpawnOpenCode default true used");

        OpenCodeBackend backend = new OpenCodeBackend(cfg);
        try{
            backend.start("", "");
            assertEq(AgentBackend.ConnectionState.CONNECTED, backend.state(), "live connected");

            // OpenCode v2.4.0 initializes its model/agent catalog asynchronously on a fresh server boot
            Seq<ModelInfo> models = new Seq<>();
            for(int attempt = 0; attempt < 20; attempt++){
                models = backend.listModels().get(10, TimeUnit.SECONDS);
                if(models.size > 0) break;
                Thread.sleep(300L);
            }
            assertTrue(models.size > 0, "live models non-empty: " + models.size);
            ModelInfo first = models.first();

            Seq<AgentInfo> agents = backend.listAgents().get(10, TimeUnit.SECONDS);
            assertTrue(agents.size > 0, "live agents non-empty: " + agents.size);

            Seq<IntegrationInfo> ints = backend.listIntegrations().get(10, TimeUnit.SECONDS);
            assertTrue(ints.size > 0, "live integrations non-empty: " + ints.size);

            backend.listCredentials().get(10, TimeUnit.SECONDS);
            backend.listCommands().get(10, TimeUnit.SECONDS);
            backend.listSkills().get(10, TimeUnit.SECONDS);

            AgentSession s = backend.createSession(tempDir.toString(), "Parity Test", null, first.providerId(), first.id()).get(10, TimeUnit.SECONDS);
            assertTrue(!s.id().isEmpty(), "live session created");

            backend.setSessionModel(s.id(), first.providerId(), first.id()).get(10, TimeUnit.SECONDS);
            backend.renameSession(s.id(), "Parity Renamed").get(10, TimeUnit.SECONDS);
            // Live OpenCode v2.4.0 rejects forking an empty session with HTTP 400 kind=empty_session
            try{
                AgentSession forked = backend.forkSession(s.id(), null).get(10, TimeUnit.SECONDS);
                backend.deleteSession(forked.id()).get(10, TimeUnit.SECONDS);
            }catch(Exception expected){
                String msg = expected.getMessage() == null ? "" : expected.getMessage();
                assertTrue(msg.contains("empty_session") || msg.contains("empty session"),
                    "unexpected fork error: " + msg);
            }
            backend.getSessionMessages(s.id()).get(10, TimeUnit.SECONDS);
            backend.deleteSession(s.id()).get(10, TimeUnit.SECONDS);

            System.out.println("PART B (Live OpenCode v2.4.0 Parity: models=" + models.size
                + ", agents=" + agents.size + ", integrations=" + ints.size + ") PASSED");
        }finally{
            backend.stop();
        }
    }

    private static void send(HttpExchange ex, int status, String body) throws IOException{
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try(OutputStream os = ex.getResponseBody()){ os.write(bytes); }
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
