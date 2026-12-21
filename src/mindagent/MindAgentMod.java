package mindagent;

import arc.Events;
import arc.util.CommandHandler;
import arc.util.Log;
import mindagent.agent.AgentBackend;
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
import mindagent.mcp.tools.GameplayTools;
import mindagent.mcp.tools.InspectTools;
import mindagent.mcp.tools.LogicTools;
import mindagent.mcp.tools.MemoryTools;
import mindagent.mcp.tools.ServerAdminTools;
import mindagent.server.ClientAdminCommands;
import mindagent.server.ServerAgentCommands;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.mod.Mod;

import java.io.IOException;

/**
 * Dual-mode (Desktop Client + Dedicated Server) hidden mod entrypoint for MindAgent.
 * Headless-safe: no Arc Scene2D UI references until Phase 4 client guard.
 */
public class MindAgentMod extends Mod{
    private final AgentConfig config = new AgentConfig();
    private final ArcMainThreadBridge bridge = new ArcMainThreadBridge();
    private final ChatHistoryBuffer chatHistory = new ChatHistoryBuffer();
    private final ActionRateLimiter rateLimiter = new ActionRateLimiter();
    private final LogicUndoStack logicUndo = new LogicUndoStack();
    private final GameContextProvider contextProvider = new GameContextProvider(config);
    private final ToolRegistry toolRegistry = new ToolRegistry(config);
    private final McpHttpServer mcpServer;
    private final OpenCodeBackend backend;
    private final ServerAgentCommands serverCommands;
    private final ClientAdminCommands clientAdminCommands;

    public MindAgentMod(){
        ToolContext toolContext = new ToolContext(
            bridge, config, contextProvider, chatHistory, rateLimiter, logicUndo
        );
        this.mcpServer = new McpHttpServer(config, toolRegistry, toolContext);
        this.backend = new OpenCodeBackend(config);
        this.serverCommands = new ServerAgentCommands(backend, config, mcpServer, toolRegistry, contextProvider);
        this.clientAdminCommands = new ClientAdminCommands(backend, config, contextProvider, bridge);

        Events.on(EventType.PlayerChatEvent.class, e -> chatHistory.record(e.player, e.message));
        Events.on(EventType.WorldLoadEvent.class, e -> logicUndo.clear());
        Events.on(EventType.ResetEvent.class, e -> {
            logicUndo.clear();
            chatHistory.clear();
        });
        Events.on(EventType.DisposeEvent.class, e -> shutdown());
        if(!Vars.headless){
            Events.on(EventType.ClientLoadEvent.class, e -> mindagent.ui.ClientUiBootstrap.install(this));
        }
    }

    @Override
    public void init(){
        bridge.markMainThread();
        InspectTools.registerAll(toolRegistry);
        LogicTools.registerAll(toolRegistry);
        GameplayTools.registerAll(toolRegistry);
        ServerAdminTools.registerAll(toolRegistry);
        MemoryTools.registerAll(toolRegistry);

        try{
            mcpServer.start();
            String mode = Vars.headless ? "headless" : "desktop";
            Log.info("[MindAgent] Initialized (mode=@), MCP listening at @ (@ tools enabled; Bearer auth required)",
                mode, mcpServer.mcpUrl(), toolRegistry.sizeEnabled());
        }catch(IOException e){
            Log.err("[MindAgent] Failed to start localhost MCP server", e);
        }

        // Start OpenCode backend off the main thread so Mindustry startup never blocks.
        Thread initThread = new Thread(
            () -> backend.start(mcpServer.mcpUrl(), config.sessionToken()),
            "mindagent-backend-init"
        );
        initThread.setDaemon(true);
        initThread.start();
    }

    @Override
    public void registerServerCommands(CommandHandler handler){
        serverCommands.register(handler);
    }

    @Override
    public void registerClientCommands(CommandHandler handler){
        clientAdminCommands.register(handler);
    }

    public AgentConfig config(){
        return config;
    }

    public McpHttpServer mcpServer(){
        return mcpServer;
    }

    public ToolRegistry toolRegistry(){
        return toolRegistry;
    }

    public ChatHistoryBuffer chatHistory(){
        return chatHistory;
    }

    public AgentBackend backend(){
        return backend;
    }

    public ArcMainThreadBridge bridge(){
        return bridge;
    }

    public GameContextProvider contextProvider(){
        return contextProvider;
    }

    private void shutdown(){
        backend.stop();
        mcpServer.stop();
        Log.info("[MindAgent] Shutdown complete.");
    }
}
