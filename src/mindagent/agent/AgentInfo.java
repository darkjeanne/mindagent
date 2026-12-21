package mindagent.agent;

public record AgentInfo(
    String id,
    String name,
    String description,
    String mode,
    boolean hidden
){}
