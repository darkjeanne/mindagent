package mindagent.mcp;

import arc.util.serialization.Jval;

public interface McpTool{
    ToolDefinition definition();

    /**
     * Executes the tool. Runs on an HTTP worker thread; implementations that read/write
     * Mindustry game state MUST marshal through {@link mindagent.bridge.MainThreadBridge}.
     */
    ToolResult execute(Jval args, ToolContext ctx);
}
