package mindagent.agent;

public record PermissionRequest(
    String id,
    String sessionId,
    String action,
    String resourcesSummary,
    String message
){}
