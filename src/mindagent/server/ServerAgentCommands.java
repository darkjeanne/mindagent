package mindagent.server;

import arc.util.CommandHandler;
import arc.util.Log;
import mindagent.agent.AgentBackend;
import mindagent.agent.AgentEvent;
import mindagent.agent.ModelInfo;
import mindagent.agent.PermissionRequest;
import java.util.Locale;
import mindagent.bridge.GameContextProvider;
import mindagent.config.AgentConfig;
import mindagent.config.ToolPackId;
import mindagent.mcp.McpHttpServer;
import mindagent.mcp.ToolRegistry;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registers headless JLine console commands for interacting with MindAgent.
 */
public class ServerAgentCommands{
    private final AgentBackend backend;
    private final AgentConfig config;
    private final McpHttpServer mcpServer;
    private final ToolRegistry toolRegistry;
    private final GameContextProvider contextProvider;

    private volatile String activeSessionId;
    private final StringBuilder turnBuffer = new StringBuilder();
    private final Map<String, PermissionRequest> pendingPermissions = new ConcurrentHashMap<>();

    public ServerAgentCommands(
        AgentBackend backend,
        AgentConfig config,
        McpHttpServer mcpServer,
        ToolRegistry toolRegistry,
        GameContextProvider contextProvider
    ){
        this.backend = backend;
        this.config = config;
        this.mcpServer = mcpServer;
        this.toolRegistry = toolRegistry;
        this.contextProvider = contextProvider;
        this.backend.addListener(this::onEvent);
    }

    public void register(CommandHandler handler){
        handler.register("ai", "<prompt...>", "Send a prompt to MindAgent (OpenCode).", args -> {
            if(args.length == 0 || args[0].trim().isEmpty()){
                Log.warn("[MindAgent] Usage: ai <prompt...>");
                return;
            }
            if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
                Log.warn("[MindAgent] Backend is not connected (state=@). Check ai-status.", backend.state());
                return;
            }
            String prompt = args[0].trim();
            ensureSessionAndSend(prompt);
        });

        handler.register("ai-allow", "<requestId>", "Approve a pending MindAgent permission request once.", args -> {
            if(args.length == 0 || args[0].trim().isEmpty()){
                Log.warn("[MindAgent] Usage: ai-allow <requestId>");
                return;
            }
            String reqId = args[0].trim();
            PermissionRequest req = pendingPermissions.remove(reqId);
            if(req == null){
                Log.warn("[MindAgent] No pending permission request with id '@'.", reqId);
                return;
            }
            backend.replyPermission(req.sessionId(), req.id(), "once")
                .exceptionally(ex -> {
                    pendingPermissions.putIfAbsent(reqId, req);
                    Log.err("[MindAgent] Failed to approve permission @: @", reqId, ex.getMessage());
                    return null;
                });
            Log.info("[MindAgent] Approved permission '@' once.", reqId);
        });

        handler.register("ai-deny", "<requestId>", "Deny a pending MindAgent permission request.", args -> {
            if(args.length == 0 || args[0].trim().isEmpty()){
                Log.warn("[MindAgent] Usage: ai-deny <requestId>");
                return;
            }
            String reqId = args[0].trim();
            PermissionRequest req = pendingPermissions.remove(reqId);
            if(req == null){
                Log.warn("[MindAgent] No pending permission request with id '@'.", reqId);
                return;
            }
            backend.replyPermission(req.sessionId(), req.id(), "reject")
                .exceptionally(ex -> {
                    pendingPermissions.putIfAbsent(reqId, req);
                    Log.err("[MindAgent] Failed to deny permission @: @", reqId, ex.getMessage());
                    return null;
                });
            Log.info("[MindAgent] Denied permission '@'.", reqId);
        });

        handler.register("ai-status", "Display MindAgent backend and MCP status.", args -> {
            Log.info("[MindAgent] Backend: @ (@)", backend.state(), backend.baseUrl().isEmpty() ? "none" : backend.baseUrl());
            Log.info("[MindAgent] MCP: @ (@ enabled tools)", mcpServer.isRunning() ? mcpServer.mcpUrl() : "stopped", toolRegistry.sizeEnabled());
            Log.info("[MindAgent] Server session: @ | Pending permissions: @",
                activeSessionId == null ? "none" : activeSessionId, pendingPermissions.size());
        });

        handler.register("ai-reset", "Clear the active MindAgent server session.", args -> {
            activeSessionId = null;
            pendingPermissions.clear();
            synchronized(turnBuffer){
                turnBuffer.setLength(0);
            }
            Log.info("[MindAgent] Server session cleared. Next 'ai' command starts a new session.");
        });

