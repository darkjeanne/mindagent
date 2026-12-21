package mindagent.mcp;

import mindagent.bridge.ActionRateLimiter;
import mindagent.bridge.ChatHistoryBuffer;
import mindagent.bridge.GameContextProvider;
import mindagent.bridge.LogicUndoStack;
import mindagent.bridge.MainThreadBridge;
import mindagent.config.AgentConfig;

public record ToolContext(
    MainThreadBridge bridge,
    AgentConfig config,
    GameContextProvider contextProvider,
    ChatHistoryBuffer chatHistory,
    ActionRateLimiter rateLimiter,
    LogicUndoStack logicUndo
){}
