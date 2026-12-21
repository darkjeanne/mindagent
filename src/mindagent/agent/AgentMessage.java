package mindagent.agent;

public record AgentMessage(
    String id,
    Role role,
    String text,
    long timestampMs
){
    public enum Role{
        USER,
        ASSISTANT,
        THINKING,
        TOOL,
        SYSTEM,
        ERROR
    }
}
