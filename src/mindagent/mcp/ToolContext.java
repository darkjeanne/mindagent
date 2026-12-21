package mindagent.mcp;

import mindagent.bridge.ActionRateLimiter;
import mindagent.bridge.ChatHistoryBuffer;
import mindagent.bridge.GameContextProvider;
import mindagent.bridge.LogicUndoStack;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.AgentConfig;

import java.util.Objects;

public final class ToolContext{
    private final MainThreadBridge bridge;
    private final AgentConfig config;
    private final GameContextProvider contextProvider;
    private final ChatHistoryBuffer chatHistory;
    private final ActionRateLimiter rateLimiter;
    private final LogicUndoStack logicUndo;

    public ToolContext(
        MainThreadBridge bridge,
        AgentConfig config,
        GameContextProvider contextProvider,
        ChatHistoryBuffer chatHistory,
        ActionRateLimiter rateLimiter,
        LogicUndoStack logicUndo
    ){
        this.bridge = bridge;
        this.config = config;
        this.contextProvider = contextProvider;
        this.chatHistory = chatHistory;
        this.rateLimiter = rateLimiter;
        this.logicUndo = logicUndo;
    }

    public MainThreadBridge bridge(){ return bridge; }
    public AgentConfig config(){ return config; }
    public GameContextProvider contextProvider(){ return contextProvider; }
    public ChatHistoryBuffer chatHistory(){ return chatHistory; }
    public ActionRateLimiter rateLimiter(){ return rateLimiter; }
    public LogicUndoStack logicUndo(){ return logicUndo; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof ToolContext other)) return false;
        return Objects.equals(bridge, other.bridge)
            && Objects.equals(config, other.config)
            && Objects.equals(contextProvider, other.contextProvider)
            && Objects.equals(chatHistory, other.chatHistory)
            && Objects.equals(rateLimiter, other.rateLimiter)
            && Objects.equals(logicUndo, other.logicUndo);
    }

    @Override
    public int hashCode(){
        return Objects.hash(bridge, config, contextProvider, chatHistory, rateLimiter, logicUndo);
    }

    @Override
    public String toString(){
        return "ToolContext[bridge=" + bridge + ", config=" + config
            + ", contextProvider=" + contextProvider + ", chatHistory=" + chatHistory
            + ", rateLimiter=" + rateLimiter + ", logicUndo=" + logicUndo + "]";
    }
}
