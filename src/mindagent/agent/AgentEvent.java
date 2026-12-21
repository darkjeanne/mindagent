package mindagent.agent;

public sealed interface AgentEvent permits
    AgentEvent.StateChanged,
    AgentEvent.TextDelta,
    AgentEvent.ThinkingDelta,
    AgentEvent.ToolCallUpdated,
    AgentEvent.PermissionRequested,
    AgentEvent.FormRequested,
    AgentEvent.UsageUpdated,
    AgentEvent.TurnFinished,
    AgentEvent.ErrorOccurred{

    record StateChanged(AgentBackend.ConnectionState state, String detail) implements AgentEvent{}

    record TextDelta(String sessionId, String messageId, String delta) implements AgentEvent{}

    record ThinkingDelta(String sessionId, String messageId, String delta) implements AgentEvent{}

    record ToolCallUpdated(
        String sessionId,
        String callId,
        String toolName,
        String status,
        String argsSummary,
        String output,
        long durationMs
    ) implements AgentEvent{}

    record PermissionRequested(PermissionRequest request) implements AgentEvent{}

    record FormRequested(FormPrompt form) implements AgentEvent{}

    record UsageUpdated(
        String sessionId,
        long inputTokens,
        long outputTokens,
        long reasoningTokens,
        double costUsd
    ) implements AgentEvent{}

    record TurnFinished(String sessionId, String messageId, boolean aborted) implements AgentEvent{}

    record ErrorOccurred(String sessionId, String messageId, String error) implements AgentEvent{}
}