        handler.register("ai-mcp-info", "Display MindAgent MCP URL, masked token prefix, and enabled tool packs.", args -> {
            String token = config.sessionToken();
            String masked = (token == null || token.length() < 6) ? "***" : token.substring(0, 6) + "...";
            StringBuilder packs = new StringBuilder();
            for(ToolPackId id : ToolPackId.values()){
                if(packs.length() > 0) packs.append(", ");
                packs.append(id.id()).append('=').append(config.isPackEnabled(id) ? "on" : "off");
            }
            Log.info("[MindAgent] MCP URL: @", mcpServer.isRunning() ? mcpServer.mcpUrl() : "stopped");
            Log.info("[MindAgent] Bearer token prefix: @ (full token kept in memory only)", masked);
            Log.info("[MindAgent] Tool packs: @", packs.toString());
        });

        handler.register("ai-models", "[filter]", "List enabled OpenCode models.", args -> {
            if(backend.state() != AgentBackend.ConnectionState.CONNECTED){
                Log.warn("[MindAgent] Backend is not connected (state=@).", backend.state());
                return;
            }
            String filter = args.length > 0 ? args[0].trim().toLowerCase(Locale.ROOT) : "";
            backend.listModels().thenAccept(models -> {
                int shown = 0;
                for(ModelInfo m : models){
                    if(!m.enabled()) continue;
                    if(!filter.isEmpty() && !(m.fullId() + " " + m.name()).toLowerCase(Locale.ROOT).contains(filter)) continue;
                    if(++shown > 30) break;
                    Log.info("  @ (ctx=@k out=@k)", m.fullId(), m.contextLimit() / 1000, m.outputLimit() / 1000);
                }
                if(shown == 0) Log.info("[MindAgent] No matching models.");
            }).exceptionally(ex -> {
                Log.err("[MindAgent] Failed to list models: @", ex.getMessage());
                return null;
            });
        });

        handler.register("ai-model", "<provider/model>", "Set default OpenCode model and update active session.", args -> {
            if(args.length == 0 || args[0].trim().isEmpty()){
                Log.info("[MindAgent] Default model: @", config.defaultModelFull().isEmpty() ? "(OpenCode default)" : config.defaultModelFull());
                return;
            }
            try{
                config.setDefaultModelFull(args[0].trim());
                Log.info("[MindAgent] Default model set to @", config.defaultModelFull());
                if(activeSessionId != null && backend.state() == AgentBackend.ConnectionState.CONNECTED){
                    backend.setSessionModel(activeSessionId, config.defaultModelProvider(), config.defaultModelId())
                        .exceptionally(ex -> {
                            Log.err("[MindAgent] Failed to update active session model: @", ex.getMessage());
                            return null;
                        });
                }
            }catch(IllegalArgumentException e){
                Log.warn("[MindAgent] @", e.getMessage());
            }
        });
    }

    private void ensureSessionAndSend(String prompt){
        String header = contextProvider.buildCompactHeader();
        String existing = activeSessionId;
        if(existing != null && !existing.trim().isEmpty()){
            sendPrompt(existing, prompt, header);
            return;
        }
        backend.createSession(config.workspaceDir(), "Mindustry Server Session")
            .thenAccept(session -> {
                activeSessionId = session.id();
                Log.info("[MindAgent] Started session @", session.id());
                sendPrompt(session.id(), prompt, header);
            })
            .exceptionally(ex -> {
                Log.err("[MindAgent] Failed to create session: @", ex.getMessage());
                return null;
            });
    }

    private void sendPrompt(String sessionId, String prompt, String header){
        synchronized(turnBuffer){
            turnBuffer.setLength(0);
        }
        backend.sendPrompt(sessionId, prompt, header)
            .exceptionally(ex -> {
                Log.err("[MindAgent] Failed to send prompt: @", ex.getMessage());
                return null;
            });
    }

    private void onEvent(AgentEvent event){
        if(event instanceof AgentEvent.TextDelta td){
            if(td.sessionId().equals(activeSessionId)){
                synchronized(turnBuffer){
                    turnBuffer.append(td.delta());
                }
            }
        }else if(event instanceof AgentEvent.PermissionRequested pr){
            PermissionRequest req = pr.request();
            if(req.sessionId().equals(activeSessionId)){
                pendingPermissions.put(req.id(), req);
                Log.warn("[MindAgent] Permission requested (id=@): action=@ resources=@ message=@",
                    req.id(), req.action(), req.resourcesSummary(), req.message());
                Log.warn("[MindAgent] Run 'ai-allow @' or 'ai-deny @'.", req.id(), req.id());
            }
        }else if(event instanceof AgentEvent.TurnFinished tf){
            if(tf.sessionId().equals(activeSessionId)){
                String text;
                synchronized(turnBuffer){
                    text = turnBuffer.toString().trim();
                    turnBuffer.setLength(0);
                }
                if(tf.aborted()){
                    Log.info("[MindAgent] (turn aborted)");
                }else if(!text.isEmpty()){
                    Log.info("[MindAgent] @", text);
                }
            }
        }else if(event instanceof AgentEvent.ErrorOccurred err){
            if(err.sessionId().isEmpty() || err.sessionId().equals(activeSessionId)){
                Log.err("[MindAgent] Error: @", err.error());
            }
        }
    }
}
