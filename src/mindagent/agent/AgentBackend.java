package mindagent.agent;

import arc.func.Cons;
import arc.struct.Seq;
import arc.util.serialization.Jval;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Pluggable backend boundary decoupling UI and server commands from OpenCode HTTP/SSE details.
 */
public interface AgentBackend{
    void start(String mcpUrl, String mcpBearerToken);

    void stop();

    ConnectionState state();

    String baseUrl();

    default CompletableFuture<AgentSession> createSession(String workspaceDir, String title){
        return createSession(workspaceDir, title, null, null, null);
    }

    CompletableFuture<AgentSession> createSession(
        String workspaceDir, String title, String agentId, String modelProvider, String modelId
    );

    CompletableFuture<Seq<AgentSession>> listSessions();

    CompletableFuture<Seq<AgentMessage>> getSessionMessages(String sessionId);

    CompletableFuture<Void> renameSession(String sessionId, String title);

    CompletableFuture<Void> deleteSession(String sessionId);

    CompletableFuture<AgentSession> forkSession(String sessionId, String beforeMessageId);

    CompletableFuture<Void> compactSession(String sessionId);

    CompletableFuture<Seq<FileDiffInfo>> getSessionDiff(String sessionId);

    CompletableFuture<Void> revertSession(String sessionId, String messageId, boolean revertFiles);

    default CompletableFuture<Void> sendPrompt(String sessionId, String text, String contextHeader){
        return sendPrompt(sessionId, text, contextHeader, Collections.emptyList());
    }

    CompletableFuture<Void> sendPrompt(String sessionId, String text, String contextHeader, List<String> fileUris);

    CompletableFuture<Void> runShell(String sessionId, String command);

    CompletableFuture<Void> abort(String sessionId);

    CompletableFuture<Void> replyPermission(String sessionId, String requestId, String decision);

    CompletableFuture<Void> replyForm(String sessionId, String formId, Jval answer);

    CompletableFuture<Seq<ModelInfo>> listModels();

    CompletableFuture<ModelInfo> getDefaultModel();

    CompletableFuture<Void> setSessionModel(String sessionId, String providerId, String modelId);

    CompletableFuture<Seq<AgentInfo>> listAgents();

    CompletableFuture<Void> setSessionAgent(String sessionId, String agentId);

    CompletableFuture<Seq<CommandInfo>> listCommands();

    CompletableFuture<Void> runCommand(String sessionId, String commandName, String text);

    CompletableFuture<Seq<SkillInfo>> listSkills();

    CompletableFuture<Seq<IntegrationInfo>> listIntegrations();

    CompletableFuture<Void> connectApiKey(String integrationId, String apiKey, String label);

    CompletableFuture<OAuthAttempt> startOAuth(String integrationId, String methodId, String label);

    CompletableFuture<Void> completeOAuth(String integrationId, String attemptId, String code);

    CompletableFuture<Seq<CredentialInfo>> listCredentials();

    CompletableFuture<Void> activateCredential(String credentialId);

    CompletableFuture<Void> deleteCredential(String credentialId);

    default CompletableFuture<Void> ensureMcpForDirectory(String workspaceDir){
        return CompletableFuture.completedFuture(null);
    }

    void addListener(Cons<AgentEvent> listener);

    void removeListener(Cons<AgentEvent> listener);

    enum ConnectionState{
        DISCONNECTED,
        STARTING,
        CONNECTED,
        RECONNECTING,
        ERROR
    }
}
