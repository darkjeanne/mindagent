package mindagent.agent;

public record AgentSession(
    String id,
    String title,
    String workspaceDir,
    String model,
    String agent,
    long inputTokens,
    long outputTokens,
    long reasoningTokens,
    double costUsd
){
    public AgentSession(String id, String title, String workspaceDir, String model){
        this(id, title, workspaceDir, model, "", 0L, 0L, 0L, 0d);
    }
}
